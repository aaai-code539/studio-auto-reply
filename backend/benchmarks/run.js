#!/usr/bin/env node
"use strict";

// STUDIO Code-X benchmark runner. Node.js 22+; no third-party dependencies.
const fs = require("node:fs/promises");
const path = require("node:path");
const { performance } = require("node:perf_hooks");

const BASE_URL = (process.env.STUDIO_GATEWAY_URL || "https://studio-nexus-gateway.onrender.com").replace(/\/$/, "");
const API_TOKEN = process.env.STUDIO_API_TOKEN;
const MODEL = "studio-code-x";
const OUTPUT_DIR = path.join(__dirname, "results");
const TIMEOUT_MS = 120_000;

const cases = [
  {
    id: "debug-root-cause",
    category: "debugging",
    agent: false,
    prompt: [
      "Find the root cause and propose the smallest safe fix. Do not merely rewrite the code.",
      "Code: async function loadUser(id) { const cached = cache[id]; if (cached) return cached; const user = await fetchUser(id); cache[id] = user; return user; }",
      "Observed: two concurrent calls for the same uncached id both call fetchUser. Also, a failed fetch leaves no cache entry.",
      "Explain the race precisely, show a corrected implementation that deduplicates in-flight requests, and explain how rejection cleanup works."
    ].join("\n"),
    checks: [
      ["in-flight deduplication", /in.?flight|pending|promise/i],
      ["rejection cleanup", /finally|delete|cleanup|reject/i],
      ["same-key concurrency", /same|concurrent|simultaneous/i],
      ["code sample", /```|function|=>/]
    ]
  },
  {
    id: "architecture-idempotency",
    category: "architecture",
    agent: false,
    prompt: [
      "Design a reliable webhook ingestion flow for at-least-once delivery.",
      "Requirements: duplicate event delivery must not duplicate side effects; events may arrive out of order; database writes can fail; downstream notification delivery can time out.",
      "Return: component boundaries, data model constraints, transaction/outbox strategy, retry policy, and failure-mode tests. State trade-offs. Do not assume exactly-once delivery."
    ].join("\n"),
    checks: [
      ["idempotency key", /idempotency|unique constraint|unique index/i],
      ["outbox or equivalent", /outbox|transactional event|durable queue/i],
      ["retry/backoff", /retry|backoff/i],
      ["ordering strategy", /ordering|sequence|version|timestamp/i],
      ["failure tests", /test|failure|timeout/i]
    ]
  },
  {
    id: "implementation-and-tests",
    category: "implementation",
    agent: false,
    prompt: [
      "Implement a JavaScript function groupByStable(items, keySelector).",
      "Requirements: preserve first-seen group order and item order; support keys including '__proto__' and objects converted to strings; do not mutate input; throw TypeError for non-array items or non-function selector.",
      "Provide the complete function and Node.js built-in node:test tests for empty input, repeated keys, '__proto__', stable ordering, and invalid arguments. Explain the data structure choice."
    ].join("\n"),
    checks: [
      ["prototype-safe structure", /Map\s*\(/],
      ["input validation", /Array\.isArray|TypeError/],
      ["non-mutation", /does not mutate|without mutating|immutable|input.*unchanged/i],
      ["node:test coverage", /node:test|describe\(|it\(|test\(/],
      ["prototype edge case", /__proto__/]
    ]
  },
  {
    id: "workspace-multi-file",
    category: "agent-workspace",
    agent: true,
    workspace: {
      "src/retry.js": "function retry(operation, options) { return operation(); }\nmodule.exports = { retry };\n",
      "test/retry.test.js": "const test = require('node:test');\nconst assert = require('node:assert/strict');\nconst { retry } = require('../src/retry');\ntest('placeholder', async () => { assert.equal(await retry(async () => 7), 7); });\n"
    },
    required_tools: ["workspace_list", "workspace_write"],
    prompt: [
      "Inspect the supplied workspace and implement a bounded async retry utility.",
      "Requirements: options are { retries, delayMs, shouldRetry }; retries means retries after the first attempt; reject immediately for invalid options; do not retry when shouldRetry returns false; preserve the final original error; use awaited timers; export retry.",
      "Update src/retry.js and replace/add tests in test/retry.test.js. You MUST write the changed files into the workspace. In your final response, summarize the implementation and list changed paths. Do not claim tests ran."
    ].join("\n"),
    checks: [
      ["workspace changed files", null],
      ["retry implementation", /retry|attempt/i],
      ["error propagation", /throw|reject|error/i]
    ]
  }
];

function assertEnvironment() {
  if (!API_TOKEN) {
    throw new Error("STUDIO_API_TOKEN is missing. Set it in the shell; do not paste it into chat.");
  }
}

function evaluateChecks(testCase, content, studio) {
  return testCase.checks.map(([name, pattern]) => {
    if (name === "workspace changed files") {
      const changed = studio?.agent?.workspace?.changed || [];
      return { name, passed: changed.includes("src/retry.js") && changed.includes("test/retry.test.js") };
    }
    return { name, passed: pattern.test(content) };
  });
}

async function runCase(testCase) {
  const payload = {
    model: MODEL,
    messages: [{ role: "user", content: testCase.prompt }],
    temperature: 0.1,
    max_tokens: 3000,
    ...(testCase.agent ? { agent: true, workspace: testCase.workspace, required_tools: testCase.required_tools } : {})
  };

  const started = performance.now();
  const response = await fetch(`${BASE_URL}/v1/chat/completions`, {
    method: "POST",
    headers: {
      authorization: `Bearer ${API_TOKEN}`,
      "content-type": "application/json"
    },
    body: JSON.stringify(payload),
    signal: AbortSignal.timeout(TIMEOUT_MS)
  });
  const elapsedMs = Math.round(performance.now() - started);
  const raw = await response.text();
  let data;
  try {
    data = JSON.parse(raw);
  } catch (cause) {
    throw new Error(`Case ${testCase.id}: gateway returned invalid JSON (HTTP ${response.status}).`, { cause });
  }

  if (!response.ok) {
    throw new Error(`Case ${testCase.id}: gateway returned HTTP ${response.status}: ${data?.error?.message || "unknown error"}`);
  }

  const content = data?.choices?.[0]?.message?.content;
  if (typeof content !== "string") {
    throw new Error(`Case ${testCase.id}: assistant content is missing.`);
  }

  const checks = evaluateChecks(testCase, content, data._studio);
  return {
    id: testCase.id,
    category: testCase.category,
    elapsed_ms: elapsedMs,
    provider: data?._studio?.provider || null,
    provider_model: data?._studio?.provider_model || null,
    agent_steps: data?._studio?.agent?.steps || null,
    checks,
    passed_checks: checks.filter((item) => item.passed).length,
    total_checks: checks.length,
    response: content,
    workspace: data?._studio?.agent?.workspace || null
  };
}

async function main() {
  assertEnvironment();
  const results = [];
  for (const testCase of cases) {
    process.stdout.write(`Running ${testCase.id}... `);
    try {
      const result = await runCase(testCase);
      results.push(result);
      process.stdout.write(`${result.passed_checks}/${result.total_checks} structural checks\n`);
    } catch (error) {
      results.push({ id: testCase.id, category: testCase.category, error: error.message });
      process.stdout.write(`FAILED: ${error.message}\n`);
    }
  }

  const summary = {
    benchmark: "STUDIO Code-X",
    version: 1,
    model_alias: MODEL,
    base_url: BASE_URL,
    created_at: new Date().toISOString(),
    note: "Structural checks are not a substitute for expert correctness review or execution tests.",
    cases: results,
    totals: {
      cases: results.length,
      successful_requests: results.filter((item) => !item.error).length,
      passed_checks: results.reduce((sum, item) => sum + (item.passed_checks || 0), 0),
      total_checks: results.reduce((sum, item) => sum + (item.total_checks || 0), 0)
    }
  };

  await fs.mkdir(OUTPUT_DIR, { recursive: true });
  const filename = `run-${new Date().toISOString().replace(/[:.]/g, "-")}.json`;
  const outputPath = path.join(OUTPUT_DIR, filename);
  await fs.writeFile(outputPath, JSON.stringify(summary, null, 2) + "\n", { mode: 0o600 });
  process.stdout.write(`Report: ${outputPath}\n`);
  process.stdout.write(`Structural score: ${summary.totals.passed_checks}/${summary.totals.total_checks}\n`);

  if (summary.totals.successful_requests !== cases.length) process.exitCode = 1;
}

main().catch((error) => {
  process.stderr.write(`${error.stack || error.message}\n`);
  process.exitCode = 1;
});
