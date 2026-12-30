const MODEL_ALIASES = Object.freeze({
  "studio-nexus-99": "nexus",
  "studio-code-x": "code"
});

function resolveRoute(model) {
  const route = MODEL_ALIASES[String(model || "").toLowerCase()];
  if (!route) {
    const error = new Error("Unsupported STUDIO model alias.");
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
        model: config.groqModel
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
      model: config.groqModel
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
