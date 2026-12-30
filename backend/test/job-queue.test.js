const test = require("node:test");
const assert = require("node:assert/strict");
const { createJobQueue } = require("../src/job-queue");

test("queue leases a job and resolves the waiting execution request", async () => {
  const queue = createJobQueue({ timeoutMs: 1000 });
  const resultPromise = queue.submit({ code: "console.log(42)" });
  const job = queue.claim();

  assert.equal(job.payload.code, "console.log(42)");
  assert.equal(queue.pendingCount, 1);
  assert.equal(queue.complete(job.id, job.lease, {
    stdout: "42",
    stderr: "",
    exitCode: 0,
    timedOut: false,
    durationMs: 2
  }), true);
  assert.deepEqual(await resultPromise, {
    stdout: "42",
    stderr: "",
    exitCode: 0,
    timedOut: false,
    durationMs: 2
  });
  assert.equal(queue.pendingCount, 0);
});

test("queue rejects stale or forged leases and duplicate completion", async () => {
  const queue = createJobQueue({ timeoutMs: 1000 });
  const resultPromise = queue.submit({ code: "1" });
  const job = queue.claim();

  assert.equal(queue.complete(job.id, "wrong-lease", {}), false);
  assert.equal(queue.complete(job.id, job.lease, { exitCode: 0 }), true);
  assert.equal(queue.complete(job.id, job.lease, { exitCode: 0 }), false);
  await resultPromise;
});

test("queue enforces the pending job limit", async () => {
  const queue = createJobQueue({ timeoutMs: 1000, maxPending: 1 });
  const resultPromise = queue.submit({ code: "1" });
  await assert.rejects(queue.submit({ code: "2" }), /queue is full/);
  const job = queue.claim();
  queue.complete(job.id, job.lease, { exitCode: 0 });
  await resultPromise;
});

test("queue expires jobs when the worker does not return a result", async () => {
  const queue = createJobQueue({ timeoutMs: 20 });
  const resultPromise = queue.submit({ code: "1" });
  await assert.rejects(resultPromise, /did not complete/);
  assert.equal(queue.pendingCount, 0);
  assert.equal(queue.claim(), null);
});

test("queue does not lease the same job twice", async () => {
  const queue = createJobQueue({ timeoutMs: 1000 });
  const resultPromise = queue.submit({ code: "1" });
  const first = queue.claim();
  assert.equal(queue.claim(), null);
  queue.complete(first.id, first.lease, { exitCode: 0 });
  await resultPromise;
});
