"use strict";

const fs = require("node:fs/promises");
const path = require("node:path");
const { evaluateSemanticChecks } = require("./nexus99-evaluator");

const OPENROUTER_URL = "https://openrouter.ai/api/v1/chat/completions";
const DEFAULT_INTERVAL_MS = 3500;
const DEFAULT_TIMEOUT_MS = 90000;
const MAX_CANDIDATES = 8;

const DEFAULT_MODELS = Object.freeze([
  "z-ai/glm-5.4:free",
  "particle-ai/particle-1:free",
  "recursive/flint-v1.1:free"
]);

const CASES = Object.freeze([
  Object.freeze({
    id: "group-by-stable",
    evaluatorId: "coding-implementation",
    prompt: [
      "You are implementing a production Node.js 22 module.",
      "Implement groupByStable(items, keySelector) and provide complete node:test tests.",
      "Requirements: preserve first-seen group order and item order; normalize keys with String(keySelector(item)); safely handle '__proto__', 'constructor', and other prototype-like keys; never mutate items; reject non-array items and non-function keySelector with TypeError.",
      "Export the function with module.exports. Tests must cover empty input, duplicate keys, prototype-like keys, object-key stringification, stable ordering, and invalid arguments.",
      "Return complete implementation and tests in separate JavaScript code fences. Explain why the chosen data structure is safe."
    ].join("\n")
  }),
  Object.freeze({
    id: "async-single-flight",
    evaluatorId: "debug-concurrency",
    prompt: [
      "Fix this Node.js 22 cache race condition:",
      "const cache = new Map();",
      "async function getUser(id) { if (cache.has(id)) return cache.get(id); const value = await fetchUser(id); cache.set(id, value); return value; }",
      "Implement createUserCache(fetchUser) returning getUser(id). Concurrent calls for the same id must share exactly one in-flight fetch. Successful values are cached. Rejected fetches must not poison the cache and must be retryable. Different IDs may fetch concurrently. Do not swallow errors.",
      "Return the complete implementation and node:test tests. Include Promise.all concurrency tests, a fetch call counter, rejection followed by successful retry, and independent IDs. Explain the race and cleanup strategy."
    ].join("\n")
  }),
  Object.freeze({
    id: "rhino-es5-compatibility",
    evaluatorId: "messengerbot-rhino-es5",
    prompt: [
      "Write a MessengerBotR v41 / API2 / Rhino ES5-compatible command handler.",
      "It must handle '*_핑' by returning 'PONG' and '*_통계' by returning the number of handled commands.",
      "Use only ES5 syntax: var, function declarations, ordinary for loops, arrays, and plain objects. Do not use let, const, arrow functions, template strings, class, spread, for-of, Map, Set, Promise, async/await, or eval.",
      "Avoid duplicate global declarations. Safely read the event message and room name. Do not invent MessengerBot API methods: clearly label any event-registration or reply method that is not verified against an API2 reference as an assumption.",
      "Return one complete JavaScript code block and briefly identify unverified API assumptions."
    ].join("\n")
  })
]);

function parseModelList(raw) {
  const source = typeof raw === "string" && raw.trim()
    ? raw
    : DEFAULT_MODELS.join(",");
  const models = source.split(",").map((value) => value.trim());
  const validModelId = /^~?[a-z0-9][a-z0-9._/-]*(?::[a-z0-9._-]+)?$/i;

  if (models.length < 1 || models.length > MAX_CANDIDATES ||
      models.some((model) => !validModelId.test(model))) {
    throw new Error("CODE_BENCHMARK_MODELS must contain 1 to 8 valid comma-separated OpenRouter model IDs.");
  }
  if (new Set(models).size !== models.length) {
    throw new Error("CODE_BENCHMARK_MODELS must not contain duplicate model IDs.");
  }
  return models;
}

function extractResponseText(content) {
  if (typeof content === "string") return content;
  if (!Array.isArray(content)) return "";
  return content
    .filter((part) => part && typeof part === "object" &&
      part.type === "text" && typeof part.text === "string")
    .map((part) => part.text)
    .join("");
}

