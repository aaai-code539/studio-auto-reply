const MAX_CODE_CHARS = 20000;
const MAX_OUTPUT_CHARS = 16000;
const MAX_FILES = 30;
const MAX_FILE_CHARS = 50000;
const MAX_TOTAL_CHARS = 300000;

function createRunnerError(message, statusCode = 502) {
  const error = new Error(message);
  error.statusCode = statusCode;
  return error;
}

function validateExecutionInput(input) {
  if (!input || typeof input !== "object" || Array.isArray(input) ||
      input.language !== "javascript") {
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
    for (const [path, source] of Object.entries(input.files)) {
      if (typeof path !== "string" || path.length > 240 || path.startsWith("/") ||
          path.includes("\\") || path.includes("\0") ||
          path.split("/").some((part) => !part || part === "." || part === "..") ||
          typeof source !== "string" || source.length > MAX_FILE_CHARS) {
        throw createRunnerError("Workspace contains an invalid path or file.", 400);
      }
      totalChars += source.length;
    }
    if (totalChars > MAX_TOTAL_CHARS ||
        !Object.prototype.hasOwnProperty.call(input.files, input.entrypoint)) {
      throw createRunnerError("Workspace exceeds its limits or entrypoint is missing.", 400);
    }
  }
  if (!isSnippet && !isWorkspace) {
    throw createRunnerError("Invalid JavaScript execution request.", 400);
  }
}

function validateExecutionResult(data) {
  if (!data || typeof data !== "object" ||
      typeof data.stdout !== "string" || typeof data.stderr !== "string" ||
      !Number.isInteger(data.exitCode) || typeof data.timedOut !== "boolean" ||
      !Number.isFinite(data.durationMs) || data.durationMs < 0) {
    throw createRunnerError("Execution runner returned an invalid result.");
  }
  return {
    language: "javascript",
    stdout: data.stdout.slice(0, MAX_OUTPUT_CHARS),
    stderr: data.stderr.slice(0, MAX_OUTPUT_CHARS),
    exitCode: data.exitCode,
    timedOut: data.timedOut,
    durationMs: data.durationMs
  };
}

function requireExecutedTestCase(result, entrypoint) {
  if (result.exitCode !== 0 || result.timedOut) return result;

  const fileName = entrypoint.slice(entrypoint.lastIndexOf("/") + 1);
  const hasNamedTest = result.stdout.split(/\\r?\\n/).some((line) => {
    const prefix = "# Subtest: ";
    const normalizedLine = line.trimStart();
    return normalizedLine.startsWith(prefix) &&
      normalizedLine.slice(prefix.length).trim() !== fileName;
  });
  const passedMatch = /^# pass (\\d+)$/m.exec(result.stdout);
  const failedMatch = /^# fail (\\d+)$/m.exec(result.stdout);

  if (hasNamedTest && passedMatch && Number(passedMatch[1]) > 0 &&
      failedMatch && Number(failedMatch[1]) === 0) {
    return result;
  }

  return {
    ...result,
    exitCode: 1,
    stderr: [result.stderr, "Test mode requires at least one executed test case."]
      .filter(Boolean)
      .join("\\n")
  };
}

function createRemoteCodeRunner({ url, token, timeoutMs, fetchImpl }) {
  if (typeof url !== "string" || !url || typeof token !== "string" || !token) {
    throw new TypeError("Remote code runner requires a URL and token.");
  }
  if (!Number.isSafeInteger(timeoutMs) || timeoutMs <= 0) {
    throw new TypeError("Remote code runner timeout must be a positive integer.");
  }
  if (typeof fetchImpl !== "function") {
    throw new TypeError("Remote code runner requires a fetch implementation.");
  }

  const endpoint = new URL(url);
  const isLocalHttp = endpoint.protocol === "http:" &&
    ["localhost", "127.0.0.1", "[::1]"].includes(endpoint.hostname);
  if (endpoint.protocol !== "https:" && !isLocalHttp) {
    throw new TypeError("Remote code runner must use HTTPS outside local development.");
  }
  if (endpoint.username || endpoint.password || endpoint.search || endpoint.hash ||
      endpoint.pathname !== "/v1/execute") {
    throw new TypeError("Remote code runner URL must point directly to /v1/execute.");
  }

  return async function executeRemoteCode(input) {
    validateExecutionInput(input);

    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), timeoutMs);
    try {
      let response;
      try {
        response = await fetchImpl(endpoint.toString(), {
          method: "POST",
          redirect: "error",
          signal: controller.signal,
          headers: {
            authorization: "Bearer " + token,
            "content-type": "application/json",
            accept: "application/json"
          },
          body: JSON.stringify(input)
        });
      } catch (cause) {
        const timedOut = controller.signal.aborted;
        const error = createRunnerError(
          timedOut ? "Remote code runner timed out." : "Remote code runner is unavailable.",
          timedOut ? 504 : 503
        );
        error.cause = cause;
        throw error;
      }

      let raw;
      try {
        raw = await response.text();
      } catch (cause) {
        const error = createRunnerError("Remote code runner returned an unreadable response.");
        error.cause = cause;
        throw error;
      }

      let data;
      try {
        data = JSON.parse(raw);
      } catch (cause) {
        const error = createRunnerError("Remote code runner returned invalid JSON.");
        error.cause = cause;
        throw error;
      }

      if (!response.ok) {
        const statusCode = response.status === 429 || response.status >= 500 ? 503 : 502;
        throw createRunnerError("Remote code runner rejected the execution request.", statusCode);
      }

      const validated = validateExecutionResult(data);
      return input.mode === "test"
        ? requireExecutedTestCase(validated, input.entrypoint)
        : validated;
    } finally {
      clearTimeout(timer);
    }
  };
}

function createCodeRunner({
  queue,
  url = "",
  token = "",
  timeoutMs = 10000,
  fetchImpl = fetch
} = {}) {
  if (url) {
    return createRemoteCodeRunner({ url, token, timeoutMs, fetchImpl });
  }

  return async function executeCode(input) {
    validateExecutionInput(input);
    if (!queue || typeof queue.submit !== "function") {
      throw createRunnerError("Code execution worker is not configured.", 503);
    }
    const result = await queue.submit(input);
    const validated = validateExecutionResult(result);
    return input.mode === "test"
      ? requireExecutedTestCase(validated, input.entrypoint)
      : validated;
  };
}

module.exports = {
  createCodeRunner,
  validateExecutionInput,
  validateExecutionResult,
  MAX_CODE_CHARS,
  MAX_OUTPUT_CHARS
};
