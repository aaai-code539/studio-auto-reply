const test = require("node:test");
const assert = require("node:assert/strict");
const { createCodeRunner } = require("../src/runner");

function response(status, body) {
  return {
    ok: status >= 200 && status < 300,
    status,
    headers: { get: () => String(Buffer.byteLength(body)) },
    text: async () => body
  };
}

test("runner sends only the bounded JavaScript execution request", async () => {
  let captured;
  const execute = createCodeRunner({
    url: "https://runner.example",
    token: "test-token",
    fetchImpl: async (url, options) => {
      captured = { url: String(url), options };
      return response(200, JSON.stringify({
        stdout: "42\\n", stderr: "", exitCode: 0, timedOut: false, durationMs: 12
      }));
    }
  });
  const result = await execute({ language: "javascript", code: "console.log(42)" });
  assert.equal(captured.url, "https://runner.example/v1/execute");
  assert.equal(captured.options.headers.authorization, "Bearer test-token");
  assert.deepEqual(JSON.parse(captured.options.body), {
    language: "javascript", code: "console.log(42)"
  });
  assert.equal(result.stdout, "42\\n");
  assert.equal(result.exitCode, 0);
});

test("runner rejects unsupported languages and oversized source", async () => {
  const execute = createCodeRunner({ url: "https://runner.example", token: "x" });
  await assert.rejects(execute({ language: "python", code: "print(1)" }), /Only JavaScript/);
  await assert.rejects(execute({ language: "javascript", code: "x".repeat(20001) }), /Only JavaScript/);
});

test("runner fails closed when configuration is missing", async () => {
  const execute = createCodeRunner({ url: "", token: "" });
  await assert.rejects(execute({ language: "javascript", code: "1" }), /not configured/);
});

test("runner rejects malformed and oversized responses", async () => {
  const malformed = createCodeRunner({
    url: "https://runner.example", token: "x",
    fetchImpl: async () => response(200, "{}")
  });
  await assert.rejects(malformed({ language: "javascript", code: "1" }), /invalid result/);

  const oversized = createCodeRunner({
    url: "https://runner.example", token: "x",
    fetchImpl: async () => response(200, "x".repeat(220001))
  });
  await assert.rejects(oversized({ language: "javascript", code: "1" }), /size limit/);
});

test("runner maps upstream HTTP failures without exposing response bodies", async () => {
  const execute = createCodeRunner({
    url: "https://runner.example", token: "x",
    fetchImpl: async () => response(503, JSON.stringify({ secret: "do not expose" }))
  });
  await assert.rejects(execute({ language: "javascript", code: "1" }), /rejected the request/);
});


test("runner forwards bounded workspace test payloads", async () => {
  let body;
  const execute = createCodeRunner({
    url: "https://runner.example",
    token: "test-token",
    fetchImpl: async (_url, options) => {
      body = JSON.parse(options.body);
      return response(200, JSON.stringify({
        stdout: "pass 1", stderr: "", exitCode: 0, timedOut: false, durationMs: 20
      }));
    }
  });
  const result = await execute({
    language: "javascript",
    files: { "test/math.test.js": "console.log('ok')" },
    entrypoint: "test/math.test.js",
    mode: "test"
  });
  assert.equal(body.entrypoint, "test/math.test.js");
  assert.equal(body.mode, "test");
  assert.equal(result.exitCode, 0);
});

test("runner rejects workspace path traversal", async () => {
  const execute = createCodeRunner({ url: "https://runner.example", token: "x" });
  await assert.rejects(execute({
    language: "javascript",
    files: { "../escape.js": "1" },
    entrypoint: "../escape.js",
    mode: "script"
  }), /invalid path or file/);
});
