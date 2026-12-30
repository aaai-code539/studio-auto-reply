const test = require("node:test");
const assert = require("node:assert/strict");
const { SYSTEM_PROMPTS } = require("../src/prompts");

test("both public model aliases have dedicated system prompts", () => {
  assert.equal(typeof SYSTEM_PROMPTS["studio-nexus-99"], "string");
  assert.equal(typeof SYSTEM_PROMPTS["studio-code-x"], "string");
  assert.notEqual(SYSTEM_PROMPTS["studio-nexus-99"], SYSTEM_PROMPTS["studio-code-x"]);
});

test("Code-X prompt enforces evidence-based engineering and verification", () => {
  const prompt = SYSTEM_PROMPTS["studio-code-x"];
  for (const requirement of [
    "근본 원인",
    "확인되지 않은 파일·API·패키지",
    "경계값",
    "경쟁 상태",
    "회귀 테스트",
    "실행했다고 주장하지 마라",
    "비밀키"
  ]) {
    assert.ok(prompt.includes(requirement), `Missing Code-X requirement: ${requirement}`);
  }
});