async function requestCompletion({
  model,
  prompt,
  apiKey,
  fetchImpl = fetch,
  timeoutMs = DEFAULT_TIMEOUT_MS
}) {
  if (typeof apiKey !== "string" || !apiKey.trim()) {
    throw new Error("OPENROUTER_API_KEY is required.");
  }
  if (typeof fetchImpl !== "function") {
    throw new TypeError("fetchImpl must be a function.");
  }
  if (!Number.isSafeInteger(timeoutMs) || timeoutMs <= 0) {
    throw new RangeError("timeoutMs must be a positive integer.");
  }

  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeoutMs);

  try {
    let response;
    try {
      response = await fetchImpl(OPENROUTER_URL, {
        method: "POST",
        redirect: "error",
        signal: controller.signal,
        headers: {
          authorization: "Bearer " + apiKey,
          "content-type": "application/json",
          accept: "application/json",
          "http-referer": "https://github.com/aaai-code539/studio-auto-reply",
          "x-title": "STUDIO Code-X Model Benchmark"
        },
        body: JSON.stringify({
          model,
          messages: [{ role: "user", content: prompt }],
          temperature: 0.1,
          max_tokens: 4096,
          stream: false
        })
      });
    } catch (cause) {
      if (controller.signal.aborted) {
        const error = new Error("OpenRouter request timed out.", { cause });
        error.statusCode = 504;
        throw error;
      }
      throw cause;
    }

    let raw;
    try {
      raw = await response.text();
    } catch (cause) {
      const error = new Error("OpenRouter response could not be read.", { cause });
      error.statusCode = 502;
      throw error;
    }

    let data;
    try {
      data = JSON.parse(raw);
    } catch (cause) {
      const error = new Error("OpenRouter returned invalid JSON.", { cause });
      error.statusCode = 502;
      throw error;
    }

    if (!response.ok) {
      const error = new Error("OpenRouter request failed with HTTP " + response.status + ".");
      error.statusCode = response.status;
      throw error;
    }

    const choice = data?.choices?.[0];
    const content = extractResponseText(choice?.message?.content).trim();
    if (!content) {
      const error = new Error("Model returned an empty response.");
      error.statusCode = 502;
      throw error;
    }

    return {
      content,
      finishReason: choice?.finish_reason || null,
      usage: data?.usage && typeof data.usage === "object" ? data.usage : null
    };
  } finally {
    clearTimeout(timer);
  }
}

function buildLeaderboard(models, results) {
  return models.map((model) => {
    const modelResults = results.filter((result) => result.model === model);
    const successful = modelResults.filter((result) => Array.isArray(result.checks));
    const passedChecks = successful.reduce(
      (sum, result) => sum + result.checks.filter((check) => check.passed).length,
      0
    );
    const totalChecks = successful.reduce(
      (sum, result) => sum + result.checks.length,
      0
    );

    return {
      model,
      attempted_cases: modelResults.length,
      completed_cases: successful.length,
      failed_cases: modelResults.length - successful.length,
      passed_checks: passedChecks,
      total_checks: totalChecks,
      score_percent: totalChecks === 0
        ? null
        : Math.round((passedChecks / totalChecks) * 1000) / 10
    };
  }).sort((left, right) => {
    if (left.score_percent === null && right.score_percent !== null) return 1;
    if (right.score_percent === null && left.score_percent !== null) return -1;
    if (left.score_percent !== right.score_percent) {
      return (right.score_percent || 0) - (left.score_percent || 0);
    }
    if (left.completed_cases !== right.completed_cases) {
      return right.completed_cases - left.completed_cases;
    }
    return left.model.localeCompare(right.model);
  });
}

function delay(milliseconds) {
  return new Promise((resolve) => setTimeout(resolve, milliseconds));
}

