const test = require("node:test");
const assert = require("node:assert/strict");
const { runAgent, executeTool } = require("../src/agent");

test("calculator is allowlisted and rejects division by zero", () => {
  assert.deepEqual(executeTool("calculator", { operation: "multiply", a: 6, b: 7 }), { value: 42 });
  assert.throws(() => executeTool("calculator", { operation: "divide", a: 1, b: 0 }), /Division by zero/);
});

test("unknown tools are rejected", () => {
  assert.throws(() => executeTool("shell", {}), /not allowlisted/);
});

test("workspace test mode rejects ordinary JavaScript entrypoints", () => {
  const workspace = require("../src/workspace").createWorkspace({
    "src/index.js": "console.log('not a test');"
  });
  assert.throws(
    () => executeTool(
      "workspace_execute",
      { entrypoint: "src/index.js", mode: "test" },
      workspace,
      async () => ({ stdout: "", stderr: "", exitCode: 0, timedOut: false, durationMs: 1 })
    ),
    /recognized JavaScript test entrypoint/
  );
});

test("agent instructions are merged into the leading system message", async () => {
  let captured;
  await runAgent({
    messages: [
      { role: "system", content: "Studio system prompt." },
      { role: "user", content: "What is 6 times 7?" }
    ],
    complete: async (messages) => {
      captured = messages;
      return { content: JSON.stringify({ final: "42" }), usage: null };
    }
  });
  assert.equal(captured[0].role, "system");
  assert.match(captured[0].content, /Studio system prompt/);
  assert.match(captured[0].content, /AGENT PROTOCOL/);
  assert.match(captured[0].content, /json/);
  assert.equal(captured.some((message, index) => index > 0 && message.role === "system"), false);
});

test("agent executes a tool then returns a final answer with aggregated usage", async () => {
  let calls = 0;
  const result = await runAgent({
    messages: [{ role: "user", content: "What is 6 times 7?" }],
    complete: async () => {
      calls += 1;
      if (calls === 1) {
        return {
          content: JSON.stringify({ tool: "calculator", input: { operation: "multiply", a: 6, b: 7 } }),
          usage: { prompt_tokens: 10, completion_tokens: 5, total_tokens: 15 },
          provider: "groq",
          providerModel: "test-model"
        };
      }
      return {
        content: JSON.stringify({ final: "42" }),
        usage: { prompt_tokens: 20, completion_tokens: 3, total_tokens: 23 },
        provider: "groq",
        providerModel: "test-model"
      };
    }
  });
  assert.equal(result.content, "42");
  assert.equal(result.agent.steps, 2);
  assert.equal(result.agent.toolCalls.length, 1);
  assert.deepEqual(result.usage, { prompt_tokens: 30, completion_tokens: 8, total_tokens: 38 });
});

test("agent rejects mixed or extra protocol fields", async () => {
  await assert.rejects(
    runAgent({
      messages: [{ role: "user", content: "Answer." }],
      complete: async () => ({
        content: JSON.stringify({ final: "42", html: "<svg/>" }),
        usage: null
      })
    }),
    /exactly one valid final answer/
  );
});

test("agent feeds recoverable tool failures back and requires a successful call", async () => {
  let calls = 0;
  const workspace = require("../src/workspace").createWorkspace({
    "src/index.js": "module.exports = 42;"
  });
  const result = await runAgent({
    workspace,
    requiredTools: ["workspace_list", "workspace_read"],
    messages: [{ role: "user", content: "Read src/index.js." }],
    complete: async (messages) => {
      calls += 1;
      if (calls === 1) {
        return { content: JSON.stringify({ tool: "workspace_list", input: {} }), usage: null };
      }
      if (calls === 2) {
        return {
          content: JSON.stringify({ tool: "workspace_read", input: { path: "src/missing.js" } }),
          usage: null
        };
      }
      if (calls === 3) {
        assert.match(messages.at(-1).content, /Workspace file not found/);
        return {
          content: JSON.stringify({ tool: "workspace_read", input: { path: "src/index.js" } }),
          usage: null
        };
      }
      return { content: JSON.stringify({ final: "Read successfully." }), usage: null };
    }
  });

  assert.equal(result.content, "Read successfully.");
  assert.equal(result.agent.toolCalls.length, 3);
  assert.deepEqual(result.agent.toolCalls[1].error, {
    statusCode: 404,
    message: "Workspace file not found."
  });
  assert.equal(result.agent.toolCalls[2].result.content, "module.exports = 42;");
});

