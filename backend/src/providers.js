const RETRYABLE_STATUS = new Set([408, 409, 425, 429]);
const MAX_DIAGNOSTIC_LENGTH = 300;

function isRetryableStatus(status) {
  return RETRYABLE_STATUS.has(status) || status >= 500;
}

function sanitizeDiagnostic(value, maxLength = 160) {
  if (typeof value !== "string") return null;
  const normalized = value.replace(/[\r\n\t]+/g, " ").trim();
  if (!normalized) return null;
  return normalized.slice(0, maxLength);
}

function extractTextContent(content) {
  if (typeof content === "string") return content;
  if (!Array.isArray(content)) return "";

  return content
    .filter((part) => part && typeof part === "object" &&
      part.type === "text" && typeof part.text === "string")
    .map((part) => part.text)
    .join("");
}

function describeEmptyResponse(choice, message) {
  const content = message?.content;
  const safeFields = ["role", "content", "refusal", "reasoning", "tool_calls"];
  return {
    finishReason: sanitizeDiagnostic(choice?.finish_reason, 80),
    contentType: Array.isArray(content) ? "array" : content === null ? "null" : typeof content,
    messageFields: message && typeof message === "object"
      ? Object.keys(message).filter((field) => safeFields.includes(field))
      : [],
    reasoningPresent: typeof message?.reasoning === "string" && message.reasoning.length > 0,
    toolCallCount: Array.isArray(message?.tool_calls) ? message.tool_calls.length : 0,
    refusalPresent: typeof message?.refusal === "string" && message.refusal.length > 0
  };
}

