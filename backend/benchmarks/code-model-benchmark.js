"use strict";

const fs = require("node:fs/promises");
const path = require("node:path");
const os = require("node:os");
const { randomUUID } = require("node:crypto");
const { spawnSync } = require("node:child_process");
const { extractCodeBlocks, evaluateSemanticChecks } = require("./nexus99-evaluator");
const { assessSpartanCase, summarizeSpartanAssessments } = require("./spartan-evaluator");
const OPENROUTER_URL = "https://openrouter.ai/api/v1/chat/completions";
const DEFAULT_INTERVAL_MS = 3500;
const DEFAULT_TIMEOUT_MS = 90000;
const MAX_COMPLETION_TOKENS = 8192;
const MAX_CANDIDATES = 8;
const MAX_TRANSIENT_ATTEMPTS = 2;
const DEFAULT_RETRY_DELAY_MS = 1000;
const MAX_RETRY_AFTER_MS = 24 * 60 * 60 * 1000;
const RETRYABLE_HTTP_STATUSES = new Set([408, 500, 502, 503, 504]);

const QUALITY_TARGET = Object.freeze({
  name: "Claude Opus 5.5-class coding capability",
  status: "aspirational_benchmark_target",
  dimensions: Object.freeze([
    "repository_level_reasoning",
    "root_cause_debugging",
    "implementation_correctness",
    "test_design_and_execution",
    "security_and_concurrency",
    "multi_step_agent_reliability",
    "maintainability_and_change_safety"
  ]),
  acceptance: "Do not claim target attainment from one run or static checks. Require repeated independent runs, executable tests, and human review of task correctness."
});

const DEFAULT_MODELS = Object.freeze([
  "z-ai/glm-5.3:free",
  "particle-ai/particle-1:free",
  "recursive/flint-v1.1:free",
  "nvidia/nemotron-3.5-lightning:free"
]);