test("agent does not swallow unexpected tool implementation errors", async () => {
  const failure = new Error("unexpected implementation failure");
  await assert.rejects(
    runAgent({
      messages: [{ role: "user", content: "Run code." }],
      executeCode: async () => { throw failure; },
      complete: async () => ({
        content: JSON.stringify({
          tool: "code_execute",
          input: { language: "javascript", code: "1 + 1" }
        }),
        usage: null
      })
    }),
    (error) => error === failure
  );
});

test("agent stops after the configured step limit", async () => {
  await assert.rejects(
    runAgent({
      messages: [{ role: "user", content: "Loop" }],
      maxSteps: 2,
      complete: async () => ({
        content: JSON.stringify({ tool: "calculator", input: { operation: "add", a: 1, b: 1 } }),
        usage: null
      })
    }),
    /step limit/
  );
});


test("required tools reject premature final answers and execute before final", async () => {
  let calls = 0;
  const result = await runAgent({
    requiredTools: ["calculator"],
    messages: [{ role: "user", content: "Calculate 12345 times 6789." }],
    complete: async () => {
      calls += 1;
      if (calls === 1) {
        return { content: JSON.stringify({ final: "83,810,205" }), usage: null };
      }
      if (calls === 2) {
        return {
          content: JSON.stringify({
            tool: "calculator",
            input: { operation: "multiply", a: 12345, b: 6789 }
          }),
          usage: null
        };
      }
      return { content: JSON.stringify({ final: "83,810,205" }), usage: null };
    }
  });

  assert.equal(result.content, "83,810,205");
  assert.equal(result.agent.steps, 3);
  assert.deepEqual(result.agent.toolCalls, [
    { tool: "calculator", result: { value: 83810205 } }
  ]);
});

test("required tools fail closed when not called before the step limit", async () => {
  await assert.rejects(
    runAgent({
      requiredTools: ["calculator"],
      maxSteps: 2,
      messages: [{ role: "user", content: "Calculate." }],
      complete: async () => ({
        content: JSON.stringify({ final: "done" }),
        usage: null
      })
    }),
    /step limit/
  );
});

test("agent rejects unknown required tools", async () => {
  await assert.rejects(
    runAgent({
      requiredTools: ["shell"],
      messages: [{ role: "user", content: "Run a command." }],
      complete: async () => ({ content: JSON.stringify({ final: "no" }), usage: null })
    }),
    /allowlisted/
  );
});


test("agent reads and writes supplied workspace files", async () => {
  let calls = 0;
  const workspace = require("../src/workspace").createWorkspace({
    "src/math.js": "module.exports = (a, b) => a - b;"
  });
  const result = await runAgent({
    workspace,
    requiredTools: ["workspace_list", "workspace_read", "workspace_write"],
    messages: [{ role: "user", content: "Change subtraction to addition." }],
    complete: async () => {
      calls += 1;
      if (calls === 1) {
        return { content: JSON.stringify({ tool: "workspace_list", input: {} }), usage: null };
      }
      if (calls === 2) {
        return {
          content: JSON.stringify({ tool: "workspace_read", input: { path: "src/math.js" } }),
          usage: null
        };
      }
      if (calls === 3) {
        return {
          content: JSON.stringify({
            tool: "workspace_write",
            input: { path: "src/math.js", content: "module.exports = (a, b) => a + b;" }
          }),
          usage: null
        };
      }
      return { content: JSON.stringify({ final: "File updated." }), usage: null };
    }
  });

  assert.equal(result.content, "File updated.");
  assert.deepEqual(result.agent.workspace.changed, ["src/math.js"]);
  assert.equal(result.agent.workspace.files["src/math.js"], "module.exports = (a, b) => a + b;");
  assert.deepEqual(result.agent.toolCalls.map((call) => call.tool), [
    "workspace_list", "workspace_read", "workspace_write"
  ]);
  assert.equal(result.agent.verification.status, "not_available");
});

