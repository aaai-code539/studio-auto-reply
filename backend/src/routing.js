const MODEL_ALIASES = Object.freeze({
  "studio-nexus-99": "nexus",
  "studio-code-x": "code"
});

function normalizeModelAlias(model) {
  return String(model || "")
    .trim()
    .toLowerCase()
    .replace(/[\\s_]+/g, "-");
}

function resolveRoute(model) {
  const normalizedModel = normalizeModelAlias(model);
  const route = MODEL_ALIASES[normalizedModel];
  if (!route) {
    const error = new Error("Unsupported STUDIO model alias. Use Studio Nexus-99 or Studio Code-X.");
    error.statusCode = 400;
    throw error;
  }
  return route;
}

function buildProviderOrder(route, config) {
  if (route === "code") {
    const order = [];
    if (config.openRouterApiKey && config.openRouterModel) {
      order.push({
        name: "openrouter",
        endpoint: "https://openrouter.ai/api/v1/chat/completions",
        apiKey: config.openRouterApiKey,
        model: config.openRouterModel
      });
    }
    if (config.groqApiKey) {
      order.push({
        name: "groq",
        endpoint: "https://api.groq.com/openai/v1/chat/completions",
        apiKey: config.groqApiKey,
        model: config.groqModel,
        reasoningEffort: "medium"
      });
    }
    return order;
  }

  const order = [];
  if (config.groqApiKey) {
    order.push({
      name: "groq",
      endpoint: "https://api.groq.com/openai/v1/chat/completions",
      apiKey: config.groqApiKey,
      model: config.groqModel,
      reasoningEffort: "high"
    });
  }
  const fallbackModel = config.openRouterFallbackModel || config.openRouterModel;
  if (config.openRouterApiKey && fallbackModel) {
    order.push({
      name: "openrouter",
      endpoint: "https://openrouter.ai/api/v1/chat/completions",
      apiKey: config.openRouterApiKey,
      model: fallbackModel
    });
  }
  return order;
}

module.exports = { resolveRoute, buildProviderOrder };
