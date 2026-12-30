const test = require("node:test");
const assert = require("node:assert/strict");
const { createCodeRunner } = require("../src/runner");
const { createJobQueue } = require("../src/job-queue");

function successResult() {
  return { stdout: "42\\n", stderr: "", exitCode: 0, timedOut: false, durationMs: 12 };
}

test("runner submits bounded JavaScript to the Termux job queue", async () => {
  const queue = createJobQueue({ timeoutMs: 1000 });
  const execute = createCodeRunner({ queue });
  const pending = execute({ language: "javascript", code: "console.log(42)" });
  const job = queue.claim();

  assert.deepEqual(job.payload, { language: "javascript", code: "console.log(42)" });
  assert.equal(queue.complete(job.id, job.lease, successResult()), true);
  const result = await pending;
  assert.equal(result.stdout, "42\\n");
  assert.equal(result.exitCode, 0);
});

test("runner rejects unsupported languages and oversized source", async () => {
  const execute = createCodeRunner({ queue: createJobQueue() });
  await assert.rejects(execute({ language: "python", code: "print(1)" }), /Only JavaScript/);
  await assert.rejects(execute({ language: "javascript", code: "x".repeat(20001) }), /Only JavaScript/);
});

test("runner fails closed when the worker queue is missing", async () => {
  const execute = createCodeRunner({ queue: null });
  await assert.rejects(execute({ language: "javascript", code: "1" }), /not configured/);
});

test("runner rejects malformed execution results", async () => {
  const queue = createJobQueue({ timeoutMs: 1000 });
  const execute = createCodeRunner({ queue });
  const pending = execute({ language: "javascript", code: "1" });
  const job = queue.claim();
  queue.complete(job.id, job.lease, {});
  await assert.rejects(pending, /invalid result/);
});

test("runner forwards bounded workspace test payloads", async () => {
  const queue = createJobQueue({ timeoutMs: 1000 });
  const execute = createCodeRunner({ queue });
  const pending = execute({
    language: "javascript",
    files: { "test/math.test.js": "console.log('ok')" },
    entrypoint: "test/math.test.js",
    mode: "test"
  });
  const job = queue.claim();
  assert.equal(job.payload.entrypoint, "test/math.test.js");
  assert.equal(job.payload.mode, "test");
  queue.complete(job.id, job.lease, successResult());
  const result = await pending;
  assert.equal(result.exitCode, 0);
});

test("runner rejects workspace path traversal", async () => {
  const execute = createCodeRunner({ queue: createJobQueue() });
  await assert.rejects(execute({
    language: "javascript",
    files: { "../escape.js": "1" },
    entrypoint: "../escape.js",
    mode: "script"
  }), /invalid path or file/);
});

test("runner rejects missing workspace entrypoints and unknown payload fields", async () => {
  const execute = createCodeRunner({ queue: createJobQueue() });
  await assert.rejects(execute({
    language: "javascript",
    files: { "src/main.js": "1" },
    entrypoint: "missing.js",
    mode: "script"
  }), /entrypoint is missing/);
  await assert.rejects(execute({
    language: "javascript",
    code: "1",
    extra: true
  }), /Invalid JavaScript execution request/);
});
