const test = require("node:test");
const assert = require("node:assert/strict");
const { resolveRoute, buildProviderOrder } = require("../src/routing");
const { isRetryableStatus } = require("../src/providers");
const { loadConfig } = require("../src/config");

test("model aliases resolve to isolated routes", () => {
  assert.equal(resolveRoute("studio-nexus-99"), "nexus");
  assert.equal(resolveRoute("Studio Nexus-99"), "nexus");
  assert.equal(resolveRoute("  STUDIO   NEXUS 99  "), "nexus");
  assert.equal(resolveRoute("STUDIO-CODE-X"), "code");
  assert.equal(resolveRoute("Studio Code-X"), "code");
  assert.throws(() => resolveRoute("gpt-6"), { statusCode: 400 });
});

test("Nexus-99 prefers Groq and uses OpenRouter as fallback", () => {
  const config = {
    groqApiKey: "groq-key",
    groqModel: "openai/gpt-oss-120b",
    openRouterApiKey: "or-key",
    openRouterModel: "vendor/model"
  };
  const providers = buildProviderOrder("nexus", config);
  assert.deepEqual(providers.map((provider) => provider.name), ["groq", "openrouter"]);
});

test("Code-X prefers configured OpenRouter and falls back to Groq", () => {
  const config = {
    groqApiKey: "groq-key",
    groqModel: "openai/gpt-oss-120b",
    openRouterApiKey: "or-key",
    openRouterModel: "vendor/code-model"
  };
  const providers = buildProviderOrder("code", config);
  assert.deepEqual(providers.map((provider) => provider.name), ["openrouter", "groq"]);
});

test("missing provider configuration does not invent a model", () => {
  const config = {
    groqApiKey: "",
    groqModel: "openai/gpt-oss-120b",
    openRouterApiKey: "or-key",
    openRouterModel: ""
  };
  assert.deepEqual(buildProviderOrder("nexus", config), []);
  assert.deepEqual(buildProviderOrder("code", config), []);
});

test("only transient upstream statuses are retryable", () => {
  assert.equal(isRetryableStatus(429), true);
  assert.equal(isRetryableStatus(503), true);
  assert.equal(isRetryableStatus(401), false);
  assert.equal(isRetryableStatus(400), false);
});

test("configuration rejects malformed numeric values", () => {
  assert.throws(() => loadConfig({ PORT: "zero" }), /Invalid positive integer/);
});

test("Nexus-99 uses its dedicated fallback without changing Code-X primary", () => {
  const config = {
    groqApiKey: "groq-key",
    groqModel: "openai/gpt-oss-120b",
    openRouterApiKey: "or-key",
    openRouterModel: "vendor/code-model",
    openRouterFallbackModel: "openrouter/free"
  };

  const nexusProviders = buildProviderOrder("nexus", config);
  const codeProviders = buildProviderOrder("code", config);

  assert.equal(nexusProviders[0].reasoningEffort, "high");
  assert.equal(codeProviders[1].reasoningEffort, "medium");
  assert.equal(nexusProviders[1].model, "openrouter/free");
  assert.equal(codeProviders[0].model, "vendor/code-model");
});