test("agent executes JavaScript through the injected isolated runner", async () => {
  let calls = 0;
  const result = await runAgent({
    requiredTools: ["code_execute"],
    executeCode: async (input) => {
      assert.deepEqual(input, { language: "javascript", code: "console.log(42)" });
      return { stdout: "42\\n", stderr: "", exitCode: 0, timedOut: false, durationMs: 4 };
    },
    messages: [{ role: "user", content: "Run this code." }],
    complete: async () => {
      calls += 1;
      if (calls === 1) {
        return {
          content: JSON.stringify({
            tool: "code_execute",
            input: { language: "javascript", code: "console.log(42)" }
          }),
          usage: null
        };
      }
      return { content: JSON.stringify({ final: "Output: 42" }), usage: null };
    }
  });
  assert.equal(result.content, "Output: 42");
  assert.equal(result.agent.toolCalls[0].tool, "code_execute");
  assert.equal(result.agent.toolCalls[0].result.exitCode, 0);
});

test("agent fails closed when the isolated runner is not injected", async () => {
  await assert.rejects(
    runAgent({
      requiredTools: ["code_execute"],
      messages: [{ role: "user", content: "Run code." }],
      complete: async () => ({
        content: JSON.stringify({
          tool: "code_execute",
          input: { language: "javascript", code: "1 + 1" }
        }),
        usage: null
      })
    }),
    /not configured/
  );
});


test("agent executes workspace tests using the complete virtual file set", async () => {
  let calls = 0;
  const workspace = require("../src/workspace").createWorkspace({
    "src/math.js": "module.exports = (a, b) => a + b;",
    "test/math.test.js": "const test = require('node:test'); const assert = require('node:assert/strict'); const add = require('../src/math'); test('adds', () => assert.equal(add(2, 3), 5));"
  });
  const result = await runAgent({
    workspace,
    requiredTools: ["workspace_execute"],
    executeCode: async (input) => {
      assert.equal(input.entrypoint, "test/math.test.js");
      assert.equal(input.mode, "test");
      assert.equal(input.files["src/math.js"], "module.exports = (a, b) => a + b;");
      return { stdout: "tests 1\\npass 1\\n", stderr: "", exitCode: 0, timedOut: false, durationMs: 35 };
    },
    messages: [{ role: "user", content: "Run the workspace tests." }],
    complete: async () => {
      calls += 1;
      if (calls === 1) {
        return { content: JSON.stringify({ tool: "workspace_list", input: {} }), usage: null };
      }
      if (calls === 2) {
        return {
          content: JSON.stringify({
            tool: "workspace_execute",
            input: { entrypoint: "test/math.test.js", mode: "test" }
          }),
          usage: null
        };
      }
      return { content: JSON.stringify({ final: "Tests passed." }), usage: null };
    }
  });
  assert.equal(result.content, "Tests passed.");
  assert.equal(result.agent.toolCalls[0].tool, "workspace_list");
  assert.equal(result.agent.toolCalls[1].tool, "workspace_execute");
  assert.equal(result.agent.toolCalls[1].result.exitCode, 0);
});

