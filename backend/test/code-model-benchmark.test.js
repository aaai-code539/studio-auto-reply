"use strict";

const test = require("node:test");
const assert = require("node:assert/strict");
const {
  DEFAULT_MODELS,
  QUALITY_TARGET,
  parseModelList,
  extractResponseText,
  requestCompletion,
  runBenchmark,
  executeGeneratedCode,
  createMutationVariant,
  assessSpartanCase,
  summarizeSpartanAssessments
} = require("../benchmarks/code-model-benchmark");
const { evaluateSemanticChecks } = require("../benchmarks/nexus99-evaluator");

test("quality target is aspirational and requires repeated executable evidence", () => {
  assert.equal(QUALITY_TARGET.name, "Claude Opus 5.5-class coding capability");
  assert.equal(QUALITY_TARGET.status, "aspirational_benchmark_target");
  assert.ok(QUALITY_TARGET.dimensions.includes("root_cause_debugging"));
  assert.match(QUALITY_TARGET.acceptance, /repeated independent runs/);
});

test("Code-X applies task-specific quality checks instead of groupBy checks to the parser", () => {
  const parserAnswer = [
    "The parser rejects invalid decimal input without coercing arbitrary values.",
    "```js",
    "function parseBoundedInteger(raw, fallback, min, max) {",
    "  if (!Number.isSafeInteger(fallback) || !Number.isSafeInteger(min) || !Number.isSafeInteger(max)) throw new TypeError('safe integers required');",
    "  if (min > max || fallback < min || fallback > max) throw new RangeError('invalid bounds');",
    "  if (typeof raw !== 'string') return fallback;",
    "  const value = raw.trim();",
    "  if (!/^\\d+$/.test(value)) return fallback;",
    "  const parsed = Number(value);",
    "  if (!Number.isSafeInteger(parsed) || parsed < min || parsed > max) return fallback;",
    "  return parsed;",
    "}",
    "module.exports = parseBoundedInteger;",
    "```",
    "Tests use node:test for boundary and invalid-configuration cases."
  ].join("\n");
  const checks = evaluateSemanticChecks({
    id: "coding-implementation",
    caseId: "bounded-config-parser"
  }, parserAnswer);
  assert.equal(checks.length, 6);
  assert.ok(checks.every((check) => check.passed), JSON.stringify(checks));
  assert.ok(checks.every((check) => !check.name.includes("그룹")));
});

test("Code-X keeps groupBy and single-flight checks scoped to their own tasks", () => {
  const groupByAnswer = [
    "The implementation never mutates the input array.",
    "```js",
    "function groupByStable(items, keySelector) {",
    "  if (!Array.isArray(items) || typeof keySelector !== 'function') throw new TypeError('invalid');",
    "  const groups = new Map();",
    "  const prototypeLikeKey = '__proto__';",
    "  return groups;",
    "}",
    "```",
    "Tests use node:test."
  ].join("\n");
  const groupByChecks = evaluateSemanticChecks({
    id: "coding-implementation",
    caseId: "group-by-stable"
  }, groupByAnswer);
  assert.equal(groupByChecks.length, 4);
  assert.ok(groupByChecks.every((check) => check.passed), JSON.stringify(groupByChecks));

  const concurrencyAnswer = [
    "Concurrent calls share the same in-flight promise.",
    "```js",
    "function createUserCache(fetchUser) {",
    "  if (typeof fetchUser !== 'function') throw new TypeError('fetchUser must be a function');",
    "  const pending = new Map();",
    "  return { getUser(id) {",
    "    if (pending.has(id)) return pending.get(id);",
    "    const request = fetchUser(id).finally(() => pending.delete(id));",
    "    pending.set(id, request);",
    "    return request;",
    "  } };",
    "}",
    "```",
    "Tests use node:test, Promise.all and callCount to verify deduplication."
  ].join("\n");
  const concurrencyChecks = evaluateSemanticChecks({
    id: "debug-concurrency",
    caseId: "async-single-flight"
  }, concurrencyAnswer);
  assert.equal(concurrencyChecks.length, 3);
  assert.ok(concurrencyChecks.every((check) => check.passed), JSON.stringify(concurrencyChecks));
});

