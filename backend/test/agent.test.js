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
