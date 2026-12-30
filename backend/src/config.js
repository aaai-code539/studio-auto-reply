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

function loadConfig(env = process.env) {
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
    runnerUrl: env.CODE_RUNNER_URL || "",
    runnerToken: env.CODE_RUNNER_TOKEN || "",
    workerToken: env.CODE_WORKER_TOKEN || "",
    executionTimeoutMs: Math.min(15000, readPositiveInteger(env, "CODE_EXECUTION_TIMEOUT_MS", DEFAULTS.executionTimeoutMs))
  });
}

module.exports = { loadConfig };