test("Code-X evaluates cache invalidation races with task-specific checks and isolated execution", async () => {
  const answer = [
    "The root cause is that an older in-flight request can repopulate the cache after invalidation. Request identity prevents stale writes and stale cleanup.",
    "```js",
    "function createInvalidatableCache(fetchValue) {",
    "  if (typeof fetchValue !== 'function') throw new TypeError('fetchValue must be a function');",
    "  const values = new Map();",
    "  const pending = new Map();",
    "  return {",
    "    get(key) {",
    "      if (values.has(key)) return Promise.resolve(values.get(key));",
    "      if (pending.has(key)) return pending.get(key);",
    "      const request = Promise.resolve().then(() => fetchValue(key)).then((value) => {",
    "        if (pending.get(key) === request) values.set(key, value);",
    "        return value;",
    "      }).finally(() => {",
    "        if (pending.get(key) === request) pending.delete(key);",
    "      });",
    "      pending.set(key, request);",
    "      return request;",
    "    },",
    "    invalidate(key) { values.delete(key); pending.delete(key); }",
    "  };",
    "}",
    "module.exports = createInvalidatableCache;",
    "```",
    "Tests use node:test, deferred gates and Promise.all to reproduce invalidation races.",
    "A failed request is retried successfully on a later call.",
    "assert.rejects verifies errors propagate and remain retryable."
  ].join("\n");
  const checks = evaluateSemanticChecks({
    id: "debug-concurrency",
    caseId: "versioned-cache-invalidation"
  }, answer);
  assert.equal(checks.length, 3);
  assert.ok(checks.every((check) => check.passed), JSON.stringify(checks));

  let executions = 0;
  const report = await runBenchmark({
    models: ["candidate/one:free"],
    cases: [{
      id: "versioned-cache-invalidation",
      evaluatorId: "debug-concurrency",
      prompt: "Find and fix the cache invalidation race."
    }],
    apiKey: "test-secret",
    intervalMs: 0,
    executeGeneratedCodeImpl: async (caseId, source) => {
      executions += 1;
      assert.equal(caseId, "versioned-cache-invalidation");
      assert.equal(source, answer);
      return {
          status: "passed", exitCode: 0, stdout: "4 tests passed", stderr: "",
          hidden_tests: { status: "passed", exitCode: 0 },
          candidate_tests: { status: "passed", exitCode: 0 }
        };
    },
    fetchImpl: async () => new Response(JSON.stringify({
      choices: [{ message: { content: answer }, finish_reason: "stop" }]
    }), { status: 200 })
  });
  assert.equal(executions, 1);
  assert.equal(report.results[0].execution.status, "passed");
  assert.equal(report.results[0].checks.at(-2).name, "격리 환경 독립 실행 테스트");
  assert.equal(report.results[0].checks.at(-1).name, "생성 테스트 실행");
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
    fence,
    "Tests use node:test for boundary and invalid-configuration cases."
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
      return {
          status: "passed", exitCode: 0, stdout: "2 tests passed", stderr: "",
          hidden_tests: { status: "passed", exitCode: 0 },
          candidate_tests: { status: "passed", exitCode: 0 }
        };
    },
    fetchImpl: async () => new Response(JSON.stringify({
      choices: [{ message: { content: answer }, finish_reason: "stop" }]
    }), { status: 200 })
  });
  assert.equal(calls, 1);
  assert.equal(report.results[0].execution.status, "passed");
  assert.equal(report.results[0].checks.at(-2).name, "격리 환경 독립 실행 테스트");
  assert.equal(report.results[0].checks.at(-1).name, "생성 테스트 실행");
});