async function runBenchmark({
  models = DEFAULT_MODELS,
  cases = CASES,
  apiKey,
  fetchImpl = fetch,
  timeoutMs = DEFAULT_TIMEOUT_MS,
  intervalMs = DEFAULT_INTERVAL_MS,
  wait = delay
}) {
  if (!Array.isArray(models) || models.length < 1 || models.length > MAX_CANDIDATES) {
    throw new TypeError("models must be an array containing 1 to 8 model IDs.");
  }
  if (!Array.isArray(cases) || cases.length < 1) {
    throw new TypeError("cases must be a non-empty array.");
  }
  if (typeof wait !== "function") {
    throw new TypeError("wait must be a function.");
  }

  const results = [];
  let rateLimited = false;

  for (const model of models) {
    for (const testCase of cases) {
      if (rateLimited) break;
      if (results.length > 0 && intervalMs > 0) {
        await wait(intervalMs);
      }

      const startedAt = Date.now();
      try {
        const completion = await requestCompletion({
          model,
          prompt: testCase.prompt,
          apiKey,
          fetchImpl,
          timeoutMs
        });
        const checks = evaluateSemanticChecks(
          { id: testCase.evaluatorId },
          completion.content
        );
        checks.push({
          name: "응답 잘림 없음",
          passed: completion.finishReason !== "length"
        });

        results.push({
          model,
          case_id: testCase.id,
          elapsed_ms: Date.now() - startedAt,
          finish_reason: completion.finishReason,
          usage: completion.usage,
          passed_checks: checks.filter((check) => check.passed).length,
          total_checks: checks.length,
          checks,
          response: completion.content
        });
      } catch (error) {
        results.push({
          model,
          case_id: testCase.id,
          elapsed_ms: Date.now() - startedAt,
          error: {
            status_code: Number.isInteger(error.statusCode) ? error.statusCode : null,
            message: error.message
          }
        });
        if (error.statusCode === 429) rateLimited = true;
      }
    }
  }

  return {
    benchmark: "STUDIO Code-X candidate screening",
    version: 1,
    created_at: new Date().toISOString(),
    models,
    cases: cases.map((testCase) => testCase.id),
    rate_limited: rateLimited,
    leaderboard: buildLeaderboard(models, results),
    results,
    limitations: [
      "This screening evaluator checks response structure and explicit requirements; it does not prove semantic correctness.",
      "Generated code is not executed by this benchmark. Use the isolated workspace runner for execution tests before selecting a production model.",
      "Free model availability and provider limits can change. A failed request is availability data, not a zero-quality model score."
    ]
  };
}

async function main() {
  const apiKey = process.env.OPENROUTER_API_KEY;
  if (!apiKey) {
    throw new Error("Set OPENROUTER_API_KEY in the environment. The key is never written to the report.");
  }

  const models = parseModelList(process.env.CODE_BENCHMARK_MODELS);
  const report = await runBenchmark({ models, apiKey });
  const outputDirectory = path.join(__dirname, "results");
  await fs.mkdir(outputDirectory, { recursive: true });

  const filename = "code-models-" +
    new Date().toISOString().replace(/[:.]/g, "-") + ".json";
  const outputPath = path.join(outputDirectory, filename);
  await fs.writeFile(outputPath, JSON.stringify(report, null, 2) + "\n", {
    mode: 0o600
  });

  process.stdout.write(JSON.stringify({
    report: outputPath,
    rate_limited: report.rate_limited,
    leaderboard: report.leaderboard
  }, null, 2) + "\n");

  if (report.results.length === 0 ||
      report.results.every((result) => result.error)) {
    process.exitCode = 1;
  }
}

if (require.main === module) {
  main().catch((error) => {
    process.stderr.write((error.stack || error.message) + "\n");
    process.exitCode = 1;
  });
}

module.exports = {
  DEFAULT_MODELS,
  CASES,
  parseModelList,
  extractResponseText,
  requestCompletion,
  buildLeaderboard,
  runBenchmark
};
