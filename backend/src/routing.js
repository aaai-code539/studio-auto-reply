const MODEL_ALIASES = Object.freeze({
  "studio-nexus-99": "nexus",
  "studio-code-x": "code"
});

const CODE_MARKERS = Object.freeze([
  "```", "코드", "코딩", "프로그래밍", "함수", "클래스", "메서드",
  "컴파일", "런타임", "디버깅", "버그", "구현",
  "리팩터링", "빌드", "스크립트", "api2", "sdk", "javascript",
  "typescript", "python", "node.js", "rhino", "messengerbot",
  "stack trace", "traceback", "syntaxerror", "referenceerror",
  "typeerror", "npm", "react", "android", "kotlin", "sql",
  "function ", "class ", "const ", "let ", "var ", "=>"
]);

const DEBATE_MARKERS = Object.freeze([
  "키배", "논쟁", "토론", "반박", "주장", "반례", "입증 책임",
  "논점", "논리적 오류", "허수아비 논증", "인과관계", "논증",
  "debate", "rebuttal", "argument"
]);

function normalizeModelAlias(model) {
  return String(model || "")
    .trim()
    .toLowerCase()
    .replace(/[ _]+/g, "-");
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

function resolveTaskMode(mode, messages) {
  if (mode !== undefined && typeof mode !== "string") {
    const error = new Error("task_mode must be a string.");
    error.statusCode = 400;
    throw error;
  }

  const normalizedMode = typeof mode === "string" && mode.trim()
    ? mode.trim().toLowerCase()
    : "auto";
  const explicitModes = ["auto", "coding", "debate", "general"];

  if (!explicitModes.includes(normalizedMode)) {
    const error = new Error("task_mode must be auto, coding, debate, or general.");
    error.statusCode = 400;
    throw error;
  }

  if (normalizedMode !== "auto") return normalizedMode;

  const userMessages = messages
    .filter((message) => message.role === "user")
    .slice(-2);
  const requestText = userMessages
    .map((message) => message.content)
    .join(" ")
    .toLowerCase();

  if (CODE_MARKERS.some((marker) => requestText.includes(marker))) return "coding";
  if (DEBATE_MARKERS.some((marker) => requestText.includes(marker))) return "debate";
  return "general";
}

function resolveProviderRoute(requestedRoute, taskMode) {
  if (requestedRoute === "code") return "code";
  return requestedRoute === "nexus" && taskMode === "coding"
    ? "code"
    : requestedRoute;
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

module.exports = { resolveRoute, resolveTaskMode, resolveProviderRoute, buildProviderOrder };