test("real Docker harness executes hidden and candidate-authored cache invalidation tests", async (t) => {
  const { spawnSync } = require("node:child_process");
  const probe = spawnSync("docker", ["version"], {
    encoding: "utf8",
    timeout: 5000,
    windowsHide: true
  });
  if (probe.error || probe.status !== 0) {
    t.skip("Docker daemon is not available in this environment.");
    return;
  }

  const pull = spawnSync("docker", ["pull", "node:22-alpine"], {
    encoding: "utf8",
    timeout: 120000,
    maxBuffer: 128000,
    windowsHide: true
  });
  assert.equal(pull.status, 0, String(pull.stderr || pull.stdout || "Docker image pull failed."));

  const source = [
    "```js",
    "function createInvalidatableCache(fetchValue) {",
    "  if (typeof fetchValue !== 'function') throw new TypeError('fetchValue must be a function');",
    "  const values = new Map();",
    "  const pending = new Map();",
    "  return {",
    "    get(key) {",
    "      if (values.has(key)) return Promise.resolve(values.get(key));",
    "      if (pending.has(key)) return pending.get(key);",
    "      const request = Promise.resolve().then(() => fetchValue(key)).then((value) => {",
    "        if (pending.get(key) === request) values.set(key, value);",
    "        return value;",
    "      }).finally(() => {",
    "        if (pending.get(key) === request) pending.delete(key);",
    "      });",
    "      pending.set(key, request);",
    "      return request;",
    "    },",
    "    invalidate(key) { values.delete(key); pending.delete(key); }",
    "  };",
    "}",
    "module.exports = createInvalidatableCache;",
    "```",
    "```js",
    "const test = require('node:test');",
    "const assert = require('node:assert/strict');",
    "const createInvalidatableCache = require('./implementation.js');",
    "test('returns and caches a resolved value', async () => {",
    "  let calls = 0;",
    "  const cache = createInvalidatableCache(async (key) => { calls += 1; return key; });",
    "  assert.equal(await cache.get('alpha'), 'alpha');",
    "  assert.equal(await cache.get('alpha'), 'alpha');",
    "  assert.equal(calls, 1);",
    "});",
    "function deferred() {",
    "  let resolve;",
    "  let reject;",
    "  const promise = new Promise((res, rej) => { resolve = res; reject = rej; });",
    "  return { promise, resolve, reject };",
    "}",
    "test('old rejection cannot clear a newer in-flight request', async () => {",
    "  const oldGate = deferred();",
    "  const newGate = deferred();",
    "  let calls = 0;",
    "  const cache = createInvalidatableCache(async () => { calls += 1; if (calls === 1) return oldGate.promise; return newGate.promise; });",
    "  const oldRequest = cache.get('key');",
    "  await Promise.resolve();",
    "  cache.invalidate('key');",
    "  const newRequest = cache.get('key');",
    "  await Promise.resolve();",
    "  oldGate.reject(new Error('old request failed'));",
    "  await assert.rejects(oldRequest, /old request failed/);",
    "  assert.equal(cache.get('key'), newRequest);",
    "  newGate.resolve('fresh');",
    "  assert.equal(await newRequest, 'fresh');",
    "  assert.equal(await cache.get('key'), 'fresh');",
    "  assert.equal(calls, 2);",
    "});",
    "```"
  ].join("\n");
  const result = await executeGeneratedCode("versioned-cache-invalidation", source);
  assert.equal(result.status, "passed", result.stderr || result.stdout);
  assert.equal(result.exitCode, 0);
  assert.equal(result.hidden_tests.status, "passed");
  assert.equal(result.candidate_tests.status, "passed");
  assert.equal(result.mutation_tests.status, "killed");
  assert.equal(result.mutation_tests.mutation, "stale-rejection-clears-newer-request");
  assert.match(result.stdout, /# pass 4/);
  assert.match(result.stdout, /# fail 0/);
});

test("mutation operators create regression variants for each coding task", () => {
  const cases = [
    { id: "group-by-stable", source: "groups.get(key).push(item);", expected: "groups.get(key).unshift(item);", name: "group-order-reversal" },
    { id: "async-single-flight", source: "if (pending.has(id)) return pending.get(id);", expected: "if (pending.has(id)) return fetchUser(id);", name: "in-flight-deduplication-bypass" },
    { id: "bounded-config-parser", source: "if (parsed > max) return fallback;", expected: "if (parsed >= max) return fallback;", name: "inclusive-upper-bound-regression" },
    { id: "versioned-cache-invalidation", source: "if (pending.get(key) === request) pending.delete(key);", expected: "pending.delete(key);", name: "stale-rejection-clears-newer-request" }
  ];
  for (const entry of cases) {
    const mutation = createMutationVariant(entry.id, entry.source);
    assert.equal(mutation.name, entry.name);
    assert.equal(mutation.source, entry.expected);
  }
  assert.equal(createMutationVariant("group-by-stable", "return items;"), null);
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
  assert.equal(request.body.max_tokens, 8192);
  assert.equal(result.content, "function answer() {}");
  assert.equal(result.finishReason, "stop");
  assert.equal(result.usage.total_tokens, 15);
});

test("requestCompletion classifies a response-body timeout separately from a read failure", async () => {
  await assert.rejects(
    requestCompletion({
      model: "candidate/model:free",
      prompt: "prompt",
      apiKey: "test-secret",
      timeoutMs: 10,
      fetchImpl: async (_url, options) => ({
        ok: true,
        status: 200,
        headers: { get: () => null },
        text: () => new Promise((_resolve, reject) => {
          options.signal.addEventListener("abort", () => reject(new Error("body aborted")), { once: true });
        })
      })
    }),
    (error) => {
      assert.equal(error.statusCode, 504);
      assert.equal(error.category, "provider_timeout");
      assert.equal(error.retryable, true);
      assert.match(error.message, /timed out/);
      assert.equal(error.cause.message, "body aborted");
      return true;
    }
  );

  await assert.rejects(
    requestCompletion({
      model: "candidate/model:free",
      prompt: "prompt",
      apiKey: "test-secret",
      timeoutMs: 1000,
      fetchImpl: async () => ({
        ok: true,
        status: 200,
        headers: { get: () => null },
        text: async () => { throw new Error("socket reset"); }
      })
    }),
    (error) => {
      assert.equal(error.statusCode, 502);
      assert.equal(error.category, "provider_response_read_error");
      assert.equal(error.retryable, true);
      assert.equal(error.cause.message, "socket reset");
      return true;
    }
  );
});

test("requestCompletion reports HTTP failures without exposing provider response bodies", async () => {
  await assert.rejects(
    requestCompletion({
      model: "candidate/model:free",
      prompt: "prompt",
      apiKey: "test-secret",
      timeoutMs: 1000,
      fetchImpl: async () => new Response(JSON.stringify({
        error: {
          code: 429,
          message: "private provider diagnostic",
          metadata: {
            provider_code: "upstream_capacity",
            limit_source: "provider",
            error_type: "rate_limit_exceeded"
          }
        }
      }), { status: 429, headers: {
        "retry-after": "2",
        "x-ratelimit-limit": "20",
        "x-ratelimit-remaining": "0",
        "x-ratelimit-reset": "1800000000000",
        "x-should-retry": "true"
      } })
    }),
    (error) => {
      assert.equal(error.statusCode, 429);
      assert.equal(error.category, "provider_rate_limited");
      assert.equal(error.retryable, false);
      assert.equal(error.retryAfterMs, 2000);
      assert.equal(error.providerErrorCode, "upstream_capacity");
      assert.equal(error.providerLimitSource, "provider");
      assert.equal(error.providerErrorType, "rate_limit_exceeded");
      assert.deepEqual(error.rateLimitHeaders, {
        limit: "20",
        remaining: "0",
        reset: "1800000000000",
        shouldRetry: "true"
      });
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
    executeGeneratedCodeImpl: async () => ({
      status: "passed", exitCode: 0, stdout: "4 tests passed", stderr: "",
      hidden_tests: { status: "passed", exitCode: 0 },
      candidate_tests: { status: "passed", exitCode: 0 }
    }),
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
  assert.equal(report.version, 6);
  assert.equal(report.quality_target.status, "aspirational_benchmark_target");
  assert.equal(report.results[0].execution.status, "passed");
  assert.equal(report.results[0].checks.at(-2).name, "격리 환경 독립 실행 테스트");
  assert.equal(report.results[0].checks.at(-1).name, "생성 테스트 실행");
});

test("partial candidate runs expose coverage but never claim a full score", async () => {
  const models = ["candidate/partial:free", "candidate/lower-coverage:free"];
  const cases = [
    { id: "case-one", evaluatorId: "unknown", checks: [["answer", /answer/]], prompt: "one" },
    { id: "case-two", evaluatorId: "unknown", checks: [["answer", /answer/]], prompt: "two" },
    { id: "case-three", evaluatorId: "unknown", checks: [["answer", /answer/]], prompt: "three" }
  ];
  const report = await runBenchmark({
    models,
    cases,
    apiKey: "test-secret",
    intervalMs: 0,
    maxAttempts: 1,
    wait: async () => {},
    executeGeneratedCodeImpl: async () => ({
      status: "passed", exitCode: 0, stdout: "", stderr: ""
    }),
    fetchImpl: async (_url, options) => {
      const body = JSON.parse(options.body);
      const prompt = body.messages[0].content;
      const shouldFail = body.model === models[0]
        ? prompt === "three"
        : prompt !== "one";
      if (shouldFail) return new Response("provider unavailable", { status: 503 });
      return new Response(JSON.stringify({
        choices: [{ message: { content: "answer", role: "assistant" }, finish_reason: "stop" }]
      }), { status: 200 });
    }
  });

  const partial = report.leaderboard.find((entry) => entry.model === models[0]);
  const lowerCoverage = report.leaderboard.find((entry) => entry.model === models[1]);
  assert.equal(partial.score_percent, null);
  assert.equal(partial.partial_score_percent, 100);
  assert.equal(partial.coverage_percent, 66.7);
  assert.equal(lowerCoverage.score_percent, null);
  assert.equal(lowerCoverage.partial_score_percent, 100);
  assert.equal(lowerCoverage.coverage_percent, 33.3);
});

test("runBenchmark retries transient provider failures with a bounded backoff", async () => {
  let calls = 0;
  const waits = [];
  const report = await runBenchmark({
    models: ["candidate/one:free"],
    cases: [{
      id: "case-one",
      evaluatorId: "coding-implementation",
      prompt: "one"
    }],
    apiKey: "test-secret",
    intervalMs: 0,
    retryDelayMs: 25,
    wait: async (milliseconds) => waits.push(milliseconds),
    fetchImpl: async () => {
      calls += 1;
      if (calls === 1) return new Response("temporary outage", { status: 503 });
      return new Response(JSON.stringify({
        choices: [{ message: { content: "The implementation never mutates the input array.\nHere is the implementation:\nfunction groupByStable(items, keySelector) {\n  if (!Array.isArray(items) || typeof keySelector !== 'function') throw new TypeError('invalid');\n  const groups = new Map();\n  const prototypeLikeKey = '__proto__';\n  return groups;\n}\nTests use node:test." }, finish_reason: "stop" }]
      }), { status: 200 });
    }
  });

  assert.equal(calls, 2);
  assert.deepEqual(waits, [25]);
  assert.equal(report.status, "completed");
  assert.equal(report.results[0].request_attempts, 2);
  assert.equal(report.leaderboard[0].availability_status, "available");
});

test("runBenchmark skips an unavailable model and continues with the next candidate", async () => {
  const calls = [];
  const waits = [];
  const models = ["candidate/unavailable:free", "candidate/fallback:free"];
  const cases = [
    { id: "case-one", evaluatorId: "coding-implementation", prompt: "one" },
    { id: "case-two", evaluatorId: "coding-implementation", prompt: "two" }
  ];
  const answer = [
    "The implementation never mutates the input array.",
    "```js",
    "function groupByStable(items, keySelector) {",
    "  if (!Array.isArray(items) || typeof keySelector !== 'function') throw new TypeError('invalid');",
    "  const groups = new Map();",
    "  const prototypeLikeKey = '__proto__';",
    "  return groups;",
    "}",
    "```",
    "Tests use node:test."
  ].join("\n");

  const report = await runBenchmark({
    models,
    cases,
    apiKey: "test-secret",
    intervalMs: 0,
    retryDelayMs: 5,
    wait: async (milliseconds) => waits.push(milliseconds),
    fetchImpl: async (_url, options) => {
      const body = JSON.parse(options.body);
      calls.push({ model: body.model, prompt: body.messages[0].content });
      if (body.model === models[0]) {
        return new Response("temporary provider outage", { status: 503 });
      }
      return new Response(JSON.stringify({
        choices: [{ message: { content: answer }, finish_reason: "stop" }]
      }), { status: 200 });
    }
  });

  assert.deepEqual(calls, [
    { model: models[0], prompt: "one" },
    { model: models[0], prompt: "one" },
    { model: models[1], prompt: "one" },
    { model: models[1], prompt: "two" }
  ]);
  assert.deepEqual(waits, [5]);
  assert.equal(report.status, "partial");
  assert.equal(report.results.length, 3);
  assert.equal(report.results[0].request_attempts, 2);
  assert.equal(report.results[0].error.status_code, 503);
  assert.equal(report.results[0].error.retryable, true);

  const unavailable = report.leaderboard.find((entry) => entry.model === models[0]);
  const fallback = report.leaderboard.find((entry) => entry.model === models[1]);
  assert.equal(unavailable.availability_status, "unavailable");
  assert.equal(unavailable.availability_failures, 1);
  assert.equal(unavailable.skipped_cases, 1);
  assert.equal(unavailable.score_percent, null);
  assert.equal(fallback.availability_status, "available");
  assert.equal(fallback.completed_cases, 2);
  assert.equal(fallback.skipped_cases, 0);
  assert.equal(fallback.score_percent, 100);
});

test("runBenchmark retries a short HTTP 429 only after the provider Retry-After window", async () => {
  const calls = [];
  const waits = [];
  const models = ["candidate/one:free", "candidate/two:free"];
  const answer = [
    "The implementation never mutates the input array.",
    "```js",
    "function groupByStable(items, keySelector) {",
    "  if (!Array.isArray(items) || typeof keySelector !== 'function') throw new TypeError('invalid');",
    "  const groups = new Map();",
    "  for (const item of items) { const key = String(keySelector(item)); if (!groups.has(key)) groups.set(key, []); groups.get(key).push(item); }",
    "  return groups;",
    "}",
    "```",
    "Tests cover stable order and prototype-like keys."
  ].join("\n");
  const report = await runBenchmark({
    models,
    cases: [{ id: "case-one", evaluatorId: "coding-implementation", prompt: "one" }],
    apiKey: "test-secret",
    intervalMs: 0,
    retryDelayMs: 100,
    wait: async (milliseconds) => waits.push(milliseconds),
    fetchImpl: async (_url, options) => {
      const model = JSON.parse(options.body).model;
      calls.push(model);
      if (model === models[0] && calls.filter((value) => value === models[0]).length === 1) {
        return new Response(JSON.stringify({ error: { code: "rate_limit_exceeded", message: "private provider diagnostic" } }), {
          status: 429, headers: { "retry-after": "2" }
        });
      }
      return new Response(JSON.stringify({ choices: [{ message: { content: answer }, finish_reason: "stop" }] }), { status: 200 });
    }
  });

  assert.deepEqual(calls, [models[0], models[0], models[1]]);
  assert.deepEqual(waits, [2000]);
  assert.equal(report.version, 6);
  assert.equal(report.status, "completed");
  assert.equal(report.rate_limited, false);
  assert.equal(report.results.length, 2);
  assert.equal(report.results[0].request_attempts, 2);
  assert.equal(report.results[0].execution, null);
  assert.equal(report.leaderboard.find((entry) => entry.model === models[0]).availability_status, "available");
  assert.equal(report.leaderboard.find((entry) => entry.model === models[1]).availability_status, "available");
});

test("runBenchmark does not retry HTTP 429 when Retry-After exceeds the bounded window", async () => {
  const calls = [];
  const waits = [];
  const models = ["candidate/limited:free", "candidate/fallback:free"];
  const answer = [
    "The implementation never mutates the input array.",
    "```js",
    "function groupByStable(items, keySelector) {",
    "  if (!Array.isArray(items) || typeof keySelector !== 'function') throw new TypeError('invalid');",
    "  const groups = new Map();",
    "  return groups;",
    "}",
    "```",
    "Tests use node:test."
  ].join("\n");
  const report = await runBenchmark({
    models,
    cases: [{ id: "case-one", evaluatorId: "coding-implementation", prompt: "one" }],
    apiKey: "test-secret",
    intervalMs: 0,
    wait: async (milliseconds) => waits.push(milliseconds),
    fetchImpl: async (_url, options) => {
      const model = JSON.parse(options.body).model;
      calls.push(model);
      if (model === models[0]) {
        return new Response(JSON.stringify({ error: { code: "rate_limit_exceeded" } }), {
          status: 429, headers: { "retry-after": "120" }
        });
      }
      return new Response(JSON.stringify({ choices: [{ message: { content: answer }, finish_reason: "stop" }] }), { status: 200 });
    }
  });

  assert.deepEqual(calls, models);
  assert.deepEqual(waits, []);
  assert.equal(report.status, "partial_provider_rate_limited");
  assert.equal(report.results[0].request_attempts, 1);
  assert.equal(report.results[0].error.category, "provider_rate_limited");
  assert.equal(report.results[0].error.retry_after_ms, 120000);
  assert.equal(report.leaderboard.find((entry) => entry.model === models[0]).score_percent, null);
  assert.equal(report.leaderboard.find((entry) => entry.model === models[1]).score_percent, 100);
});

test("Spartan scoring rewards verified execution and strictly penalizes critical failures", () => {
  const passed = assessSpartanCase([
    { name: "semantic", passed: true },
    { name: "응답 잘림 없음", passed: true },
    { name: "격리 환경 독립 실행 테스트", passed: true },
    { name: "생성 테스트 실행", passed: true },
    { name: "변이 테스트로 후보 테스트 민감도 검증", passed: true }
  ], {
    hidden_tests: { status: "passed", exitCode: 0 },
    candidate_tests: { status: "passed", exitCode: 0 },
    mutation_tests: { status: "killed" }
  });
  assert.equal(passed.score, 100);
  assert.equal(passed.grade, "S");
  assert.deepEqual(passed.rewards, [
    "hidden_tests_passed", "candidate_tests_passed", "mutation_killed", "perfect_case"
  ]);

  const failed = assessSpartanCase([
    { name: "semantic", passed: true },
    { name: "격리 환경 독립 실행 테스트", passed: false },
    { name: "생성 테스트 실행", passed: true }
  ], {
    hidden_tests: { status: "failed", exitCode: 1 },
    candidate_tests: { status: "passed", exitCode: 0 },
    mutation_tests: { status: "not_run" }
  });
  assert.equal(failed.raw_score, 66.7);
  assert.equal(failed.score, 59);
  assert.equal(failed.grade, "F");
  assert.equal(failed.critical_gate, "failed");
  assert.ok(failed.penalties.includes("critical_gate_failed"));
});

test("Spartan scoring does not punish provider or test-infrastructure outages", () => {
  const unavailable = assessSpartanCase([
    { name: "semantic", passed: true },
    { name: "격리 환경 독립 실행 테스트", passed: false }
  ], {
    hidden_tests: { status: "unavailable", exitCode: null },
    candidate_tests: { status: "passed", exitCode: 0 }
  });
  assert.equal(unavailable.status, "unscored");
  assert.equal(unavailable.score, null);
  assert.equal(unavailable.grade, "UNRANKED");
  assert.equal(unavailable.reason, "test_infrastructure_unavailable");

  assert.deepEqual(summarizeSpartanAssessments([unavailable], 1), {
    status: "unscored",
    score_percent: null,
    grade: "UNRANKED",
    scored_cases: 0,
    expected_cases: 1
  });
});

test("Spartan scoring does not penalize mutation-test infrastructure outages", () => {
  const unavailable = assessSpartanCase([
    { name: "semantic", passed: true },
    { name: "격리 환경 독립 실행 테스트", passed: true },
    { name: "생성 테스트 실행", passed: true },
    { name: "변이 테스트로 후보 테스트 민감도 검증", passed: false }
  ], {
    status: "unavailable",
    hidden_tests: { status: "passed", exitCode: 0 },
    candidate_tests: { status: "passed", exitCode: 0 },
    mutation_tests: { status: "unavailable", exitCode: null }
  });
  assert.equal(unavailable.status, "unscored");
  assert.equal(unavailable.score, null);
  assert.equal(unavailable.grade, "UNRANKED");
  assert.equal(unavailable.reason, "test_infrastructure_unavailable");
});

test("Spartan aggregate score stays unranked until every expected case is scored", () => {
  const one = assessSpartanCase([{ name: "semantic", passed: true }]);
  const two = assessSpartanCase([{ name: "semantic", passed: false }]);
  const partial = summarizeSpartanAssessments([one], 2);
  assert.equal(partial.status, "partial");
  assert.equal(partial.score_percent, null);
  assert.equal(partial.grade, "UNRANKED");

  const complete = summarizeSpartanAssessments([one, two], 2);
  assert.equal(complete.status, "scored");
  assert.equal(complete.score_percent, 50);
  assert.equal(complete.grade, "F");
});
