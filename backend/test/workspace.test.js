const test = require("node:test");
const assert = require("node:assert/strict");
const { createWorkspace, executeWorkspaceTool, serializeWorkspace } = require("../src/workspace");

test("workspace lists and reads supplied files", () => {
  const workspace = createWorkspace({ "src/index.js": "module.exports = 1;" });
  assert.deepEqual(executeWorkspaceTool("workspace_list", {}, workspace), {
    files: ["src/index.js"]
  });
  assert.equal(executeWorkspaceTool("workspace_read", { path: "src/index.js" }, workspace).content,
    "module.exports = 1;");
});

test("workspace writes are returned as changed files", () => {
  const workspace = createWorkspace({ "src/index.js": "module.exports = 1;" });
  executeWorkspaceTool("workspace_write", {
    path: "src/index.js",
    content: "module.exports = 2;"
  }, workspace);
  assert.deepEqual(serializeWorkspace(workspace), {
    files: { "src/index.js": "module.exports = 2;" },
    changed: ["src/index.js"]
  });
});

test("workspace rejects traversal and absolute paths", () => {
  assert.throws(() => createWorkspace({ "../secret": "x" }), /path is invalid/);
  assert.throws(() => createWorkspace({ "/etc/passwd": "x" }), /path is invalid/);
});

test("workspace enforces file and total size limits", () => {
  assert.throws(() => createWorkspace({ "large.txt": "x".repeat(50001) }), /50000 characters/);
  assert.throws(() => createWorkspace(Object.fromEntries(
    Array.from({ length: 7 }, (_, index) => [`file-${index}`, "x".repeat(50000)])
  )), /300000 character limit/);
});

test("workspace tools fail when no workspace is provided", () => {
  assert.throws(() => executeWorkspaceTool("workspace_list", {}, null), /requires a workspace/);
});
