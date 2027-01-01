"use strict";

const test = require("node:test");
const assert = require("node:assert/strict");
const {
  DEFAULT_MODELS,
  QUALITY_TARGET,
  parseModelList,
  extractResponseText,
  requestCompletion,
  runBenchmark
} = require("../benchmarks/code-model-benchmark");

test("quality target is aspirational and requires repeated executable evidence", () => {
  assert.equal(QUALITY_TARGET.name, "Claude Opus 5.5-class coding capability");
  assert.equal(QUALITY_TARGET.status, "aspirational_benchmark_target");
  assert.ok(QUALITY_TARGET.dimensions.includes("root_cause_debugging"));
  assert.match(QUALITY_TARGET.acceptance, /repeated independent runs/);
});

test("bounded-config-parser is executed in the isolated test runner", async () => {
  const fence = String.fromCharCode(96, 96, 96);
  const answer = [
    fence + "js",
    "function parseBoundedInteger(raw, fallback, min, max) {",
    "  if (!Number.isSafeInteger(fallback) || !Number.isSafeInteger(min) || !Number.isSafeInteger(max)) throw new TypeError('safe integers required');",
    "  if (min > max) throw new RangeError('invalid range');",
    "  if (fallback < min || fallback > max) throw new RangeError('fallback outside range');",
    "  if (typeof raw !== 'string') return fallback;",
    "  const value = raw.trim();",
    "  if (!/^\\d+$/.test(value)) return fallback;",
    "  const parsed = Number(value);",
    "  if (!Number.isSafeInteger(parsed) || parsed < min || parsed > max) return fallback;",
    "  return parsed;",
    "}",
    "module.exports = parseBoundedInteger;",
    fence
  ].join("\n");
  let calls = 0;
  const report = await runBenchmark({
    models: ["candidate/one:free"],
    cases: [{
      id: "bounded-config-parser",
      evaluatorId: "coding-implementation",
      checks: [["function", /parseBoundedInteger/]],
      prompt: "Implement parser."
    }],
    apiKey: "test-secret",
    intervalMs: 0,
    executeGeneratedCodeImpl: async (caseId, content) => {
      calls += 1;
      assert.equal(caseId, "bounded-config-parser");
      assert.equal(content, answer);
      return { status: "passed", exitCode: 0, stdout: "2 tests passed", stderr: "" };
    },
    fetchImpl: async () => new Response(JSON.stringify({
      choices: [{ message: { content: answer }, finish_reason: "stop" }]
    }), { status: 200 })
  });
  assert.equal(calls, 1);
  assert.equal(report.results[0].execution.status, "passed");
  assert.equal(report.results[0].checks.at(-1).name, "격리 환경 독립 실행 테스트");
});

test("default model candidates use currently documented free OpenRouter IDs", () => {
  assert.deepEqual(DEFAULT_MODELS, [
    "z-ai/glm-5.3:free",
    "particle-ai/particle-1:free",
    "recursive/flint-v1.1:free",
    "nvidia/nemotron-3.5-lightning:free"
  ]);
  assert.deepEqual(parseModelList("  model-a:free, model-b:free "), [
    "model-a:free",
    "model-b:free"
  ]);
});

test("model list rejects malformed, duplicate, and excessive candidates", () => {
  assert.throws(() => parseModelList("valid/model:free,"));
  assert.throws(() => parseModelList("same/model:free,same/model:free"), /duplicate/);
  assert.throws(() => parseModelList("a:free,b:free,c:free,d:free,e:free,f:free,g:free,h:free,i:free"));
  assert.throws(() => parseModelList("bad model:free"));
});

test("response text extraction supports string and text-part content", () => {
  assert.equal(extractResponseText("hello"), "hello");
  assert.equal(extractResponseText([
    { type: "text", text: "first" },
    { type: "image", image_url: "not-used" },
    { type: "text", text: "second" }
  ]), "firstsecond");
  assert.equal(extractResponseText(null), "");
});

