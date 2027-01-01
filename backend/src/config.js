const DEFAULTS = Object.freeze({
  host: "0.0.0.0",
  port: 8787,
  requestTimeoutMs: 25000,
  maxRequestBytes: 2000000,
  rateLimitPerMinute: 30,
  executionTimeoutMs: 10000
});

function readPositiveInteger(env, key, fallback) {
  const raw = env[key];
  if (raw === undefined || raw === "") return fallback;
  const value = Number(raw);
  if (!Number.isSafeInteger(value) || value <= 0) {
    throw new Error(`Invalid positive integer for ${key}`);
  }
  return value;
}

function readCodeRunnerUrl(env) {
  const raw = env.CODE_RUNNER_URL || "";
  if (!raw) return "";

  let parsed;
  try {
    parsed = new URL(raw);
  } catch (cause) {
    throw new Error("CODE_RUNNER_URL must be a valid absolute URL.", { cause });
  }

  const isLocalHttp = parsed.protocol === "http:" &&
    ["localhost", "127.0.0.1", "[::1]"].includes(parsed.hostname);
  if (parsed.protocol !== "https:" && !isLocalHttp) {
    throw new Error("CODE_RUNNER_URL must use HTTPS outside local development.");
  }
  if (parsed.username || parsed.password || parsed.search || parsed.hash ||
      parsed.pathname !== "/v1/execute") {
    throw new Error("CODE_RUNNER_URL must point directly to /v1/execute without credentials, query, or fragment.");
  }
  return parsed.toString();
}

function loadConfig(env = process.env) {
  const codeRunnerUrl = readCodeRunnerUrl(env);
  const codeRunnerToken = env.CODE_RUNNER_TOKEN || "";
  if (codeRunnerUrl && !codeRunnerToken) {
    throw new Error("CODE_RUNNER_TOKEN is required when CODE_RUNNER_URL is configured.");
  }
  const corsOrigins = (env.CORS_ORIGINS || "")
    .split(",")
    .map((origin) => origin.trim())
    .filter(Boolean);

  return Object.freeze({
    host: env.HOST || DEFAULTS.host,
    port: readPositiveInteger(env, "PORT", DEFAULTS.port),
    apiToken: env.STUDIO_API_TOKEN || "",
    groqApiKey: env.GROQ_API_KEY || "",
    groqModel: env.GROQ_MODEL || "openai/gpt-oss-120b",
    openRouterApiKey: env.OPENROUTER_API_KEY || "",
    openRouterModel: env.OPENROUTER_MODEL || "",
    openRouterFallbackModel: env.OPENROUTER_FALLBACK_MODEL || "",
    corsOrigins: Object.freeze(corsOrigins),
    requestTimeoutMs: readPositiveInteger(env, "REQUEST_TIMEOUT_MS", DEFAULTS.requestTimeoutMs),
    maxRequestBytes: readPositiveInteger(env, "MAX_REQUEST_BYTES", DEFAULTS.maxRequestBytes),
    rateLimitPerMinute: readPositiveInteger(env, "RATE_LIMIT_PER_MINUTE", DEFAULTS.rateLimitPerMinute),
    workerToken: env.CODE_WORKER_TOKEN || "",
    codeRunnerUrl,
    codeRunnerToken,
    executionTimeoutMs: Math.min(15000, readPositiveInteger(env, "CODE_EXECUTION_TIMEOUT_MS", DEFAULTS.executionTimeoutMs))
  });
}

module.exports = { loadConfig };