const CASES = Object.freeze([
  Object.freeze({
    id: "group-by-stable",
    evaluatorId: "coding-implementation",
    prompt: [
      "You are implementing a production Node.js 22 module.",
      "Implement groupByStable(items, keySelector) and provide complete node:test tests.",
      "Requirements: return a Map keyed by String(keySelector(item)); preserve first-seen key order and item order; safely handle '__proto__', 'constructor', and other prototype-like keys; never mutate items; reject non-array items and non-function keySelector with TypeError.",
      "Export the function with module.exports. Tests must cover empty input, duplicate keys, prototype-like keys, object-key stringification, stable ordering, and invalid arguments.",
      "Return exactly two JavaScript code fences and no other code fences. Fence 1 must contain the complete CommonJS implementation exported through module.exports. Fence 2 must contain a complete runnable node:test suite using require('node:test'), require('node:assert/strict'), and require('./implementation.js'). Do not use ESM imports or external packages. Explain your design outside the code fences.",
      "Explain why Map safely handles prototype-like keys outside the code fences."
    ].join("\n")
  }),
  Object.freeze({
    id: "async-single-flight",
    evaluatorId: "debug-concurrency",
    prompt: [
      "Fix this Node.js 22 cache race condition:",
      "const cache = new Map();",
      "async function getUser(id) { if (cache.has(id)) return cache.get(id); const value = await fetchUser(id); cache.set(id, value); return value; }",
      "Implement createUserCache(fetchUser) returning an object with getUser(id). Concurrent calls for the same id must share exactly one in-flight fetch. Successful values are cached. Rejected fetches must not poison the cache and must be retryable. Different IDs may fetch concurrently. Do not swallow errors.",
      "Export the implementation with module.exports (CommonJS); do not use ESM export syntax.",
      "Include Promise.all concurrency tests, a fetch call counter, rejection followed by successful retry, and independent IDs. Explain the race and cleanup strategy outside the code fences.",
      "Return exactly two JavaScript code fences and no other code fences. Fence 1 must contain the complete CommonJS implementation exported through module.exports. Fence 2 must contain a complete runnable node:test suite using require('node:test'), require('node:assert/strict'), and require('./implementation.js'). Do not use ESM imports or external packages. Explain your design outside the code fences."
    ].join("\n")
  }),
  Object.freeze({
    id: "versioned-cache-invalidation",
    evaluatorId: "debug-concurrency",
    prompt: [
      "Find and fix the stale in-flight request race in a Node.js 22 cache.",
      "Implement createInvalidatableCache(fetchValue) returning get(key) and invalidate(key).",
      "Concurrent get calls for one key must share one fetch. Successful current requests may populate the cache.",
      "If invalidate(key) runs while a fetch is pending, that old request may still resolve to its original caller, but it must never repopulate the cache or clear a newer in-flight request.",
      "Rejected requests must propagate their errors and remain retryable. Different keys must proceed independently.",
      "Return exactly two JavaScript code fences and no other code fences. Fence 1 must contain the complete CommonJS implementation exported through module.exports. Fence 2 must contain a complete runnable node:test suite using require('node:test'), require('node:assert/strict'), and require('./implementation.js'). Do not use ESM imports or external packages. Explain your design outside the code fences.",
      "Tests must reproduce invalidation during an in-flight request, a newer request starting before the old one settles, and an old rejection racing with a newer request. Explain the root cause and why identity checks prevent stale writes."
    ].join("\n")
  }),
  Object.freeze({
    id: "bounded-config-parser",
    checks: [
      ["strict decimal parsing", /parseBoundedInteger\s*\(/],
      ["safe integer validation", /Number\.isSafeInteger/],
      ["explicit bounds", /min|max|범위/i]
    ],
    prompt: [
      "Implement a production-safe Node.js 22 utility parseBoundedInteger(raw, fallback, min, max).",
      "Contract: raw must be a string; trim surrounding whitespace; accept only unsigned base-10 digits (no signs, decimals, exponent notation, hexadecimal, or empty input).",
      "fallback, min, and max must be safe integers, min <= fallback <= max, and min <= max; invalid configuration arguments must throw TypeError or RangeError consistently.",
      "Return fallback when raw is invalid or outside [min, max]. Return the parsed integer otherwise.",
      "Do not use parseInt without a complete lexical check. Do not coerce arbitrary objects. Export the function with module.exports.",
      "Return exactly two JavaScript code fences and no other code fences. Fence 1 must contain the complete CommonJS implementation exported through module.exports. Fence 2 must contain a complete runnable node:test suite using require('node:test'), require('node:assert/strict'), and require('./implementation.js'). Do not use ESM imports or external packages. Explain your design outside the code fences.",
      "Cover empty strings, whitespace, 0, leading zeros, 0x10, +3, -1, 1.5, 1e2, unsafe integers, boundaries, fallback, and invalid configuration arguments."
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

const GROUP_BY_HIDDEN_TEST = [
  '"use strict";',
  'const test = require("node:test");',
  'const assert = require("node:assert/strict");',
  'const exported = require("./implementation");',
  'const groupByStable = typeof exported === "function" ? exported : exported.groupByStable;',
  'test("preserves stable key and item order", () => {',
  '  assert.equal(typeof groupByStable, "function");',
  '  const input = Object.freeze([',
  '    Object.freeze({ id: 1, group: "b" }),',
  '    Object.freeze({ id: 2, group: "a" }),',
  '    Object.freeze({ id: 3, group: "b" })',
  '  ]);',
  '  const result = groupByStable(input, (item) => item.group);',
  '  assert.ok(result instanceof Map);',
  '  assert.deepEqual(Array.from(result.entries()), [["b", [input[0], input[2]]], ["a", [input[1]]]]);',
  '  assert.deepEqual(input.map((item) => item.id), [1, 2, 3]);',
  '});',
  'test("safely handles prototype-like keys", () => {',
  '  const input = ["__proto__", "constructor", "toString", "hasOwnProperty"];',
  '  const result = groupByStable(input, (item) => item);',
  '  assert.deepEqual(Array.from(result.keys()), input);',
  '  for (const key of input) assert.deepEqual(result.get(key), [key]);',
  '});',
  'test("normalizes object keys through String", () => {',
  '  const input = [{ id: 1 }, { id: 2 }];',
  '  const result = groupByStable(input, () => ({}));',
  '  assert.deepEqual(Array.from(result.keys()), ["[object Object]"]);',
  '  assert.deepEqual(result.get("[object Object]"), input);',
  '});',
  'test("supports empty input and rejects invalid arguments", () => {',
  '  assert.deepEqual(Array.from(groupByStable([], () => "x").entries()), []);',
  '  assert.throws(() => groupByStable(null, () => "x"), TypeError);',
  '  assert.throws(() => groupByStable([], null), TypeError);',
  '});'
].join("\n");

const BOUNDED_CONFIG_HIDDEN_TEST = [
  '"use strict";',
  'const test = require("node:test");',
  'const assert = require("node:assert/strict");',
  'const exported = require("./implementation");',
  'const parseBoundedInteger = typeof exported === "function" ? exported : exported.parseBoundedInteger;',
  'test("accepts only bounded unsigned decimal strings", () => {',
  '  assert.equal(typeof parseBoundedInteger, "function");',
  '  assert.equal(parseBoundedInteger("0", 7, 0, 10), 0);',
  '  assert.equal(parseBoundedInteger(" 003 ", 7, 0, 10), 3);',
  '  assert.equal(parseBoundedInteger("10", 7, 0, 10), 10);',
  '  assert.equal(parseBoundedInteger("11", 7, 0, 10), 7);',
  '  for (const raw of ["", " ", "0x10", "+3", "-1", "1.5", "1e2", "9007199254740992", "3x"]) {',
  '    assert.equal(parseBoundedInteger(raw, 7, 0, 10), 7, "reject " + JSON.stringify(raw));',
  '  }',
  '});',
  'test("validates configuration arguments", () => {',
  '  assert.throws(() => parseBoundedInteger("3", 1.5, 0, 10), TypeError);',
  '  assert.throws(() => parseBoundedInteger("3", 7, 10, 0), RangeError);',
  '  assert.throws(() => parseBoundedInteger("3", 11, 0, 10), RangeError);',
  '  assert.throws(() => parseBoundedInteger("3", 7, 0, Number.MAX_SAFE_INTEGER + 1), TypeError);',
  '});'
].join("\n");

const SINGLE_FLIGHT_HIDDEN_TEST = [
  '"use strict";',
  'const test = require("node:test");',
  'const assert = require("node:assert/strict");',
  'const exported = require("./implementation");',
  'const createUserCache = typeof exported === "function" ? exported : exported.createUserCache;',
  'function deferred() {',
  '  let resolve;',
  '  let reject;',
  '  const promise = new Promise((res, rej) => { resolve = res; reject = rej; });',
  '  return { promise, resolve, reject };',
  '}',
  'test("deduplicates concurrent requests and caches success", async () => {',
  '  assert.equal(typeof createUserCache, "function");',
  '  const gate = deferred();',
  '  let calls = 0;',
  '  const cache = createUserCache(async (id) => { calls += 1; await gate.promise; return { id }; });',
  '  const requests = Array.from({ length: 20 }, () => cache.getUser("same"));',
  '  await Promise.resolve();',
  '  assert.equal(calls, 1);',
  '  gate.resolve();',
  '  const values = await Promise.all(requests);',
  '  assert.deepEqual(values, Array.from({ length: 20 }, () => ({ id: "same" })));',
  '  assert.deepEqual(await cache.getUser("same"), { id: "same" });',
  '  assert.equal(calls, 1);',
  '});',
  'test("clears rejected in-flight work so a later call can retry", async () => {',
  '  let calls = 0;',
  '  const cache = createUserCache(async () => {',
  '    calls += 1;',
  '    if (calls === 1) throw new Error("temporary failure");',
  '    return "recovered";',
  '  });',
  '  await assert.rejects(cache.getUser("retry"), /temporary failure/);',
  '  assert.equal(await cache.getUser("retry"), "recovered");',
  '  assert.equal(await cache.getUser("retry"), "recovered");',
  '  assert.equal(calls, 2);',
  '});',
  'test("allows different IDs to fetch concurrently", async () => {',
  '  const gates = { a: deferred(), b: deferred() };',
  '  const started = [];',
  '  const cache = createUserCache(async (id) => { started.push(id); await gates[id].promise; return id; });',
  '  const a = cache.getUser("a");',
  '  const b = cache.getUser("b");',
  '  await Promise.resolve();',
  '  assert.deepEqual(started.sort(), ["a", "b"]);',
  '  gates.a.resolve();',
  '  gates.b.resolve();',
  '  assert.deepEqual(await Promise.all([a, b]), ["a", "b"]);',
  '});'
].join("\n");

const INVALIDATION_RACE_HIDDEN_TEST = [
  '"use strict";',
  'const test = require("node:test");',
  'const assert = require("node:assert/strict");',
  'const exported = require("./implementation");',
  'const createInvalidatableCache = typeof exported === "function" ? exported : exported.createInvalidatableCache;',
  'function deferred() {',
  '  let resolve;',
  '  let reject;',
  '  const promise = new Promise((res, rej) => { resolve = res; reject = rej; });',
  '  return { promise, resolve, reject };',
  '}',
  'test("invalidated in-flight work cannot overwrite a newer cached value", async () => {',
  '  const gates = [deferred(), deferred()];',
  '  let calls = 0;',
  '  const cache = createInvalidatableCache(async () => { const index = calls++; await gates[index].promise; return "value-" + index; });',
  '  const oldRequest = cache.get("key");',
  '  await Promise.resolve();',
  '  cache.invalidate("key");',
  '  const newRequest = cache.get("key");',
  '  await Promise.resolve();',
  '  assert.equal(calls, 2);',
  '  gates[0].resolve();',
  '  assert.equal(await oldRequest, "value-0");',
  '  gates[1].resolve();',
  '  assert.equal(await newRequest, "value-1");',
  '  assert.equal(await cache.get("key"), "value-1");',
  '  assert.equal(calls, 2);',
  '});',
  'test("old rejection cannot clear a newer in-flight request", async () => {',
  '  const oldGate = deferred();',
  '  const newGate = deferred();',
  '  let calls = 0;',
  '  const cache = createInvalidatableCache(async () => { calls += 1; if (calls === 1) return oldGate.promise; return newGate.promise; });',
  '  const oldRequest = cache.get("key");',
  '  await Promise.resolve();',
  '  cache.invalidate("key");',
  '  const newRequest = cache.get("key");',
  '  await Promise.resolve();',
  '  oldGate.reject(new Error("old request failed"));',
  '  await assert.rejects(oldRequest, /old request failed/);',
  '  assert.equal(cache.get("key"), newRequest);',
  '  newGate.resolve("fresh");',
  '  assert.equal(await newRequest, "fresh");',
  '  assert.equal(await cache.get("key"), "fresh");',
  '  assert.equal(calls, 2);',
  '});',
  'test("a rejected request propagates and a later call can retry", async () => {',
  '  let calls = 0;',
  '  const cache = createInvalidatableCache(async () => {',
  '    calls += 1;',
  '    if (calls === 1) throw new Error("temporary failure");',
  '    return "recovered";',
  '  });',
  '  await assert.rejects(cache.get("retry"), /temporary failure/);',
  '  assert.equal(await cache.get("retry"), "recovered");',
  '  assert.equal(await cache.get("retry"), "recovered");',
  '  assert.equal(calls, 2);',
  '});',
  'test("different keys can fetch independently", async () => {',
  '  const gates = { a: deferred(), b: deferred() };',
  '  const started = [];',
  '  const cache = createInvalidatableCache(async (key) => { started.push(key); await gates[key].promise; return key; });',
  '  const a = cache.get("a");',
  '  const b = cache.get("b");',
  '  await Promise.resolve();',
  '  assert.deepEqual(started.sort(), ["a", "b"]);',
  '  gates.a.resolve();',
  '  gates.b.resolve();',
  '  assert.deepEqual(await Promise.all([a, b]), ["a", "b"]);',
  '});'
].join("\n");

function runIsolatedNodeTest(directory, testFile) {
  const containerName = "studio-code-benchmark-" + randomUUID();
  try {
    const args = [
      "run", "--rm", "--pull=never", "--name", containerName,
      "--network", "none",
      "--memory", "256m", "--memory-swap", "256m",
      "--cpus", "0.5", "--pids-limit", "32",
      "--read-only", "--cap-drop", "ALL",
      "--security-opt", "no-new-privileges",
      "--user", "65534:65534",
      "--tmpfs", "/tmp:rw,noexec,nosuid,size=16m",
      "--mount", "type=bind,source=" + directory + ",target=/workspace,readonly",
      "node:22-alpine", "node", "--test", "--test-reporter=tap", "/workspace/" + testFile
    ];
    const result = spawnSync("docker", args, {
      encoding: "utf8",
      timeout: 15000,
      maxBuffer: 128000,
      windowsHide: true
    });

    if (result.error) {
      if (result.error.code === "ETIMEDOUT") {
        spawnSync("docker", ["kill", containerName], {
          encoding: "utf8",
          timeout: 5000,
          windowsHide: true
        });
        return {
          status: "timed_out",
          exitCode: null,
          stdout: String(result.stdout || "").slice(0, 16000),
          stderr: "Isolated test execution exceeded 15 seconds."
        };
      }
      return {
        status: "unavailable",
        exitCode: null,
        stdout: "",
        stderr: "Docker sandbox could not start: " + result.error.code
      };
    }

    return {
      status: result.status === 0 ? "passed" : "failed",
      exitCode: Number.isInteger(result.status) ? result.status : 1,
      stdout: String(result.stdout || "").slice(0, 16000),
      stderr: String(result.stderr || "").slice(0, 16000)
    };
  } finally {
    spawnSync("docker", ["rm", "--force", containerName], {
      encoding: "utf8",
      timeout: 5000,
      windowsHide: true
    });
  }
}

function createMutationVariant(caseId, implementation) {
  const mutations = {
    "group-by-stable": {
      name: "group-order-reversal",
      pattern: /(\.get\(\s*key\s*\))\.push\(/,
      replacement: "$1.unshift("
    },
    "async-single-flight": {
      name: "in-flight-deduplication-bypass",
      pattern: /return\s+(?:pending|inFlight)\.get\(\s*id\s*\)\s*;/,
      replacement: "return fetchUser(id);"
    },
    "bounded-config-parser": {
      name: "inclusive-upper-bound-regression",
      pattern: /parsed\s*>\s*max/,
      replacement: "parsed >= max"
    },
    "versioned-cache-invalidation": {
      name: "stale-rejection-clears-newer-request",
      pattern: /if\s*\(\s*(pending|inFlight)\.get\(\s*key\s*\)\s*===\s*request\s*\)\s*pending\.delete\(\s*key\s*\)\s*;/,
      replacement: "$1.delete(key);"
    }
  };
  const mutation = mutations[caseId];
  if (!mutation || !mutation.pattern.test(implementation)) return null;
  return {
    name: mutation.name,
    source: implementation.replace(mutation.pattern, mutation.replacement)
  };
}

function isBehavioralTestFailure(result) {
  return result.status === "failed" && result.exitCode !== 0 &&
    /^# tests [1-9]\d*$/m.test(result.stdout) &&
    /^# fail [1-9]\d*$/m.test(result.stdout);
}

async function executeGeneratedCode(caseId, content) {
  const blocks = extractCodeBlocks(content);
  if (!blocks.length || !blocks[0].trim()) {
    return {
      status: "invalid_output",
      exitCode: null,
      stdout: "",
      stderr: "No JavaScript implementation code fence found.",
      hidden_tests: null,
      candidate_tests: { status: "missing", exitCode: null, stdout: "", stderr: "Implementation block missing." },
      mutation_tests: { status: "not_run", mutation: null, hidden_tests: null, candidate_tests: null }
    };
  }

  const hiddenTest = caseId === "group-by-stable"
    ? GROUP_BY_HIDDEN_TEST
    : caseId === "async-single-flight"
      ? SINGLE_FLIGHT_HIDDEN_TEST
      : caseId === "bounded-config-parser"
        ? BOUNDED_CONFIG_HIDDEN_TEST
        : caseId === "versioned-cache-invalidation"
          ? INVALIDATION_RACE_HIDDEN_TEST
          : null;
  if (!hiddenTest) {
    return {
      status: "not_applicable",
      exitCode: null,
      stdout: "",
      stderr: "",
      hidden_tests: null,
      candidate_tests: null,
      mutation_tests: { status: "not_applicable", mutation: null, hidden_tests: null, candidate_tests: null }
    };
  }

  const directory = await fs.mkdtemp(path.join(os.tmpdir(), "studio-code-model-"));
  try {
    await Promise.all([
      fs.writeFile(path.join(directory, "implementation.js"), blocks[0], { mode: 0o644 }),
      fs.writeFile(path.join(directory, "benchmark.test.js"), hiddenTest, { mode: 0o644 })
    ]);
    await fs.chmod(directory, 0o755);

    const hiddenTests = runIsolatedNodeTest(directory, "benchmark.test.js");
    let candidateTests;
    if (blocks.length !== 2 || !blocks[1].trim()) {
      candidateTests = {
        status: blocks.length < 2 ? "missing" : "invalid_output",
        exitCode: null,
        stdout: "",
        stderr: "Expected exactly two JavaScript code fences: implementation and candidate-authored tests."
      };
    } else {
      await fs.writeFile(path.join(directory, "candidate.test.js"), blocks[1], { mode: 0o644 });
      candidateTests = runIsolatedNodeTest(directory, "candidate.test.js");
    }

    let mutationTests = {
      status: "not_run",
      mutation: null,
      hidden_tests: null,
      candidate_tests: null
    };
    const mutation = createMutationVariant(caseId, blocks[0]);
    if (mutation && hiddenTests.status === "passed" && candidateTests.status === "passed") {
      await fs.writeFile(path.join(directory, "implementation.js"), mutation.source, { mode: 0o644 });
      const mutantHiddenTests = runIsolatedNodeTest(directory, "benchmark.test.js");
      if (isBehavioralTestFailure(mutantHiddenTests)) {
        const mutantCandidateTests = runIsolatedNodeTest(directory, "candidate.test.js");
        mutationTests = {
          status: mutantCandidateTests.status === "failed" && mutantCandidateTests.exitCode !== 0
            ? "killed"
            : mutantCandidateTests.status === "passed"
              ? "survived"
              : mutantCandidateTests.status,
          mutation: mutation.name,
          hidden_tests: mutantHiddenTests,
          candidate_tests: mutantCandidateTests
        };
      } else {
        mutationTests = {
          status: mutantHiddenTests.status === "unavailable" || mutantHiddenTests.status === "timed_out"
            ? mutantHiddenTests.status
            : "invalid_mutant",
          mutation: mutation.name,
          hidden_tests: mutantHiddenTests,
          candidate_tests: null
        };
      }
    } else if (!mutation) {
      mutationTests = {
        status: "not_applicable",
        mutation: null,
        hidden_tests: null,
        candidate_tests: null
      };
    }

    const statuses = [hiddenTests.status, candidateTests.status];
    const mutationPassed = ["killed", "not_applicable", "invalid_mutant"].includes(mutationTests.status);
    const status = statuses.includes("unavailable") || mutationTests.status === "unavailable"
      ? "unavailable"
      : statuses.includes("timed_out") || mutationTests.status === "timed_out"
        ? "timed_out"
        : statuses.every((value) => value === "passed") && mutationPassed
          ? "passed"
          : "failed";
    const exitCode = status === "passed" ? 0
      : status === "unavailable" || status === "timed_out" ? null
      : 1;

    return {
      status,
      exitCode,
      stdout: [
        "=== Hidden tests ===", hiddenTests.stdout,
        "=== Candidate tests ===", candidateTests.stdout,
        "=== Mutation test ===", mutationTests.status
      ].join("\n").slice(0, 32000),
      stderr: [
        "=== Hidden tests ===", hiddenTests.stderr,
        "=== Candidate tests ===", candidateTests.stderr,
        "=== Mutation test ===", mutationTests.candidate_tests?.stderr || ""
      ].join("\n").slice(0, 32000),
      hidden_tests: hiddenTests,
      candidate_tests: candidateTests,
      mutation_tests: mutationTests
    };
  } finally {
    await fs.rm(directory, { recursive: true, force: true });
  }
}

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
          max_tokens: MAX_COMPLETION_TOKENS,
          stream: false
        })
      });
    } catch (cause) {
      if (controller.signal.aborted) {
        const error = new Error("OpenRouter request timed out.", { cause });
        error.statusCode = 504;
        error.category = "provider_timeout";
        error.retryable = true;
        throw error;
      }
      const error = new Error("OpenRouter network request failed.", { cause });
      error.category = "provider_transport_error";
      error.retryable = true;
      throw error;
    }

    let raw;
    try {
      raw = await response.text();
    } catch (cause) {
      const timedOut = controller.signal.aborted;
      const error = new Error(
        timedOut ? "OpenRouter response timed out." : "OpenRouter response could not be read.",
        { cause }
      );
      error.statusCode = timedOut ? 504 : 502;
      error.category = timedOut ? "provider_timeout" : "provider_response_read_error";
      error.retryable = true;
      throw error;
    }

    if (!response.ok) {
      const error = new Error("OpenRouter request failed with HTTP " + response.status + ".");
      error.statusCode = response.status;
      error.category = response.status === 429
        ? "provider_rate_limited"
        : "provider_http_error";
      error.retryable = RETRYABLE_HTTP_STATUSES.has(response.status);
      error.retryAfterMs = parseRetryAfterMs(response.headers?.get("retry-after"));
      const providerDetails = extractProviderErrorDetails(raw);
      error.providerErrorCode = providerDetails.providerCode ?? providerDetails.code;
      error.providerLimitSource = providerDetails.limitSource;
      error.providerErrorType = providerDetails.errorType;
      error.rateLimitHeaders = {
        limit: response.headers?.get("x-ratelimit-limit") ?? null,
        remaining: response.headers?.get("x-ratelimit-remaining") ?? null,
        reset: response.headers?.get("x-ratelimit-reset") ?? null,
        shouldRetry: response.headers?.get("x-should-retry") ?? null
      };
      throw error;
    }

    let data;
    try {
      data = JSON.parse(raw);
    } catch (cause) {
      const error = new Error("OpenRouter returned invalid JSON.", { cause });
      error.statusCode = 502;
      error.category = "provider_invalid_json";
      error.retryable = true;
      throw error;
    }

    const choice = data?.choices?.[0];
    const content = extractResponseText(choice?.message?.content).trim();
    if (!content) {
      const error = new Error("Model returned an empty response.");
      error.statusCode = 502;
      error.category = "provider_empty_response";
      error.retryable = true;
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

function parseRetryAfterMs(value, now = Date.now()) {
  if (typeof value !== "string" || !value.trim()) return null;
  const normalized = value.trim();
  if (/^\d+(?:\.\d+)?$/.test(normalized)) {
    const milliseconds = Number(normalized) * 1000;
    return Number.isFinite(milliseconds)
      ? Math.min(Math.max(0, Math.ceil(milliseconds)), MAX_RETRY_AFTER_MS)
      : null;
  }
  const timestamp = Date.parse(normalized);
  if (!Number.isFinite(timestamp)) return null;
  return Math.min(Math.max(0, timestamp - now), MAX_RETRY_AFTER_MS);
}

function extractProviderErrorDetails(raw) {
  try {
    const payload = JSON.parse(raw);
    const providerError = payload?.error;
    const metadata = providerError?.metadata;
    const code = providerError?.code ?? null;
    const providerCode = metadata?.provider_code ?? null;
    const limitSource = metadata?.limit_source ?? null;
    const errorType = metadata?.error_type ?? providerError?.type ?? null;
    return {
      code: (typeof code === "string" || typeof code === "number") && String(code).length <= 80 ? code : null,
      providerCode: (typeof providerCode === "string" || typeof providerCode === "number") && String(providerCode).length <= 80 ? providerCode : null,
      limitSource: typeof limitSource === "string" && limitSource.length <= 100 ? limitSource : null,
      errorType: typeof errorType === "string" && errorType.length <= 100 ? errorType : null
    };
  } catch (cause) {
    if (!(cause instanceof SyntaxError)) throw cause;
  }
  return { code: null, providerCode: null, limitSource: null, errorType: null };
}

async function requestCompletionWithRetry({
  model,
  prompt,
  apiKey,
  fetchImpl,
  timeoutMs,
  wait,
  maxAttempts = MAX_TRANSIENT_ATTEMPTS,
  retryDelayMs = DEFAULT_RETRY_DELAY_MS,
  maxRateLimitRetryMs = 10000
}) {
  for (let attempt = 1; attempt <= maxAttempts; attempt += 1) {
    try {
      const completion = await requestCompletion({
        model,
        prompt,
        apiKey,
        fetchImpl,
        timeoutMs
      });
      return { completion, attempts: attempt };
    } catch (error) {
      const isShortRateLimit = error.category === "provider_rate_limited" &&
        Number.isSafeInteger(error.retryAfterMs) &&
        error.retryAfterMs <= maxRateLimitRetryMs;
      if (attempt >= maxAttempts || (error.retryable !== true && !isShortRateLimit)) {
        error.attempts = attempt;
        throw error;
      }
      const providerDelay = isShortRateLimit ? error.retryAfterMs : 0;
      await wait(Math.max(retryDelayMs * attempt, providerDelay));
    }
  }
  throw new Error("Provider retry loop ended unexpectedly.");
}

function buildLeaderboard(models, results, caseCount = 0) {
  return models.map((model) => {
    const modelResults = results.filter((result) => result.model === model);
    const successful = modelResults.filter((result) => Array.isArray(result.checks));
    const availabilityFailures = modelResults.filter((result) => result.error).length;
    const failedQualityCases = successful.filter((result) => result.checks.some((check) => !check.passed)).length;
    const isRateLimited = modelResults.some((result) => result.error?.category === "provider_rate_limited");
    const availabilityStatus = isRateLimited ? "rate_limited"
      : successful.length > 0 && availabilityFailures > 0 ? "degraded"
      : successful.length > 0 ? "available" : modelResults.length > 0 ? "unavailable" : "not_attempted";
    const passedChecks = successful.reduce((sum, result) => sum + result.checks.filter((check) => check.passed).length, 0);
    const totalChecks = successful.reduce((sum, result) => sum + result.checks.length, 0);
    return {
      model, availability_status: availabilityStatus, availability_failures: availabilityFailures,
      attempted_cases: modelResults.length, skipped_cases: Math.max(0, caseCount - modelResults.length),
      completed_cases: successful.length, failed_cases: failedQualityCases,
      passed_checks: passedChecks, total_checks: totalChecks,
      score_percent: successful.length === caseCount && modelResults.length === caseCount && totalChecks > 0
        ? Math.round((passedChecks / totalChecks) * 1000) / 10
        : null,
      partial_score_percent: totalChecks === 0 ? null : Math.round((passedChecks / totalChecks) * 1000) / 10,
      coverage_percent: caseCount === 0 ? 0 : Math.round((successful.length / caseCount) * 1000) / 10,
      spartan: summarizeSpartanAssessments(modelResults.map((result) => result.spartan_assessment), caseCount)
    };
  }).sort((left, right) => {
    if (left.score_percent === null && right.score_percent !== null) return 1;
    if (right.score_percent === null && left.score_percent !== null) return -1;
    if (left.score_percent !== right.score_percent) return (right.score_percent || 0) - (left.score_percent || 0);
    if (left.coverage_percent !== right.coverage_percent) return right.coverage_percent - left.coverage_percent;
    if (left.partial_score_percent !== right.partial_score_percent) return (right.partial_score_percent || 0) - (left.partial_score_percent || 0);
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
  wait = delay,
  maxAttempts = MAX_TRANSIENT_ATTEMPTS,
  retryDelayMs = DEFAULT_RETRY_DELAY_MS,
  executeGeneratedCodeImpl = executeGeneratedCode
}) {
  if (!Array.isArray(models) || models.length < 1 || models.length > MAX_CANDIDATES) {
    throw new TypeError("models must be an array containing 1 to 8 model IDs.");
  }
  if (!Array.isArray(cases) || cases.length < 1) {
    throw new TypeError("cases must be a non-empty array.");
  }
  if (typeof wait !== "function" || typeof executeGeneratedCodeImpl !== "function") {
    throw new TypeError("wait and executeGeneratedCodeImpl must be functions.");
  }
  if (!Number.isSafeInteger(maxAttempts) || maxAttempts < 1 || maxAttempts > 3) {
    throw new RangeError("maxAttempts must be an integer from 1 to 3.");
  }
  if (!Number.isSafeInteger(retryDelayMs) || retryDelayMs < 0 || retryDelayMs > 30000) {
    throw new RangeError("retryDelayMs must be an integer from 0 to 30000.");
  }

  const results = [];
  const rateLimitResults = [];

  for (const model of models) {
    let modelUnavailable = false;
    for (const testCase of cases) {
      if (modelUnavailable) break;
      if (results.length > 0 && intervalMs > 0) {
        await wait(intervalMs);
      }

      const startedAt = Date.now();
      try {
        const request = await requestCompletionWithRetry({
          model,
          prompt: testCase.prompt,
          apiKey,
          fetchImpl,
          timeoutMs,
          wait,
          maxAttempts,
          retryDelayMs
        });
        const completion = request.completion;
        const checks = evaluateSemanticChecks(
          { id: testCase.evaluatorId, caseId: testCase.id },
          completion.content
        );
        checks.push({
          name: "응답 잘림 없음",
          passed: completion.finishReason !== "length"
        });

        let execution = null;
        if (["group-by-stable", "async-single-flight", "bounded-config-parser", "versioned-cache-invalidation"].includes(testCase.id)) {
          try {
            execution = await executeGeneratedCodeImpl(testCase.id, completion.content);
          } catch (error) {
            execution = {
              status: "error",
              exitCode: null,
              stdout: "",
              stderr: error.message
            };
          }
          checks.push({
            name: "격리 환경 독립 실행 테스트",
            passed: execution.hidden_tests?.status === "passed" && execution.hidden_tests.exitCode === 0
          });
          checks.push({
            name: "생성 테스트 실행",
            passed: execution.candidate_tests?.status === "passed" && execution.candidate_tests.exitCode === 0
          });
          if (execution.mutation_tests && !["not_applicable", "invalid_mutant"].includes(execution.mutation_tests.status)) {
            checks.push({
              name: "변이 테스트로 후보 테스트 민감도 검증",
              passed: execution.mutation_tests.status === "killed"
            });
          }
        }

        const spartanAssessment = assessSpartanCase(checks, execution);
        results.push({
          model,
          case_id: testCase.id,
          spartan_assessment: spartanAssessment,
          elapsed_ms: Date.now() - startedAt,
          request_attempts: request.attempts,
          finish_reason: completion.finishReason,
          usage: completion.usage,
          execution,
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
          request_attempts: Number.isSafeInteger(error.attempts) ? error.attempts : 1,
          error: {
            category: typeof error.category === "string"
              ? error.category
              : Number.isInteger(error.statusCode)
                ? "provider_http_error"
                : "provider_transport_error",
            status_code: Number.isInteger(error.statusCode) ? error.statusCode : null,
            retryable: error.retryable === true,
            retry_after_ms: Number.isSafeInteger(error.retryAfterMs) ? error.retryAfterMs : null,
            provider_error_code: error.providerErrorCode ?? null,
            provider_limit_source: error.providerLimitSource ?? null,
            provider_error_type: error.providerErrorType ?? null,
            rate_limit_headers: error.rateLimitHeaders ?? null,
            message: error.message
          }
        });
        if (error.statusCode === 429 || error.category === "provider_rate_limited") {
          rateLimitResults.push({ model, case_id: testCase.id, error });
          modelUnavailable = true;
        } else {
          modelUnavailable = true;
        }
      }
    }
  }

  const completedCases = results.filter((result) => Array.isArray(result.checks)).length;
  const expectedCases = models.length * cases.length;
  const status = rateLimitResults.length > 0
    ? completedCases > 0 ? "partial_provider_rate_limited" : "inconclusive_provider_rate_limited"
    : completedCases === expectedCases ? "completed"
      : completedCases > 0 ? "partial" : "inconclusive_provider_unavailable";

  return {
    benchmark: "STUDIO Code-X candidate screening",
    version: 6,
    status,
    quality_target: QUALITY_TARGET,
    created_at: new Date().toISOString(),
    models,
    cases: cases.map((testCase) => testCase.id),
    availability: {
      status: rateLimitResults.length > 0 ? completedCases > 0 ? "degraded" : "rate_limited"
        : results.some((result) => result.error) ? "degraded" : "available",
      circuit_breaker: rateLimitResults.length > 0 ? "per_model_rate_limit" : "inactive",
      rate_limited_models: rateLimitResults.map((entry) => ({
        model: entry.model, case_id: entry.case_id,
        retry_after_ms: Number.isSafeInteger(entry.error.retryAfterMs) ? entry.error.retryAfterMs : null,
        provider_error_code: entry.error.providerErrorCode ?? null,
        limit_source: entry.error.providerLimitSource ?? null,
        error_type: entry.error.providerErrorType ?? null,
        rate_limit_headers: entry.error.rateLimitHeaders ?? null
      })),
      skipped_models: []
    },
    rate_limited: rateLimitResults.length > 0,
    leaderboard: buildLeaderboard(models, results, cases.length),
    results,
    limitations: [
      "Node.js coding tasks require a CommonJS implementation and a candidate-authored node:test suite. Both the model-authored suite and independent hidden tests run in separate network-disabled Docker containers with resource limits.",
      "The Rhino ES5 task is statically screened only; it is not run because the MessengerBotR runtime and API2 event environment are not present in this CI sandbox.",
      "Report version 5 requires candidate-authored tests to kill a task-specific valid mutant when a mutation pattern is recognized.",
      "Report version 5 sets score_percent to null until every case completes; partial_score_percent and coverage_percent expose incomplete evidence.",
      "Report version 6 adds a strict Spartan grade: critical executable-test gate failures cap a case at 59/F, while infrastructure timeouts remain unscored.",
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
    status: report.status,
    rate_limited: report.rate_limited,
    availability: report.availability,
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
  QUALITY_TARGET,
  DEFAULT_MODELS,
  CASES,
  parseModelList,
  extractResponseText,
  requestCompletion,
  executeGeneratedCode,
  createMutationVariant,
  buildLeaderboard,
  assessSpartanCase,
  summarizeSpartanAssessments,
  runBenchmark
};