test("requestCompletion sends the selected model and extracts provider output", async () => {
  let request;
  const result = await requestCompletion({
    model: "candidate/model:free",
    prompt: "Write a function.",
    apiKey: "test-secret",
    timeoutMs: 1000,
    fetchImpl: async (url, options) => {
      request = { url, options, body: JSON.parse(options.body) };
      return new Response(JSON.stringify({
        choices: [{
          message: { role: "assistant", content: [{ type: "text", text: "function answer() {}" }] },
          finish_reason: "stop"
        }],
        usage: { prompt_tokens: 10, completion_tokens: 5, total_tokens: 15 }
      }), { status: 200, headers: { "content-type": "application/json" } });
    }
  });

  assert.equal(request.url, "https://openrouter.ai/api/v1/chat/completions");
  assert.equal(request.options.headers.authorization, "Bearer test-secret");
  assert.equal(request.body.model, "candidate/model:free");
  assert.equal(request.body.temperature, 0.1);
  assert.equal(result.content, "function answer() {}");
  assert.equal(result.finishReason, "stop");
  assert.equal(result.usage.total_tokens, 15);
});

test("requestCompletion reports HTTP failures without exposing provider response bodies", async () => {
  await assert.rejects(
    requestCompletion({
      model: "candidate/model:free",
      prompt: "prompt",
      apiKey: "test-secret",
      timeoutMs: 1000,
      fetchImpl: async () => new Response(JSON.stringify({
        error: { message: "private provider diagnostic" }
      }), { status: 429 })
    }),
    (error) => {
      assert.equal(error.statusCode, 429);
      assert.doesNotMatch(error.message, /private provider diagnostic/);
      return true;
    }
  );
});

test("runBenchmark scores each candidate with the same cases", async () => {
  const caseDefinition = {
    id: "group-by-stable",
    evaluatorId: "coding-implementation",
    prompt: "Implement groupByStable."
  };
  const fence = String.fromCharCode(96, 96, 96);
  const answer = [
    "The algorithm never mutates the input array.",
    fence + "js",
    "function groupByStable(items, keySelector) {",
    "  if (!Array.isArray(items) || typeof keySelector !== 'function') throw new TypeError('invalid');",
    "  const groups = new Map();",
    "  for (const item of items) {",
    "    const key = String(keySelector(item));",
    "    if (!groups.has(key)) groups.set(key, []);",
    "    groups.get(key).push(item);",
    "  }",
    "  return groups;",
    "}",
    fence,
    fence + "js",
    "const key = '__proto__';",
    fence,
    "node --test groupByStable.test.js"
  ].join("\n");

  let calls = 0;
  const report = await runBenchmark({
    models: ["candidate/one:free", "candidate/two:free"],
    cases: [caseDefinition],
    apiKey: "test-secret",
    intervalMs: 0,
    executeGeneratedCodeImpl: async () => ({ status: "passed", exitCode: 0, stdout: "4 tests passed", stderr: "" }),
    fetchImpl: async (_url, options) => {
      calls += 1;
      assert.equal(JSON.parse(options.body).messages[0].content, caseDefinition.prompt);
      return new Response(JSON.stringify({
        choices: [{ message: { content: answer }, finish_reason: "stop" }],
        usage: { total_tokens: 100 }
      }), { status: 200 });
    }
  });

  assert.equal(calls, 2);
  assert.equal(report.results.length, 2);
  assert.equal(report.leaderboard[0].score_percent, 100);
  assert.equal(report.leaderboard[0].attempted_cases, 1);
  assert.equal(report.version, 2);
  assert.equal(report.quality_target.status, "aspirational_benchmark_target");
  assert.equal(report.results[0].execution.status, "passed");
  assert.equal(report.results[0].checks.at(-1).name, "격리 환경 독립 실행 테스트");
});

test("runBenchmark stops after HTTP 429 to avoid consuming more free-tier quota", async () => {
  let calls = 0;
  const report = await runBenchmark({
    models: ["candidate/one:free", "candidate/two:free"],
    cases: [
      { id: "case-one", evaluatorId: "unknown", prompt: "one" },
      { id: "case-two", evaluatorId: "unknown", prompt: "two" }
    ],
    apiKey: "test-secret",
    intervalMs: 0,
    fetchImpl: async () => {
      calls += 1;
      return new Response("rate limited", { status: 429 });
    }
  });

  assert.equal(calls, 1);
  assert.equal(report.rate_limited, true);
  assert.equal(report.results.length, 1);
  assert.equal(report.leaderboard[1].attempted_cases, 0);
});