test("agent corrects a missing workspace execution entrypoint", async () => {
  const workspace = require("../src/workspace").createWorkspace({ "src/index.js": "console.log(1)" });
  let calls = 0;
  const result = await runAgent({
    workspace,
    requiredTools: ["workspace_execute"],
    executeCode: async (input) => {
      assert.equal(input.entrypoint, "src/index.js");
      assert.equal(input.mode, "script");
      return { stdout: "1\\n", stderr: "", exitCode: 0, timedOut: false, durationMs: 5 };
    },
    messages: [{ role: "user", content: "Run the workspace." }],
    complete: async (messages) => {
      calls += 1;
      if (calls === 1) {
        return { content: JSON.stringify({ tool: "workspace_list", input: {} }), usage: null };
      }
      if (calls === 2) {
        return {
          content: JSON.stringify({
            tool: "workspace_execute",
            input: { entrypoint: "test/missing.test.js", mode: "test" }
          }),
          usage: null
        };
      }
      if (calls === 3) {
        assert.match(messages.at(-1).content, /entrypoint was not found/);
        return {
          content: JSON.stringify({
            tool: "workspace_execute",
            input: { entrypoint: "src/index.js", mode: "script" }
          }),
          usage: null
        };
      }
      return { content: JSON.stringify({ final: "Workspace ran." }), usage: null };
    }
  });

  assert.equal(result.content, "Workspace ran.");
  assert.equal(result.agent.toolCalls.length, 3);
  assert.deepEqual(result.agent.toolCalls[1].error, {
    statusCode: 404,
    message: "Workspace execution entrypoint was not found."
  });
  assert.equal(result.agent.toolCalls[2].result.exitCode, 0);
});

test("workspace writes require inventory and reading an existing file", async () => {
  let calls = 0;
  const workspace = require("../src/workspace").createWorkspace({
    "src/value.js": "module.exports = 1;"
  });
  const result = await runAgent({
    workspace,
    requiredTools: ["workspace_list", "workspace_read", "workspace_write"],
    messages: [{ role: "user", content: "Update src/value.js." }],
    complete: async (messages) => {
      calls += 1;
      if (calls === 1) {
        return {
          content: JSON.stringify({
            tool: "workspace_write",
            input: { path: "src/value.js", content: "module.exports = 2;" }
          }),
          usage: null
        };
      }
      if (calls === 2) {
        assert.match(messages.at(-1).content, /workspace_list/);
        return { content: JSON.stringify({ tool: "workspace_list", input: {} }), usage: null };
      }
      if (calls === 3) {
        return {
          content: JSON.stringify({
            tool: "workspace_write",
            input: { path: "src/value.js", content: "module.exports = 2;" }
          }),
          usage: null
        };
      }
      if (calls === 4) {
        assert.match(messages.at(-1).content, /workspace_read/);
        return {
          content: JSON.stringify({ tool: "workspace_read", input: { path: "src/value.js" } }),
          usage: null
        };
      }
      if (calls === 5) {
        return {
          content: JSON.stringify({
            tool: "workspace_write",
            input: { path: "src/value.js", content: "module.exports = 2;" }
          }),
          usage: null
        };
      }
      return { content: JSON.stringify({ final: "Updated." }), usage: null };
    }
  });

  assert.equal(result.content, "Updated.");
  assert.deepEqual(result.agent.toolCalls.map((call) => call.tool), [
    "workspace_write", "workspace_list", "workspace_write", "workspace_read", "workspace_write"
  ]);
  assert.deepEqual(result.agent.toolCalls[0].error, {
    statusCode: 409,
    message: "Call workspace_list before using workspace tools."
  });
  assert.deepEqual(result.agent.toolCalls[2].error, {
    statusCode: 409,
    message: "Read the existing workspace file with workspace_read before overwriting it."
  });
  assert.equal(result.agent.workspace.files["src/value.js"], "module.exports = 2;");
});

