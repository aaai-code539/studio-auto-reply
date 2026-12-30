const MAX_CODE_CHARS = 20000;
const MAX_OUTPUT_CHARS = 16000;
const MAX_FILES = 30;
const MAX_FILE_CHARS = 50000;
const MAX_TOTAL_CHARS = 300000;

function createRunnerError(message, statusCode = 502, cause) {
  const error = new Error(message, cause ? { cause } : undefined);
  error.statusCode = statusCode;
  return error;
}

async function readBoundedText(response, maxChars) {
  if (response.body && typeof response.body.getReader === "function") {
    const reader = response.body.getReader();
    const decoder = new TextDecoder();
    let text = "";
    while (true) {
      const { done, value } = await reader.read();
      if (done) break;
      text += decoder.decode(value, { stream: true });
      if (text.length > maxChars) {
        await reader.cancel();
        throw createRunnerError("Execution runner response exceeded the size limit.");
      }
    }
    text += decoder.decode();
    if (text.length > maxChars) throw createRunnerError("Execution runner response exceeded the size limit.");
    return text;
  }
  const text = await response.text();
  if (text.length > maxChars) throw createRunnerError("Execution runner response exceeded the size limit.");
  return text;
}
function createCodeRunner({ url, token, timeoutMs = 10000, fetchImpl = fetch }) {
  return async function executeCode(input) {
    if (!url || !token) {
      throw createRunnerError("Code execution runner is not configured.", 503);
    }
    if (!input || typeof input !== "object") {
      throw createRunnerError("Invalid JavaScript execution request.", 400);
    }
    if (input.language !== "javascript") {
      throw createRunnerError("Only JavaScript execution is supported.", 400);
    }
    const isSnippet = Object.keys(input).sort().join(",") === "code,language";
    const isWorkspace = Object.keys(input).sort().join(",") === "entrypoint,files,language,mode";
    if (isSnippet && (typeof input.code !== "string" || input.code.length < 1 ||
        input.code.length > MAX_CODE_CHARS)) {
      throw createRunnerError("Only JavaScript code between 1 and 20000 characters is supported.", 400);
    }
    if (isWorkspace) {
      if (!input.files || typeof input.files !== "object" || Array.isArray(input.files) ||
          Object.keys(input.files).length < 1 || Object.keys(input.files).length > MAX_FILES ||
          typeof input.entrypoint !== "string" || !["script", "test"].includes(input.mode)) {
        throw createRunnerError("Invalid workspace execution request.", 400);
      }
      let totalChars = 0;
      for (const [path, content] of Object.entries(input.files)) {
        if (typeof path !== "string" || path.length > 240 || path.startsWith("/") ||
            path.includes("\\") || path.includes("\0") || path.split("/").some((part) => !part || part === "." || part === "..") ||
            typeof content !== "string" || content.length > MAX_FILE_CHARS) {
          throw createRunnerError("Workspace contains an invalid path or file.", 400);
        }
        totalChars += content.length;
      }
      if (totalChars > MAX_TOTAL_CHARS || !Object.prototype.hasOwnProperty.call(input.files, input.entrypoint)) {
        throw createRunnerError("Workspace exceeds its limits or entrypoint is missing.", 400);
      }
    }
    if (!isSnippet && !isWorkspace) {
      throw createRunnerError("Invalid JavaScript execution request.", 400);
    }
    let runnerUrl;
    try {
      runnerUrl = new URL(url);
    } catch (cause) {
      throw createRunnerError("Execution runner URL is invalid.", 503, cause);
    }
    if (runnerUrl.protocol !== "https:" &&
        !(runnerUrl.protocol === "http:" && ["localhost", "127.0.0.1"].includes(runnerUrl.hostname))) {
      throw createRunnerError("Execution runner must use HTTPS.", 503);
    }

    const controller = new AbortController();
    const timeout = setTimeout(() => controller.abort(), timeoutMs);
    try {
      const endpoint = new URL("/v1/execute", runnerUrl);
      const response = await fetchImpl(endpoint, {
        method: "POST",
        redirect: "error",
        signal: controller.signal,
        headers: {
          authorization: `Bearer ${token}`,
          "content-type": "application/json",
          accept: "application/json"
        },
        body: JSON.stringify(input)
      });
      const declaredLength = Number(response.headers.get("content-length") || 0);
      if (declaredLength > 220000) {
        throw createRunnerError("Execution runner response exceeded the size limit.");
      }
      const text = await readBoundedText(response, 220000);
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
