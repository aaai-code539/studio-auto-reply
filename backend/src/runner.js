const MAX_CODE_CHARS = 20000;
const MAX_OUTPUT_CHARS = 16000;

function createRunnerError(message, statusCode = 502, cause) {
  const error = new Error(message, cause ? { cause } : undefined);
  error.statusCode = statusCode;
  return error;
}

function createCodeRunner({ url, token, timeoutMs = 10000, fetchImpl = fetch }) {
  return async function executeCode(input) {
    if (!url || !token) {
      throw createRunnerError("Code execution runner is not configured.", 503);
    }
    if (!input || input.language !== "javascript" ||
        typeof input.code !== "string" || input.code.length < 1 ||
        input.code.length > MAX_CODE_CHARS) {
      throw createRunnerError("Only JavaScript code up to 20000 characters is supported.", 400);
    }

    const controller = new AbortController();
    const timeout = setTimeout(() => controller.abort(), timeoutMs);
    try {
      const endpoint = new URL("/v1/execute", url);
      const response = await fetchImpl(endpoint, {
        method: "POST",
        redirect: "error",
        signal: controller.signal,
        headers: {
          authorization: `Bearer ${token}`,
          "content-type": "application/json",
          accept: "application/json"
        },
        body: JSON.stringify({ language: input.language, code: input.code })
      });
      const declaredLength = Number(response.headers.get("content-length") || 0);
      if (declaredLength > 32000) {
        throw createRunnerError("Execution runner response exceeded the size limit.");
      }
      const text = await response.text();
      if (text.length > 32000) {
        throw createRunnerError("Execution runner response exceeded the size limit.");
      }
      let data;
      try {
        data = JSON.parse(text);
      } catch (cause) {
        throw createRunnerError("Execution runner returned invalid JSON.", 502, cause);
      }
      if (!response.ok) {
        throw createRunnerError("Execution runner rejected the request.", response.status >= 500 ? 502 : response.status);
      }
      if (!data || typeof data !== "object" ||
          typeof data.stdout !== "string" || typeof data.stderr !== "string" ||
          !Number.isInteger(data.exitCode) || typeof data.timedOut !== "boolean" ||
          !Number.isFinite(data.durationMs)) {
        throw createRunnerError("Execution runner returned an invalid result.");
      }
      return {
        language: "javascript",
        stdout: data.stdout.slice(0, MAX_OUTPUT_CHARS),
        stderr: data.stderr.slice(0, MAX_OUTPUT_CHARS),
        exitCode: data.exitCode,
        timedOut: data.timedOut,
        durationMs: Math.max(0, data.durationMs)
      };
    } catch (error) {
      if (error.name === "AbortError") {
        throw createRunnerError("Code execution request timed out.", 504, error);
      }
      if (error instanceof TypeError) {
        throw createRunnerError("Execution runner is unavailable.", 502, error);
      }
      throw error;
    } finally {
      clearTimeout(timeout);
    }
  };
}

module.exports = { createCodeRunner, MAX_CODE_CHARS, MAX_OUTPUT_CHARS };