test("JavaScript edits cannot be finalized until a post-edit test run succeeds", async () => {
  let completionCalls = 0;
  let executionCalls = 0;
  const workspace = require("../src/workspace").createWorkspace({
    "src/math.js": "module.exports = (a, b) => a - b;",
    "test/math.test.js": "const test = require('node:test');"
  });
  const result = await runAgent({
    workspace,
    requiredTools: ["workspace_list", "workspace_read", "workspace_write"],
    executeCode: async (input) => {
      assert.equal(input.entrypoint, "test/math.test.js");
      assert.equal(input.mode, "test");
      assert.equal(input.files["src/math.js"], "module.exports = (a, b) => a + b;");
      executionCalls += 1;
      if (executionCalls === 1) {
        return { stdout: "1 failing test", stderr: "", exitCode: 1, timedOut: false, durationMs: 8 };
      }
      return { stdout: "1 passing test", stderr: "", exitCode: 0, timedOut: false, durationMs: 8 };
    },
    messages: [{ role: "user", content: "Fix math.js and verify it." }],
    complete: async (messages) => {
      completionCalls += 1;
      if (completionCalls === 1) {
        return { content: JSON.stringify({ tool: "workspace_list", input: {} }), usage: null };
      }
      if (completionCalls === 2) {
        return {
          content: JSON.stringify({ tool: "workspace_read", input: { path: "src/math.js" } }),
          usage: null
        };
      }
      if (completionCalls === 3) {
        return {
          content: JSON.stringify({
            tool: "workspace_write",
            input: { path: "src/math.js", content: "module.exports = (a, b) => a + b;" }
          }),
          usage: null
        };
      }
      if (completionCalls === 5 || completionCalls === 7) {
        assert.match(messages.at(-1).content, /Available test entrypoints/);
        return {
          content: JSON.stringify({
            tool: "workspace_execute",
            input: { entrypoint: "test/math.test.js", mode: "test" }
          }),
          usage: null
        };
      }
      return { content: JSON.stringify({ final: "The change is complete." }), usage: null };
    }
  });

  assert.equal(result.content, "The change is complete.");
  assert.equal(result.agent.steps, 8);
  assert.equal(result.agent.verification.status, "passed");
  assert.deepEqual(result.agent.verification.testEntrypoints, ["test/math.test.js"]);
  assert.equal(result.agent.verification.codeMutationVersion, 1);
  assert.equal(result.agent.verification.verifiedMutationVersion, 1);
  assert.deepEqual(result.agent.toolCalls.map((call) => call.tool), [
    "workspace_list", "workspace_read", "workspace_write", "workspace_execute", "workspace_execute"
  ]);
  assert.equal(executionCalls, 2);
});

test("agent rejects maxSteps above the configured safe limit", async () => {
  await assert.rejects(
    runAgent({
      messages: [{ role: "user", content: "Answer." }],
      maxSteps: 13,
      complete: async () => ({ content: JSON.stringify({ final: "done" }), usage: null })
    }),
    /between 1 and 12/
  );
});


test("agent recovers Groq failed_generation and executes the recovered workspace tool", async () => {
  const workspace = require("../src/workspace").createWorkspace({
    "src/retry.js": "module.exports = {}; "
  });
  let calls = 0;
  const result = await runAgent({
    workspace,
    requiredTools: ["workspace_list"],
    messages: [{ role: "user", content: "Inspect workspace." }],
    complete: async () => {
      calls += 1;
      if (calls === 1) {
        const error = new Error("Provider request failed with HTTP 400.");
        error.provider = "groq";
        error.providerModel = "openai/gpt-oss-120b";
        error.providerError = { code: "tool_use_failed" };
        error.failedGeneration = JSON.stringify({
          tool: "workspace_list",
          input: {}
        });
        throw error;
      }
      return {
        content: JSON.stringify({ final: "Workspace inspected." }),
        usage: null,
        provider: "groq",
        providerModel: "openai/gpt-oss-120b"
      };
    }
  });

  assert.equal(result.content, "Workspace inspected.");
  assert.deepEqual(result.agent.toolCalls.map((call) => call.tool), ["workspace_list"]);
  assert.deepEqual(result.agent.workspace.changed, []);
  assert.equal(calls, 2);
});

test("agent does not recover malformed or non-tool Groq failed_generation", async () => {
  const error = new Error("Provider request failed.");
  error.providerError = { code: "tool_use_failed" };
  error.failedGeneration = JSON.stringify({ final: "skip required tools" });

  await assert.rejects(
    runAgent({
      requiredTools: ["workspace_list"],
      workspace: require("../src/workspace").createWorkspace({}),
      messages: [{ role: "user", content: "Inspect workspace." }],
      complete: async () => { throw error; }
    }),
    (caught) => caught === error
  );
});
