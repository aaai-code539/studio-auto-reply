const MAX_FILES = 30;
const MAX_FILE_CHARS = 50000;
const MAX_TOTAL_CHARS = 300000;

function validatePath(path) {
  if (typeof path !== "string" || path.length < 1 || path.length > 240 ||
      path.startsWith("/") || path.includes("\\") ||
      path.split("/").some((part) => !part || part === "." || part === "..") ||
      path.includes("\0")) {
    const error = new Error("Workspace path is invalid.");
    error.statusCode = 400;
    throw error;
  }
  return path;
}

function createWorkspace(input = {}) {
  if (!input || typeof input !== "object" || Array.isArray(input)) {
    const error = new Error("workspace must be an object mapping paths to file contents.");
    error.statusCode = 400;
    throw error;
  }
  const entries = Object.entries(input);
  if (entries.length > MAX_FILES) {
    const error = new Error("Workspace may contain at most 30 files.");
    error.statusCode = 400;
    throw error;
  }
  const files = new Map();
  let total = 0;
  for (const [rawPath, content] of entries) {
    const path = validatePath(rawPath);
    if (typeof content !== "string" || content.length > MAX_FILE_CHARS) {
      const error = new Error("Each workspace file must be a string of at most 50000 characters.");
      error.statusCode = 400;
      throw error;
    }
    total += content.length;
    if (total > MAX_TOTAL_CHARS) {
      const error = new Error("Workspace exceeds the 300000 character limit.");
      error.statusCode = 400;
      throw error;
    }
    files.set(path, content);
  }
  return { files, changed: new Set() };
}

function executeWorkspaceTool(name, input, workspace) {
  if (!["workspace_list", "workspace_read", "workspace_write"].includes(name)) return null;
  if (!workspace) {
    const error = new Error("This coding tool requires a workspace in the request.");
    error.statusCode = 400;
    throw error;
  }
  if (name === "workspace_list") {
    return { files: [...workspace.files.keys()].sort() };
  }
  if (name === "workspace_read") {
    const path = validatePath(input?.path);
    if (!workspace.files.has(path)) {
      const error = new Error("Workspace file not found.");
      error.statusCode = 404;
      throw error;
    }
    return { path, content: workspace.files.get(path) };
  }
  if (name === "workspace_write") {
    const path = validatePath(input?.path);
    if (typeof input?.content !== "string" || input.content.length > MAX_FILE_CHARS) {
      const error = new Error("File content must be a string of at most 50000 characters.");
      error.statusCode = 400;
      throw error;
    }
    if (!workspace.files.has(path) && workspace.files.size >= MAX_FILES) {
      const error = new Error("Workspace file limit reached.");
      error.statusCode = 400;
      throw error;
    }
    const total = [...workspace.files.entries()]
      .reduce((sum, [existingPath, value]) => sum + (existingPath === path ? 0 : value.length), 0)
      + input.content.length;
    if (total > MAX_TOTAL_CHARS) {
      const error = new Error("Workspace exceeds the 300000 character limit.");
      error.statusCode = 400;
      throw error;
    }
    workspace.files.set(path, input.content);
    workspace.changed.add(path);
    return { path, characters: input.content.length, saved: true };
  }
  return null;
}

function serializeWorkspace(workspace) {
  if (!workspace) return null;
  return {
    files: Object.fromEntries(workspace.files),
    changed: [...workspace.changed].sort()
  };
}

module.exports = { createWorkspace, executeWorkspaceTool, serializeWorkspace, validatePath };
