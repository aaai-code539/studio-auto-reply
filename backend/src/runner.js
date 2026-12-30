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

function createCodeRunner({ queue }) {
  return async function executeCode(input) {
    if (!queue || typeof queue.submit !== "function") {
      throw createRunnerError("Termux execution worker is not configured.", 503);
    }
    validateExecutionInput(input);
    const result = await queue.submit(input);
    return validateExecutionResult(result);
  };
}

module.exports = {
  createCodeRunner,
  validateExecutionInput,
  validateExecutionResult,
  MAX_CODE_CHARS,
  MAX_OUTPUT_CHARS
};
