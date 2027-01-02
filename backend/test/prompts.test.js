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
    "실행했다고 주장하지 말고",
    "비밀키"
  ]) {
    assert.ok(prompt.includes(requirement), `Missing Code-X requirement: ${requirement}`);
  }
});

test("Code-X defaults to concise answers without omitting required engineering work", () => {
  const prompt = SYSTEM_PROMPTS["studio-code-x"];
  for (const requirement of [
    "기본적으로 짧고 직접적으로",
    "단순 질문은 1~3문장",
    "전체 파일 내용을 답변에 중복 출력하지 말고",
    "필수 코드·오류 처리·테스트를 생략하지 마라"
  ]) {
    assert.ok(prompt.includes(requirement), `Missing concise-response requirement: ${requirement}`);
  }
});


test("Nexus-99 prompt covers rigorous debate and MessengerBot-safe coding", () => {
  const prompt = SYSTEM_PROMPTS["studio-nexus-99"];
  for (const requirement of [
    "논쟁·키배",
    "입증 책임",
    "반례",
    "근본 원인",
    "경쟁 상태",
    "Rhino ES5",
    "실제 정답률",
    "숨겨진 사적 추론 전문은 출력하지 말고"
  ]) {
    assert.ok(prompt.includes(requirement), `Missing Nexus-99 requirement: ${requirement}`);
  }
});
