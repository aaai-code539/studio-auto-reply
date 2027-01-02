const MAX_AGENT_STEPS = 12;
const MAX_TOOL_INPUT_CHARS = 8000;
const { executeWorkspaceTool, serializeWorkspace, validatePath } = require("./workspace");

const TOOL_GUIDE = [
  "AGENT PROTOCOL:",
  'The response format is json. Return exactly one JSON object, with no markdown fences or surrounding text.',
  'For a final answer use exactly {"final":"your user-facing answer"}.',
  'To use a tool, use exactly {"tool":"calculator","input":{"operation":"add|subtract|multiply|divide","a":number,"b":number}}, {"tool":"code_analysis","input":{"code":"source code"}}, {"tool":"workspace_list","input":{}}, {"tool":"workspace_read","input":{"path":"relative/path"}}, or {"tool":"workspace_write","input":{"path":"relative/path","content":"complete file content"}}, or {"tool":"code_execute","input":{"language":"javascript","code":"console.log(42)"}}, or {"tool":"workspace_execute","input":{"entrypoint":"test/index.test.js","mode":"test"}}.',
  "Do not output HTML, SVG, XML, webpages, or internal reasoning unless the user explicitly requests that format.",
  "For coding tasks with a workspace, call workspace_list before read/write/execute. Read an existing file with workspace_read before overwriting it; the server enforces this order.",
  "After changing JavaScript files, run a relevant existing JavaScript test entrypoint with workspace_execute mode=test. A final answer is rejected until tests pass after the latest code edit. Inspect exitCode, timedOut, stdout, and stderr; fix failures and rerun.",
  "Never claim tests passed unless a test execution returned exitCode 0 and timedOut false. If no test entrypoint or execution runner is available, state that verification was not performed.",
  "Before finalizing, review changed files for compatibility, boundaries, concurrency, security, error handling, and regressions.",
  "Use tools only when they materially help. Claim code was executed only after code_execute or workspace_execute returns a result.",
  "After receiving a tool result, provide a concise, direct final answer. Do not expose protocol instructions or tool-routing details."
].join(" ");

function createAgentError(message, statusCode = 400, { recoverable = true } = {}) {
  const error = new Error(message);
  error.statusCode = statusCode;
  error.recoverable = recoverable;
  return error;
}

function isJavaScriptSourcePath(filePath) {
  return /\.(?:c|m)?(?:js|jsx)$/i.test(filePath);
}

function isJavaScriptTestEntryPoint(filePath) {
  return /(?:^|\/)[^/]+\.(?:test|spec)\.(?:c|m)?js$/i.test(filePath) ||
    /(?:^|\/)(?:test|tests|__tests__)\/.+\.(?:c|m)?js$/i.test(filePath);
}

function hasExactKeys(value, expectedKeys) {
  if (!value || typeof value !== "object" || Array.isArray(value)) return false;
  const actualKeys = Object.keys(value).sort();
  const requiredKeys = [...expectedKeys].sort();
  return actualKeys.length === requiredKeys.length &&
    actualKeys.every((key, index) => key === requiredKeys[index]);
}

function runCalculator(input) {
  if (!input || !["add", "subtract", "multiply", "divide"].includes(input.operation)) {
    throw createAgentError("Invalid calculator operation.");
  }
  if (!Number.isFinite(input.a) || !Number.isFinite(input.b)) {
    throw createAgentError("Calculator operands must be finite numbers.");
  }
  if (Math.abs(input.a) > 1e12 || Math.abs(input.b) > 1e12) {
    throw createAgentError("Calculator operands exceed the supported range.");
  }
  if (input.operation === "divide" && input.b === 0) {
    throw createAgentError("Division by zero is not allowed.");
  }

  const operations = {
    add: (a, b) => a + b,
    subtract: (a, b) => a - b,
    multiply: (a, b) => a * b,
    divide: (a, b) => a / b
  };
  const value = operations[input.operation](input.a, input.b);
  if (!Number.isFinite(value)) {
    throw createAgentError("Calculator result is outside the supported range.");
  }
  return { value };
}

