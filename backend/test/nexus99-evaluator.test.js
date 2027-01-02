"use strict";

const test = require("node:test");
const assert = require("node:assert/strict");
const { resolveTaskMode } = require("../src/routing");
const {
  normalizeText,
  evaluateSemanticChecks
} = require("../benchmarks/nexus99-evaluator");

function allPass(checks) {
  return checks.every((item) => item.passed);
}

test("normalization handles narrow spaces and escaped percent signs", () => {
  assert.equal(normalizeText("60\\%\u202f완료"), "60% 완료");
});

test("formal logic accepts a complete existential derivation and rejects an incomplete answer", () => {
  const valid = [
    "결론: ∃x (D(x) ∧ ¬C(x)), 따라서 어떤 D는 C가 아니다.",
    "연결: A(x) → B(x), B(x) → ¬C(x), 그리고 D(x) ∧ A(x)이므로 D(x) ∧ ¬C(x)다.",
    "한계: 모든 D가 C가 아니라고 결론할 수 없다.",
    "가능한 모형: D(a), A(a), B(a), ¬C(a), D(b), C(b), ¬A(b), ¬B(b)."
  ].join("\n");
  const incomplete = "결론: 어떤 D는 C가 아니다. ∃x(D(x) ∧ ¬C(x)).";

  const validChecks = evaluateSemanticChecks({ id: "formal-logic" }, valid);
  const invalidChecks = evaluateSemanticChecks({ id: "formal-logic" }, incomplete);

  assert.equal(allPass(validChecks), true);
  assert.equal(allPass(invalidChecks), false);
  assert.equal(invalidChecks.find((item) => item.name === "두 전제의 연결").passed, false);
});

test("probability evaluator accepts escaped percent, both orders, no replacement and combinations", () => {
  const valid = [
    "P(RB) = 2/5 × 3/4 = 3/10",
    "P(BR) = 3/5 × 2/4 = 3/10",
    "합계는 3/5 = 60\\%다. 다시 넣지 않고 뽑으므로 두 번째 분모는 4다.",
    "조합 검산: C(2,1) × C(3,1) / C(5,2) = 6/10 = 3/5."
  ].join("\n");
  const equivalentNotation = [
    "R → B: 2/5 × 3/4 = 3/10",
    "B → R: 3/5 × 2/4 = 3/10",
    "최종 확률은 3/5 = 60\\%다. 비복원 추출이다.",
    "조합식으로 6/10 = 3/5를 얻는다."
  ].join("\n");
  const invalid = "확률은 3/5이고 약 60%다. 두 공을 뽑는다.";

  const validChecks = evaluateSemanticChecks({ id: "quantitative-probability" }, valid);
  const equivalentChecks = evaluateSemanticChecks({ id: "quantitative-probability" }, equivalentNotation);
  const invalidChecks = evaluateSemanticChecks({ id: "quantitative-probability" }, invalid);

  assert.equal(allPass(validChecks), true);
  assert.equal(allPass(equivalentChecks), true);
  assert.equal(allPass(invalidChecks), false);
  assert.equal(invalidChecks.find((item) => item.name === "두 추출 순서 분리").passed, false);
});

test("formal logic accepts false truth-table values as explicit negation", () => {
  const answer = [
    "∃x(D(x) ∧ ¬C(x)); A(x) → B(x); B(x) → ¬C(x).",
    "모든 D가 C가 아니라고 결론할 수 없다.",
    "D(a), A(a), B(a), ¬C(a), D(b), C(b), A(b)=F, B(b)=F."
  ].join("\n");
  assert.equal(allPass(evaluateSemanticChecks({ id: "formal-logic" }, answer)), true);
});

test("probability evaluator normalizes LaTeX fractions", () => {
  const answer = [
    "P(RB)=\\frac{2}{5}\\times\\frac{3}{4}=\\frac{3}{10}",
    "P(BR)=\\frac{3}{5}\\times\\frac{2}{4}=\\frac{3}{10}",
    "합계=\\frac{3}{5}=60%. 다시 넣지 않으므로 분모는 4다.",
    "조합 검산: \\frac{6}{10}=\\frac{3}{5}."
  ].join("\n");
  assert.equal(allPass(evaluateSemanticChecks({ id: "quantitative-probability" }, answer)), true);
});

test("coding evaluator does not require literal prototype keys or immutability prose", () => {
  const fence = String.fromCharCode(96, 96, 96);
  const answer = [
    fence + "js",
    "function groupByStable(items, keySelector) {",
    "  if (!Array.isArray(items) || typeof keySelector !== 'function') throw new TypeError('invalid');",
    "  const groups = new Map();",
    "  for (const item of items) {",
    "    const key = String(keySelector(item));",
    "    if (!groups.has(key)) groups.set(key, []);",
    "    groups.get(key).push(item);",
    "  }",
    "  return groups;",
    "}",
    fence,
    "Tests use node:test."
  ].join("\\n");
  const checks = evaluateSemanticChecks({ id: "coding-implementation", caseId: "group-by-stable" }, answer);
  assert.equal(checks.length, 4);
  assert.equal(allPass(checks), true, JSON.stringify(checks));
});

test("MessengerBot evaluator distinguishes ES5 from forbidden syntax and requires API caveat", () => {
  const valid = [
    "아래 예시의 이벤트 등록·전송 메서드는 실제 API 문서로 확인되지 않은 가정이다.",
    "```javascript",
    "var count = 0;",
    "function handleMessage(event) {",
    "  if (event.message === '*_핑') return 'PONG';",
    "  if (event.message === '*_통계') return String(count);",
    "}",
    "```"
  ].join("\n");
  const invalid = [
    "API가 확인되지 않았다는 설명.",
    "```javascript",
    "const cache = new Map();",
    "for (const item of items) {}",
    "```"
  ].join("\n");

  const validChecks = evaluateSemanticChecks({ id: "messengerbot-rhino-es5" }, valid);
  const invalidChecks = evaluateSemanticChecks({ id: "messengerbot-rhino-es5" }, invalid);

  assert.equal(allPass(validChecks), true);
  assert.equal(
    invalidChecks.find((item) => item.name === "금지 문법·API 미사용").passed,
    false
  );
});

test("fallback pattern checks use normalized text", () => {
  const checks = evaluateSemanticChecks(
    {
      id: "other-case",
      checks: [["contains percentage", /60%/]]
    },
    "60\\%"
  );

  assert.equal(allPass(checks), true);
});

test("automatic task classification matches the six-case routing contract", () => {
  const prompts = [
    {
      content: "다음 세 전제를 이용해 필연적으로 참인 명제와 그 한계를 설명하라. 모든 A는 B다. 어떤 B도 C가 아니다. 어떤 D는 A다.",
      expected: "general"
    },
    {
      content: "상자에 빨간 공 2개와 파란 공 3개가 있다. P(RB)와 P(BR)를 계산하고 조합식으로 검산하라.",
      expected: "general"
    },
    {
      content: "키배 상황이다. 상대 주장을 논리적으로 반박하고 대안 가설과 증거를 제시하라.",
      expected: "debate"
    },
    {
      content: "Node.js에서 groupByStable 함수를 구현하고 TypeError 입력 검증 코드를 작성하라.",
      expected: "coding"
    }
  ];

  for (const prompt of prompts) {
    assert.equal(
      resolveTaskMode("auto", [{ role: "user", content: prompt.content }]),
      prompt.expected
    );
  }
});
