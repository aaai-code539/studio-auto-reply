const crypto = require("node:crypto");

const MAX_PENDING_JOBS = 4;

function createQueueError(message, statusCode = 503) {
  const error = new Error(message);
  error.statusCode = statusCode;
  return error;
}

function createJobQueue({ timeoutMs = 12000, maxPending = MAX_PENDING_JOBS } = {}) {
  const pending = new Map();
  const ready = [];

  function expire(job) {
    if (pending.get(job.id) !== job) return;
    pending.delete(job.id);
    job.reject(createQueueError("Termux worker did not complete the execution job in time.", 504));
  }

  function submit(payload) {
    if (pending.size >= maxPending) {
      return Promise.reject(createQueueError("Execution queue is full or the worker is busy.", 503));
    }

    return new Promise((resolve, reject) => {
      const job = {
        id: crypto.randomUUID(),
        lease: crypto.randomBytes(24).toString("hex"),
        payload,
        state: "queued",
        resolve,
        reject,
        timer: null
      };
      job.timer = setTimeout(() => expire(job), timeoutMs);
      pending.set(job.id, job);
      ready.push(job);
    });
  }

  function claim() {
    while (ready.length > 0) {
      const job = ready.shift();
      if (pending.get(job.id) !== job || job.state !== "queued") continue;
      job.state = "leased";
      return {
        id: job.id,
        lease: job.lease,
        payload: job.payload
      };
    }
    return null;
  }

  function complete(id, lease, result) {
    const job = pending.get(id);
    if (!job || job.state !== "leased" || !safeEqual(job.lease, lease)) return false;
    clearTimeout(job.timer);
    pending.delete(id);
    job.resolve(result);
    return true;
  }

  function fail(id, lease, message) {
    const job = pending.get(id);
    if (!job || job.state !== "leased" || !safeEqual(job.lease, lease)) return false;
    clearTimeout(job.timer);
    pending.delete(id);
    job.reject(createQueueError(
      typeof message === "string" && message.length > 0
        ? "Termux worker failed to execute the job."
        : "Termux worker failed to execute the job.",
      502
    ));
    return true;
  }

  function safeEqual(expected, supplied) {
    if (typeof supplied !== "string" || supplied.length !== expected.length) return false;
    const left = Buffer.from(expected);
    const right = Buffer.from(supplied);
    return crypto.timingSafeEqual(left, right);
  }

  return Object.freeze({
    submit,
    claim,
    complete,
    fail,
    get pendingCount() {
      return pending.size;
    }
  });
}

module.exports = { createJobQueue, MAX_PENDING_JOBS };
