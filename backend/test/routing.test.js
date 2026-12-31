const test = require("node:test");
const assert = require("node:assert/strict");
const { resolveRoute, resolveTaskMode, resolveProviderRoute, buildProviderOrder } = require("../src/routing");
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


test("Nexus-99 auto-detects coding, debate, and general reasoning tasks", () => {
  assert.equal(
    resolveTaskMode("auto", [{ role: "user", content: "MessengerBotR v41 Rhino ES5 코드 작성해" }]),
    "coding"
  );
  assert.equal(
    resolveTaskMode("auto", [{ role: "user", content: "이 주장을 논리적으로 반박하고 반례를 들어줘" }]),
    "debate"
  );
  assert.equal(
    resolveTaskMode("auto", [{ role: "user", content: "비복원 추출 확률을 계산해줘" }]),
    "general"
  );
});

test("Nexus-99 explicit task mode overrides automatic detection", () => {
  const messages = [{ role: "user", content: "이 코드를 수정해줘" }];
  assert.equal(resolveTaskMode("debate", messages), "debate");
  assert.equal(resolveTaskMode("coding", messages), "coding");
  assert.equal(resolveTaskMode("general", messages), "general");
});

test("Nexus-99 rejects invalid task mode values", () => {
  assert.throws(
    () => resolveTaskMode("unsafe", [{ role: "user", content: "hello" }]),
    (error) => error.statusCode === 400
  );
  assert.throws(
    () => resolveTaskMode(true, [{ role: "user", content: "hello" }]),
    (error) => error.statusCode === 400
  );
});


test("Nexus-99 maps coding tasks to Code-X providers but keeps debate on reasoning providers", () => {
  assert.equal(resolveProviderRoute("nexus", "coding"), "code");
  assert.equal(resolveProviderRoute("nexus", "debate"), "nexus");
  assert.equal(resolveProviderRoute("nexus", "general"), "nexus");
  assert.equal(resolveProviderRoute("code", "general"), "code");
});