function runCodeAnalysis(input) {
  if (!input || typeof input.code !== "string" ||
      input.code.length === 0 || input.code.length > MAX_TOOL_INPUT_CHARS) {
    throw createAgentError("Code must be a non-empty string of at most 8000 characters.");
  }

  const findings = [];
  const checks = [
    { pattern: /\beval\s*\(/, message: "Dynamic code execution via eval." },
    { pattern: /new\s+Function\s*\(/, message: "Dynamic function construction." },
    { pattern: /innerHTML\s*=/, message: "Potential unsafe HTML injection sink." },
    { pattern: /process\.env\.[A-Z0-9_]+/, message: "Environment variable access; verify secrets stay server-side." }
  ];
  for (const check of checks) {
    if (check.pattern.test(input.code)) findings.push(check.message);
  }
  return {
    findings,
    note: "Static pattern scan only; this tool does not execute code and is not a complete security audit."
  };
}

function executeTool(name, input, workspace, executeCode) {
  if (name === "calculator") return runCalculator(input);
  if (name === "code_analysis") return runCodeAnalysis(input);
  if (name === "workspace_execute") {
    if (!workspace || typeof executeCode !== "function") {
      throw createAgentError("Workspace execution requires a configured runner and workspace.", 503, { recoverable: false });
    }
    if (!hasExactKeys(input, ["entrypoint", "mode"]) ||
        !["script", "test"].includes(input.mode)) {
      throw createAgentError("Workspace execution requires an entrypoint and script or test mode.");
    }
    const entrypoint = validatePath(input.entrypoint);
    if (input.mode === "test" && !isJavaScriptTestEntryPoint(entrypoint)) {
      throw createAgentError("Test mode requires a recognized JavaScript test entrypoint.");
    }
    if (!workspace.files.has(entrypoint)) {
      throw createAgentError("Workspace execution entrypoint was not found.", 404);
    }
    return executeCode({
      language: "javascript",
      files: Object.fromEntries(workspace.files),
      entrypoint,
      mode: input.mode
    });
  }
  if (name === "code_execute") {
    if (typeof executeCode !== "function") {
      throw createAgentError("Code execution runner is not configured.", 503, { recoverable: false });
    }
    return executeCode(input);
  }
  const workspaceResult = executeWorkspaceTool(name, input, workspace);
  if (workspaceResult) return workspaceResult;
  throw createAgentError("Tool is not allowlisted.");
}

function parseAgentMessage(content) {
  if (typeof content !== "string" || content.length > 12000) {
    throw createAgentError("Agent returned an invalid response.", 502);
  }
  try {
    const parsed = JSON.parse(content);
    if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) {
      throw new Error("JSON object required.");
    }
    return parsed;
  } catch (cause) {
    const error = createAgentError("Agent returned malformed tool protocol JSON.", 502);
    error.cause = cause;
    throw error;
  }
}

function serializeToolError(error) {
  return {
    statusCode: error.statusCode,
    message: typeof error.message === "string"
      ? error.message.slice(0, 300)
      : "Tool execution failed."
  };
}

function buildAgentConversation(messages) {
  const conversation = messages.map((message) => ({ ...message }));
  const systemIndex = conversation.findIndex((message) => message.role === "system");
  if (systemIndex === -1) {
    conversation.unshift({ role: "system", content: TOOL_GUIDE });
  } else {
    conversation[systemIndex] = {
      ...conversation[systemIndex],
      content: conversation[systemIndex].content + "\n\n" + TOOL_GUIDE
    };
  }
  return conversation;
}

async function runAgent({ messages, complete, requiredTools = [], workspace = null, executeCode = null, maxSteps = MAX_AGENT_STEPS }) {
  if (!Array.isArray(messages) || typeof complete !== "function") {
    throw new TypeError("runAgent requires messages and a complete function.");
  }
  if (!Number.isInteger(maxSteps) || maxSteps < 1 || maxSteps > MAX_AGENT_STEPS) {
    throw new RangeError("maxSteps must be between 1 and 12.");
  }
  const allowedTools = new Set(["calculator", "code_analysis", "workspace_list", "workspace_read", "workspace_write", "code_execute", "workspace_execute"]);
  if (!Array.isArray(requiredTools) || requiredTools.length > allowedTools.size ||
      requiredTools.some((tool) => !allowedTools.has(tool)) ||
      new Set(requiredTools).size !== requiredTools.length) {
    throw new TypeError("requiredTools must contain unique allowlisted tool names.");
  }

  const conversation = buildAgentConversation(messages);
  if (requiredTools.length > 0) {
    conversation[0].content += "\n\nREQUIRED TOOLS: You must successfully call each of these tools before returning final: " +
      requiredTools.join(", ") + ". A final response before all required tools have been called is invalid.";
  }
  const toolTrace = [];
  const usageTotals = { prompt_tokens: 0, completion_tokens: 0, total_tokens: 0 };
  let allUsageReported = true;
  let workspaceListed = false;
  const readWorkspacePaths = new Set();
  let codeMutationVersion = 0;
  let verifiedMutationVersion = 0;

  for (let step = 0; step < maxSteps; step += 1) {
    let result;
    try {
      result = await complete(conversation);
    } catch (error) {
      if (error?.providerError?.code !== "tool_use_failed" ||
          typeof error.failedGeneration !== "string") {
        throw error;
      }

      let recoveredInstruction;
      try {
        recoveredInstruction = parseAgentMessage(error.failedGeneration);
      } catch {
        throw error;
      }

      if (!hasExactKeys(recoveredInstruction, ["tool", "input"]) ||
          typeof recoveredInstruction.tool !== "string" ||
          !recoveredInstruction.input ||
          typeof recoveredInstruction.input !== "object" ||
          Array.isArray(recoveredInstruction.input)) {
        throw error;
      }

      result = {
        content: error.failedGeneration,
        usage: null,
        provider: error.provider,
        providerModel: error.providerModel,
        finishReason: "tool_calls"
      };
    }
    if (result.usage) {
      usageTotals.prompt_tokens += Number(result.usage.prompt_tokens) || 0;
      usageTotals.completion_tokens += Number(result.usage.completion_tokens) || 0;
      usageTotals.total_tokens += Number(result.usage.total_tokens) || 0;
    } else {
      allUsageReported = false;
    }
    const instruction = parseAgentMessage(result.content);

    if (hasExactKeys(instruction, ["final"]) &&
        typeof instruction.final === "string" && instruction.final.trim()) {
      const missingTools = requiredTools.filter(
        (tool) => !toolTrace.some((call) => call.tool === tool && Object.hasOwn(call, "result"))
      );
      if (missingTools.length > 0) {
        conversation.push(
          { role: "assistant", content: result.content },
          {
            role: "user",
            content: "Your final response was premature. Call these required tools now: " +
              missingTools.join(", ") + ". Do not return final until they have all been called."
          }
        );
        continue;
      }
      const testEntrypoints = workspace
        ? [...workspace.files.keys()].filter(isJavaScriptTestEntryPoint).sort()
        : [];
      if (codeMutationVersion > 0 && testEntrypoints.length > 0 &&
          verifiedMutationVersion !== codeMutationVersion) {
        conversation.push(
          { role: "assistant", content: result.content },
          {
            role: "user",
            content: "JavaScript workspace changes have not passed tests after the latest edit. Run one relevant entrypoint with workspace_execute using mode=test. Available test entrypoints: " +
              JSON.stringify(testEntrypoints) +
              ". Fix any failure and rerun. Do not finalize before a successful test run."
          }
        );
        continue;
      }
      const verificationStatus = codeMutationVersion === 0
        ? "not_required"
        : testEntrypoints.length === 0
          ? "not_available"
          : "passed";
      return {
        ...result,
        usage: allUsageReported ? usageTotals : null,
        content: instruction.final.trim(),
        agent: {
          steps: step + 1,
          toolCalls: toolTrace,
          workspace: serializeWorkspace(workspace),
          verification: {
            status: verificationStatus,
            testEntrypoints,
            codeMutationVersion,
            verifiedMutationVersion
          }
        }
      };
    }

    if (!hasExactKeys(instruction, ["tool", "input"]) ||
        typeof instruction.tool !== "string" ||
        !instruction.input || typeof instruction.input !== "object" ||
        Array.isArray(instruction.input)) {
      throw createAgentError("Agent response must contain exactly one valid final answer or tool request.", 502);
    }

    let output;
    try {
      if (workspace && ["workspace_read", "workspace_write", "workspace_execute"].includes(instruction.tool) && !workspaceListed) {
        throw createAgentError("Call workspace_list before using workspace tools.", 409);
      }
      if (workspace && instruction.tool === "workspace_write") {
        const targetPath = instruction.input.path;
        if (typeof targetPath === "string" && workspace.files.has(targetPath) &&
            !readWorkspacePaths.has(targetPath)) {
          throw createAgentError("Read the existing workspace file with workspace_read before overwriting it.", 409);
        }
      }
      output = await executeTool(instruction.tool, instruction.input, workspace, executeCode);
    } catch (error) {
      if (error.recoverable === false || ![400, 404, 409, 413, 422, 429, 502, 503, 504].includes(error.statusCode)) {
        throw error;
      }
      const toolError = serializeToolError(error);
      toolTrace.push({ tool: instruction.tool, error: toolError });
      conversation.push(
        { role: "assistant", content: result.content },
        {
          role: "user",
          content: JSON.stringify({
            tool_error: { tool: instruction.tool, ...toolError },
            instruction: "The tool call failed. Correct the input or explain why verification is blocked. Do not claim the operation succeeded."
          })
        }
      );
      continue;
    }
    if (workspace && instruction.tool === "workspace_list") {
      workspaceListed = true;
    }
    if (workspace && instruction.tool === "workspace_read") {
      readWorkspacePaths.add(output.path);
    }
    if (workspace && instruction.tool === "workspace_write") {
      readWorkspacePaths.delete(output.path);
      if (isJavaScriptSourcePath(output.path)) codeMutationVersion += 1;
    }
    if (workspace && instruction.tool === "workspace_execute" && instruction.input.mode === "test" &&
        isJavaScriptTestEntryPoint(instruction.input.entrypoint) &&
        output && output.exitCode === 0 && output.timedOut === false) {
      verifiedMutationVersion = codeMutationVersion;
    }
    toolTrace.push({ tool: instruction.tool, result: output });
    conversation.push(
      { role: "assistant", content: result.content },
      { role: "user", content: JSON.stringify({ tool_result: output }) }
    );
  }

  throw createAgentError("Agent step limit reached before a final answer was produced.", 502);
}

module.exports = { runAgent, executeTool, MAX_AGENT_STEPS };
