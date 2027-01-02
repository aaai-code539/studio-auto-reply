const test = require("node:test");
const assert = require("node:assert/strict");
const { completeWithFallback, buildProviderRequestBody } = require("../src/providers");

test("provider 400 keeps safe diagnostics, redacts secrets, and does not retry", async (t) => {
  let calls = 0;
  let sentBody;
  t.mock.method(globalThis, "fetch", async (_url, options) => {
    calls += 1;
    sentBody = JSON.parse(options.body);
    return new Response(JSON.stringify({
      error: {
        type: "invalid_request_error",
        code: "model_not_found",
        param: "model",
        message: "Invalid request for gsk_test_secret_123456789 and prompt user-private-prompt"
      }
    }), {
      status: 400,
      headers: { "content-type": "application/json" }
    });
  });

  let caughtError;
  try {
    await completeWithFallback([
      {
        name: "groq",
        model: "openai/gpt-oss-120b",
        endpoint: "https://provider.example/v1/chat/completions",
        apiKey: "gsk_test_secret_123456789"
      },
      {
        name: "openrouter",
        model: "test/fallback",
        endpoint: "https://fallback.example/v1/chat/completions",
        apiKey: "fallback-secret"
      }
    ], {
      messages: [{ role: "user", content: "user-private-prompt" }],
      agent: true
    }, 1000);
  } catch (error) {
    caughtError = error;
  }

  assert.ok(caughtError instanceof Error);
  assert.equal(caughtError.statusCode, 400);
  assert.equal(caughtError.retryable, false);
  assert.equal(caughtError.provider, "groq");
  assert.equal(caughtError.providerModel, "openai/gpt-oss-120b");
  assert.equal(caughtError.providerStatus, 400);
  assert.deepEqual(caughtError.providerError, {
    type: "invalid_request_error",
    code: "model_not_found",
    param: "model",
    message: "Invalid request for [REDACTED] and prompt [REDACTED]"
  });
  assert.equal(JSON.stringify(caughtError.providerError).includes("gsk_test_secret_123456789"), false);
  assert.equal(JSON.stringify(caughtError.providerError).includes("user-private-prompt"), false);
  assert.equal(calls, 1);
  assert.equal(Object.hasOwn(sentBody, "agent"), false);
  assert.equal(Object.hasOwn(sentBody, "required_tools"), false);
});

test("empty assistant content retries the next provider and accepts text content parts", async (t) => {
  let calls = 0;
  t.mock.method(globalThis, "fetch", async (url) => {
    calls += 1;
    if (String(url).includes("provider.example")) {
      return new Response(JSON.stringify({
        choices: [{
          message: {
            role: "assistant",
            content: null,
            reasoning: "private reasoning must not be logged"
          },
          finish_reason: "length"
        }]
      }), {
        status: 200,
        headers: { "content-type": "application/json" }
      });
    }
    return new Response(JSON.stringify({
      choices: [{
        message: {
          role: "assistant",
          content: [{ type: "text", text: "fallback answer" }]
        },
        finish_reason: "stop"
      }],
      usage: { prompt_tokens: 8, completion_tokens: 3, total_tokens: 11 }
    }), {
      status: 200,
      headers: { "content-type": "application/json" }
    });
  });

  const result = await completeWithFallback([
    {
      name: "groq",
      model: "openai/gpt-oss-120b",
      endpoint: "https://provider.example/v1/chat/completions",
      apiKey: "groq-secret"
    },
    {
      name: "openrouter",
      model: "test/fallback",
      endpoint: "https://fallback.example/v1/chat/completions",
      apiKey: "router-secret"
    }
  ], {
    messages: [{ role: "user", content: "Calculate 2 times 3." }]
  }, 1000);

  assert.equal(result.content, "fallback answer");
  assert.equal(result.provider, "openrouter");
  assert.equal(result.finishReason, "stop");
  assert.equal(calls, 2);
});