function redactProviderMessage(message, provider, payload) {
  let safeMessage = message;
  const sensitiveValues = [
    provider.apiKey,
    ...(Array.isArray(payload?.messages)
      ? payload.messages.map((item) => item?.content)
      : [])
  ];

  for (const value of sensitiveValues) {
    if (typeof value === "string" && value.length >= 4) {
      safeMessage = safeMessage.split(value).join("[REDACTED]");
    }
  }

  return sanitizeDiagnostic(
    safeMessage
      .replace(/\bBearer\s+[^\s"'\x60,;]+/gi, "Bearer [REDACTED]")
      .replace(/\b(?:sk-[A-Za-z0-9_-]{12,}|gsk_[A-Za-z0-9_-]{12,}|sk-or-v1-[A-Za-z0-9_-]{12,})\b/gi, "[REDACTED]"),
    MAX_DIAGNOSTIC_LENGTH
  );
}

function extractProviderError(data, provider, payload) {
  const nestedError = data?.error;
  const details = nestedError && typeof nestedError === "object" && !Array.isArray(nestedError)
    ? nestedError
    : data;
  const result = {};

  for (const field of ["type", "code", "param"]) {
    const value = details?.[field];
    if (typeof value === "string" || typeof value === "number") {
      const normalized = sanitizeDiagnostic(String(value), 120);
      if (normalized) result[field] = normalized;
    }
  }

  const rawMessage = typeof details?.message === "string"
    ? details.message
    : typeof nestedError === "string"
      ? nestedError
      : typeof data?.message === "string"
        ? data.message
        : null;
  const safeMessage = rawMessage
    ? redactProviderMessage(rawMessage, provider, payload)
    : null;

  if (safeMessage) result.message = safeMessage;
  return Object.keys(result).length > 0 ? result : null;
}

function buildProviderRequestBody(provider, payload) {
  const { agent, required_tools, workspace, task_mode, ...providerPayload } = payload;
  const body = {
    ...providerPayload,
    model: provider.model
  };

  // Exclude private reasoning from the response; include_reasoning and reasoning_format are mutually exclusive.
  // Keep deliberate reasoning effort enabled for the final answer.
  if (provider.name === "groq" && provider.model.startsWith("openai/gpt-oss-")) {
    body.include_reasoning = false;
    body.reasoning_effort = ["low", "medium", "high"].includes(provider.reasoningEffort)
      ? provider.reasoningEffort
      : "medium";

    if (Number.isSafeInteger(body.max_tokens)) {
      body.max_completion_tokens = body.max_tokens;
      delete body.max_tokens;
    }
  }

  if (agent === true) {
    body.response_format = { type: "json_object" };
  }

  return body;
}

async function requestProvider(provider, payload, timeoutMs) {
  const controller = new AbortController();
  const timeout = setTimeout(() => controller.abort(), timeoutMs);

  try {
    const response = await fetch(provider.endpoint, {
      method: "POST",
      redirect: "error",
      signal: controller.signal,
      headers: {
        authorization: `Bearer ${provider.apiKey}`,
        "content-type": "application/json",
        accept: "application/json",
        ...(provider.name === "openrouter"
          ? {
              "http-referer": "https://github.com/aaai-code539/studio-auto-reply",
              "x-title": "STUDIO Model Gateway"
            }
          : {})
      },
      // Gateway-only control fields are translated into provider-supported options.
      body: JSON.stringify(buildProviderRequestBody(provider, payload))
    });

    const text = await response.text();
    let data;
    try {
      data = JSON.parse(text);
    } catch (cause) {
      const error = new Error("Provider returned invalid JSON.", { cause });
      error.retryable = response.status >= 500;
      error.statusCode = 502;
      error.provider = provider.name;
      error.providerModel = provider.model;
      error.providerStatus = response.status;
      throw error;
    }

    if (!response.ok) {
      const error = new Error(`Provider request failed with HTTP ${response.status}.`);
      // A provider-specific JSON generation failure can be recovered by the next configured provider.
      error.providerError = extractProviderError(data, provider, payload);
      if (error.providerError?.code === "tool_use_failed") {
        const failedGeneration = typeof data.failed_generation === "string"
          ? data.failed_generation
          : typeof data.error?.failed_generation === "string"
            ? data.error.failed_generation
            : null;
        if (failedGeneration) error.failedGeneration = failedGeneration;
      }
      error.retryable = isRetryableStatus(response.status) ||
        ["json_validate_failed", "tool_use_failed"].includes(error.providerError?.code);
      error.statusCode = response.status >= 500 ? 502 : response.status;
      error.provider = provider.name;
      error.providerModel = provider.model;
      error.providerStatus = response.status;
      throw error;
    }

    const choice = data?.choices?.[0];
    const message = choice?.message;
    const content = extractTextContent(message?.content);
    if (content.trim() === "") {
      const error = new Error("Provider returned an empty assistant message.");
      error.retryable = true;
      error.statusCode = 502;
      error.provider = provider.name;
      error.providerModel = provider.model;
      error.providerStatus = response.status;
      error.providerResponse = describeEmptyResponse(choice, message);
      throw error;
    }

    return {
      content: content.trim(),
      usage: data.usage && typeof data.usage === "object" ? data.usage : null,
      provider: provider.name,
      providerModel: provider.model,
      finishReason: choice.finish_reason || null
    };
  } catch (error) {
    if (error.name === "AbortError") {
      const timeoutError = new Error("Provider request timed out.", { cause: error });
      timeoutError.retryable = true;
      timeoutError.statusCode = 504;
      timeoutError.provider = provider.name;
      timeoutError.providerModel = provider.model;
      throw timeoutError;
    }
    if (error.retryable === undefined) {
      error.retryable = true;
      error.statusCode = 502;
    }
    error.provider = error.provider || provider.name;
    error.providerModel = error.providerModel || provider.model;
    throw error;
  } finally {
    clearTimeout(timeout);
  }
}

async function completeWithFallback(providers, payload, timeoutMs) {
  if (providers.length === 0) {
    const error = new Error("No provider is configured for this model.");
    error.statusCode = 503;
    throw error;
  }

  let lastError;
  for (let index = 0; index < providers.length; index += 1) {
    const provider = providers[index];
    try {
      return await requestProvider(provider, payload, timeoutMs);
    } catch (error) {
      lastError = error;
      const hasFallback = index < providers.length - 1;

      console.warn(JSON.stringify({
        event: "provider_attempt_failed",
        provider: provider.name,
        provider_model: provider.model,
        provider_status: Number.isInteger(error.providerStatus)
          ? error.providerStatus
          : null,
        retryable: Boolean(error.retryable),
        fallback_available: hasFallback,
        error: sanitizeDiagnostic(error.message),
        provider_error: error.providerError || null,
        provider_response: error.providerResponse || null
      }));

      if (!error.retryable || !hasFallback) throw error;
    }
  }
  throw lastError;
}

module.exports = { completeWithFallback, isRetryableStatus, buildProviderRequestBody };
