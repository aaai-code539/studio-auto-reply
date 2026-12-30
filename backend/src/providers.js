const RETRYABLE_STATUS = new Set([408, 409, 425, 429]);

function isRetryableStatus(status) {
  return RETRYABLE_STATUS.has(status) || status >= 500;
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
      body: JSON.stringify({ ...payload, model: provider.model })
    });

    const text = await response.text();
    let data;
    try {
      data = JSON.parse(text);
    } catch (cause) {
      const error = new Error("Provider returned invalid JSON.", { cause });
      error.retryable = response.status >= 500;
      error.statusCode = 502;
      throw error;
    }

    if (!response.ok) {
      const error = new Error(`Provider request failed with HTTP ${response.status}.`);
      error.retryable = isRetryableStatus(response.status);
      error.statusCode = response.status >= 500 ? 502 : response.status;
      throw error;
    }

    const content = data?.choices?.[0]?.message?.content;
    if (typeof content !== "string" || content.trim() === "") {
      const error = new Error("Provider returned an empty assistant message.");
      error.retryable = false;
      error.statusCode = 502;
      throw error;
    }

    return {
      content: content.trim(),
      usage: data.usage && typeof data.usage === "object" ? data.usage : null,
      provider: provider.name,
      providerModel: provider.model,
      finishReason: data.choices[0].finish_reason || null
    };
  } catch (error) {
    if (error.name === "AbortError") {
      const timeoutError = new Error("Provider request timed out.", { cause: error });
      timeoutError.retryable = true;
      timeoutError.statusCode = 504;
      throw timeoutError;
    }
    if (error.retryable === undefined) {
      error.retryable = true;
      error.statusCode = 502;
    }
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
    try {
      return await requestProvider(providers[index], payload, timeoutMs);
    } catch (error) {
      lastError = error;
      const hasFallback = index < providers.length - 1;
      if (!error.retryable || !hasFallback) throw error;
    }
  }
  throw lastError;
}

module.exports = { completeWithFallback, isRetryableStatus };