test("empty assistant response records only safe response-shape metadata", async (t) => {
  t.mock.method(globalThis, "fetch", async () => new Response(JSON.stringify({
    choices: [{
      message: {
        role: "assistant",
        content: null,
        reasoning: "private reasoning must not be logged",
        tool_calls: []
      },
      finish_reason: "length"
    }]
  }), {
    status: 200,
    headers: { "content-type": "application/json" }
  }));

  let caughtError;
  try {
    await completeWithFallback([{
      name: "groq",
      model: "openai/gpt-oss-120b",
      endpoint: "https://provider.example/v1/chat/completions",
      apiKey: "groq-secret"
    }], {
      messages: [{ role: "user", content: "Private prompt text." }]
    }, 1000);
  } catch (error) {
    caughtError = error;
  }

  assert.ok(caughtError instanceof Error);
  assert.equal(caughtError.retryable, true);
  assert.equal(caughtError.provider, "groq");
  assert.equal(caughtError.providerModel, "openai/gpt-oss-120b");
  assert.equal(caughtError.providerStatus, 200);
  assert.equal(caughtError.providerResponse.finishReason, "length");
  assert.equal(caughtError.providerResponse.reasoningPresent, true);
  assert.equal(caughtError.providerResponse.toolCallCount, 0);
  assert.equal(
    JSON.stringify(caughtError.providerResponse).includes("private reasoning"),
    false
  );
});


test("agent requests use JSON mode and hide GPT-OSS reasoning", async (t) => {
  let sentBody;
  t.mock.method(globalThis, "fetch", async (_url, options) => {
    sentBody = JSON.parse(options.body);
    return new Response(JSON.stringify({
      choices: [{
        message: {
          role: "assistant",
          content: JSON.stringify({ final: "42" })
        },
        finish_reason: "stop"
      }],
      usage: { prompt_tokens: 9, completion_tokens: 2, total_tokens: 11 }
    }), {
      status: 200,
      headers: { "content-type": "application/json" }
    });
  });

  await completeWithFallback([{
    name: "groq",
    model: "openai/gpt-oss-120b",
    endpoint: "https://provider.example/v1/chat/completions",
    apiKey: "groq-secret"
  }], {
    agent: true,
    required_tools: ["calculator"],
    max_tokens: 2048,
    messages: [{ role: "user", content: "Calculate 6 times 7." }]
  }, 1000);

  assert.deepEqual(sentBody.response_format, { type: "json_object" });
  assert.equal(sentBody.include_reasoning, false);
  assert.equal(sentBody.reasoning_effort, "medium");
  assert.equal(Object.hasOwn(sentBody, "reasoning_format"), false);
  assert.equal(sentBody.max_completion_tokens, 2048);
  assert.equal(Object.hasOwn(sentBody, "max_tokens"), false);
  assert.equal(Object.hasOwn(sentBody, "agent"), false);
});

test("agent OpenRouter fallback requests JSON without Groq-only parameters", async (t) => {
  let sentBody;
  t.mock.method(globalThis, "fetch", async (_url, options) => {
    sentBody = JSON.parse(options.body);
    return new Response(JSON.stringify({
      choices: [{
        message: {
          role: "assistant",
          content: JSON.stringify({ final: "42" })
        },
        finish_reason: "stop"
      }]
    }), {
      status: 200,
      headers: { "content-type": "application/json" }
    });
  });

  await completeWithFallback([{
    name: "openrouter",
    model: "openrouter/free",
    endpoint: "https://fallback.example/v1/chat/completions",
    apiKey: "router-secret"
  }], {
    agent: true,
    max_tokens: 4096,
    messages: [{ role: "user", content: "Calculate 6 times 7." }]
  }, 1000);

  assert.deepEqual(sentBody.response_format, { type: "json_object" });
  assert.equal(Object.hasOwn(sentBody, "reasoning_format"), false);
  assert.equal(Object.hasOwn(sentBody, "reasoning_effort"), false);
  assert.equal(sentBody.model, "openrouter/free");
});


test("Groq JSON generation validation failure falls back to the next provider", async (t) => {
  const calls = [];
  t.mock.method(globalThis, "fetch", async (url) => {
    calls.push(String(url));
    if (String(url).includes("provider.example")) {
      return new Response(JSON.stringify({
        error: {
          type: "invalid_request_error",
          code: "json_validate_failed",
          message: "Failed to validate JSON."
        }
      }), {
        status: 400,
        headers: { "content-type": "application/json" }
      });
    }
    return new Response(JSON.stringify({
      choices: [{
        message: { role: "assistant", content: JSON.stringify({ final: "83,810,205" }) },
        finish_reason: "stop"
      }]
    }), {
      status: 200,
      headers: { "content-type": "application/json" }
    });
  });

  const result = await completeWithFallback([
    {
      name: "groq",
      model: "openai/gpt-oss-120b",
      endpoint: "https://provider.example/v1/chat/completions",
      apiKey: "groq-secret"
    },
    {
      name: "openrouter",
      model: "openrouter/free",
      endpoint: "https://fallback.example/v1/chat/completions",
      apiKey: "router-secret"
    }
  ], {
    agent: true,
    messages: [{ role: "user", content: "Use the calculator." }]
  }, 1000);

  assert.equal(result.provider, "openrouter");
  assert.equal(result.content, JSON.stringify({ final: "83,810,205" }));
  assert.equal(calls.length, 2);
});


test("Groq tool-use parsing failure falls back to the next provider", async (t) => {
  const calls = [];
  t.mock.method(globalThis, "fetch", async (url) => {
    calls.push(String(url));
    if (String(url).includes("provider.example")) {
      return new Response(JSON.stringify({
        error: {
          type: "invalid_request_error",
          code: "tool_use_failed",
          message: "Tool choice is none, but model called a tool"
        }
      }), {
        status: 400,
        headers: { "content-type": "application/json" }
      });
    }
    return new Response(JSON.stringify({
      choices: [{
        message: { role: "assistant", content: JSON.stringify({ tool: "code_analysis", input: { code: "eval(userInput)" } }) },
        finish_reason: "stop"
      }]
    }), {
      status: 200,
      headers: { "content-type": "application/json" }
    });
  });

  const result = await completeWithFallback([
    {
      name: "groq",
      model: "openai/gpt-oss-120b",
      endpoint: "https://provider.example/v1/chat/completions",
      apiKey: "groq-secret"
    },
    {
      name: "openrouter",
      model: "openrouter/free",
      endpoint: "https://fallback.example/v1/chat/completions",
      apiKey: "router-secret"
    }
  ], {
    agent: true,
    messages: [{ role: "user", content: "Analyze eval(userInput)." }]
  }, 1000);

  assert.equal(result.provider, "openrouter");
  assert.equal(JSON.parse(result.content).tool, "code_analysis");
  assert.equal(calls.length, 2);
});


test("Groq tool-use failure preserves failed_generation for agent recovery", async (t) => {
  const failedGeneration = JSON.stringify({
    tool: "workspace_list",
    input: {}
  });
  t.mock.method(globalThis, "fetch", async () => new Response(JSON.stringify({
    error: {
      type: "invalid_request_error",
      code: "tool_use_failed",
      message: "Tool choice is none, but model called a tool"
    },
    failed_generation: failedGeneration
  }), {
    status: 400,
    headers: { "content-type": "application/json" }
  }));

  let caughtError;
  try {
    await completeWithFallback([{
      name: "groq",
      model: "openai/gpt-oss-120b",
      endpoint: "https://provider.example/v1/chat/completions",
      apiKey: "groq-secret"
    }], {
      agent: true,
      messages: [{ role: "user", content: "List workspace files." }]
    }, 1000);
  } catch (error) {
    caughtError = error;
  }

  assert.ok(caughtError instanceof Error);
  assert.equal(caughtError.providerError.code, "tool_use_failed");
  assert.equal(caughtError.failedGeneration, failedGeneration);
  assert.equal(JSON.stringify(caughtError.providerError).includes(failedGeneration), false);
});


test("Nexus-99 uses high GPT-OSS reasoning effort without exposing reasoning", () => {
  const body = buildProviderRequestBody({
    name: "groq",
    model: "openai/gpt-oss-120b",
    reasoningEffort: "high"
  }, {
    model: "studio-nexus-99",
    task_mode: "coding",
    messages: [{ role: "user", content: "Refute the claim." }],
    max_tokens: 6000
  });

  assert.equal(body.reasoning_effort, "high");
  assert.equal(body.include_reasoning, false);
  assert.equal(body.max_completion_tokens, 6000);
  assert.equal(Object.hasOwn(body, "max_tokens"), false);
  assert.equal(Object.hasOwn(body, "reasoning_format"), false);
  assert.equal(Object.hasOwn(body, "response_format"), false);
  assert.equal(Object.hasOwn(body, "task_mode"), false);
});

test("GPT-OSS agent requests keep JSON mode and use supported reasoning fields", () => {
  const body = buildProviderRequestBody({
    name: "groq",
    model: "openai/gpt-oss-120b",
    reasoningEffort: "high"
  }, {
    model: "studio-nexus-99",
    agent: true,
    required_tools: ["calculator"],
    max_tokens: 2048,
    messages: [{ role: "user", content: "Calculate 6 times 7." }]
  });

  assert.deepEqual(body.response_format, { type: "json_object" });
  assert.equal(body.include_reasoning, false);
  assert.equal(body.reasoning_effort, "high");
  assert.equal(body.max_completion_tokens, 2048);
  assert.equal(Object.hasOwn(body, "reasoning_format"), false);
  assert.equal(Object.hasOwn(body, "agent"), false);
  assert.equal(Object.hasOwn(body, "required_tools"), false);
});
