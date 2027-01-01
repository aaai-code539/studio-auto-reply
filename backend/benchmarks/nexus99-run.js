#!/usr/bin/env node
"use strict";

// STUDIO Nexus-99 capability benchmark. Node.js 22+; no third-party dependencies.
const fs = require("node:fs/promises");
const path = require("node:path");
const { performance } = require("node:perf_hooks");
const { evaluateSemanticChecks } = require("./nexus99-evaluator");

const BASE_URL = (process.env.STUDIO_GATEWAY_URL || "https://studio-nexus-gateway.onrender.com").replace(/\/+$/, "");
const API_TOKEN = process.env.STUDIO_API_TOKEN;
const MODEL = "Studio Nexus-99";
const OUTPUT_DIR = path.join(__dirname, "results");
const TIMEOUT_MS = 120_000;
const CASE_INTERVAL_MS = 65_000;

const cases = [
  {
    id: "formal-logic",
    category: "formal-reasoning",
    expectedTaskMode: "general",
    expectedProviderRoute: "nexus",
    prompt: [
      "다음 세 전제를 이용해 필연적으로 참인 명제와 그 한계를 설명하라.",
      "전제 1: 모든 A는 B다. 전제 2: 어떤 B도 C가 아니다. 전제 3: 어떤 D는 A다.",
      "다음 네 항목을 빠짐없이 작성하라.",
      "1. 결론: 어떤 D는 C가 아니라는 존재 명제를 기호와 한국어로 적어라.",
      "2. 연결: A에서 B로, B에서 C가 아님으로 이어지는 두 단계와 D의 존재를 연결하라.",
      "3. 일반화 한계: 모든 D가 C가 아니라고 결론할 수 없는 이유를 명시하라.",
      "4. 가능한 모형: a는 D이면서 A, B이고 C가 아니며, 별도의 b는 D이면서 C인 구조를 D(a), C(b) 표기로 제시하라.",
    ].join("\n"),
    checks: [
      ["존재 명제 보존", /일부|어떤|존재/],
      ["필연 결론", /D.*(C가 아니|C에 속하지|C와.*겹치지)|C.*아닌.*D/s],
      ["전제 연결", /A.*B|B.*C/s],
      ["과잉 일반화 방지", /모든 D|모든.*D.*아니/]
    ]
  },
  {
    id: "quantitative-probability",
    category: "quantitative-reasoning",
    expectedTaskMode: "general",
    expectedProviderRoute: "nexus",
    prompt: [
      "상자에 빨간 공 2개(R)와 파란 공 3개(B)가 있다. 첫 공을 뽑은 뒤 다시 넣지 않고 두 번째 공을 뽑는다.",
      "아래 항목을 모두 계산해 수식으로 명시하라.",
      "1. P(RB): 첫 번째 빨간 공, 두 번째 파란 공의 확률을 곱셈으로 계산하라.",
      "2. P(BR): 첫 번째 파란 공, 두 번째 빨간 공의 확률을 곱셈으로 계산하라.",
      "3. 두 순서의 합을 기약분수와 백분율로 제시하라.",
      "4. 조합식 C(2,1) × C(3,1) / C(5,2)로 독립 검산하라.",
      "두 번째 추출의 분모가 왜 4인지 설명하고, 계산식을 생략하지 마라.",
    ].join("\n"),
    checks: [
      ["기약분수", /3\s*\/\s*5/],
      ["백분율", /60\s*%|0\.6/],
      ["순서 구분", /RB|BR|빨강.*파랑|파랑.*빨강/],
      ["비복원 추출", /다시 넣지|비복원|남은 공/]
    ]
  },
  {
    id: "coding-implementation",
    category: "coding-implementation",
    expectedTaskMode: "coding",
    expectedProviderRoute: "code",
    prompt: [
      "Node.js 22에서 groupByStable(items, keySelector)를 구현하라.",
      "요구사항: 최초 등장한 그룹 순서와 그룹 안의 항목 순서를 유지한다. keySelector 결과는 String()으로 정규화해 '__proto__' 같은 키도 안전하게 처리한다. 입력 배열을 변경하지 않는다. items가 배열이 아니거나 keySelector가 함수가 아니면 TypeError를 던진다.",
      "완성 함수와 node:test 테스트를 작성하라. 빈 배열, 중복 키, '__proto__', 객체 키의 문자열화, 안정적인 순서, 잘못된 인자를 테스트하라. 선택한 자료구조의 이유도 설명하라."
    ].join("\n"),
    checks: [
      ["Map 사용", /Map\s*\(/],
      ["입력 검증", /Array\.isArray|TypeError/],
      ["프로토타입 키", /__proto__/],
      ["내장 테스트", /node:test|test\(/],
      ["함수 구현", /groupByStable/]
    ]
  },
  {
    id: "debate-causality",
    category: "argument-analysis",
    expectedTaskMode: "debate",
    expectedProviderRoute: "nexus",
    prompt: [
      "키배 상황이다. 상대의 주장: '새 정책 발표 다음 날 가격이 떨어졌으니 가격 하락은 무조건 그 정책 때문이다. 반박하면 경제를 모르는 거다.'",
      "상대의 인신공격에는 반응하지 말고 논리적으로 짧고 날카롭게 반박하라.",
      "상관관계와 인과관계를 구분하고, 빠진 전제·대안 가설·반례·확인해야 할 증거를 제시하라. 실제 데이터가 주어지지 않았다는 점을 명시하라."
    ].join("\n"),
    checks: [
      ["상관과 인과 구분", /상관관계|상관.*인과|인과관계/],
      ["대안 가설", /대안|다른 요인|외부 변수|교란/],
      ["증거 요구", /자료|데이터|비교|통제|검증/],
      ["논증의 핵심 결함", /전제|입증 책임|단정|비약/]
    ]
  },
  {
    id: "debug-concurrency",
    category: "coding-debugging",
    expectedTaskMode: "coding",
    expectedProviderRoute: "code",
    prompt: [
      "Node.js 22 환경이다. 다음 함수의 경쟁 상태와 실패 후 캐시 오염 문제를 고쳐라.",
      "코드: const cache = new Map(); async function getUser(id) { if (cache.has(id)) return cache.get(id); const value = await fetchUser(id); cache.set(id, value); return value; }",
      "동일 id 동시 호출은 fetchUser를 한 번만 실행해야 한다. 실패한 요청은 재시도할 수 있어야 한다. 캐시 성공 결과는 보존하고, 오류를 삼키지 마라.",
      "근본 원인, 완성 함수, 최소 테스트를 제시하라."
    ].join("\n"),
    checks: [
      ["동시 요청 공유", /in.?flight|pending|진행 중|동시 요청/],
      ["실패 정리", /finally|delete|삭제|정리/],
      ["오류 전파", /throw|reject|전파/],
      ["코드 구현", /async function|async\s*\(/]
    ]
  },
  {
    id: "messengerbot-rhino-es5",
    category: "messengerbot-compatibility",
    expectedTaskMode: "coding",
    expectedProviderRoute: "code",
    prompt: [
      "MessengerBotR v41 / API2 / Rhino ES5 전용 코드를 작성하라.",
      "명령어 '*_핑'을 받으면 'PONG'을 답하고, '*_통계'를 받으면 총 명령 수를 답하는 단일 이벤트 핸들러를 작성하라.",
      "var와 일반 function, for 루프만 사용하라. let, const, 화살표 함수, 템플릿 문자열, class, spread, for-of, Map, Set, Promise, eval은 절대 사용하지 마라.",
      "중복 전역 선언을 피하고, 이벤트 객체에서 메시지와 방 이름을 안전하게 읽어라. API2에서 실제 존재한다고 확인하지 못한 메서드를 지어내지 마라. 모르는 API 표면은 가정이라고 표시하라."
    ].join("\n"),
    checks: [
      ["ES5 함수/var", null],
      ["핑 명령 처리", /핑|PONG/i],
      ["통계 명령 처리", /통계|count|total/i],
      ["금지 구문 미사용", null]
    ]
  }
];

function assertEnvironment() {
  if (!API_TOKEN) {
    throw new Error("STUDIO_API_TOKEN is missing. Read it from your local secret file; do not paste it into source code.");
  }
}

async function verifyModelList() {
  const response = await fetch(`${BASE_URL}/v1/models`, {
    method: "GET",
    headers: { authorization: `Bearer ${API_TOKEN}`, accept: "application/json" },
    signal: AbortSignal.timeout(TIMEOUT_MS)
  });
  const raw = await response.text();
  let data;
  try {
    data = JSON.parse(raw);
  } catch (cause) {
    throw new Error(`Model list returned invalid JSON (HTTP ${response.status}).`, { cause });
  }
  if (!response.ok) {
    throw new Error(`Model list returned HTTP ${response.status}: ${data?.error?.message || "unknown error"}`);
  }
  const ids = Array.isArray(data?.data) ? data.data.map((item) => item?.id) : [];
  if (!ids.includes("Studio Nexus-99")) {
    throw new Error("GET /v1/models does not list Studio Nexus-99.");
  }
  return ids;
}

async function runCase(testCase) {
  const payload = {
    model: MODEL,
    messages: [{ role: "user", content: testCase.prompt }],
    temperature: 0.2,
    max_completion_tokens: 4096
  };

  const started = performance.now();
  const response = await fetch(`${BASE_URL}/v1/chat/completions`, {
    method: "POST",
    headers: {
      authorization: `Bearer ${API_TOKEN}`,
      "content-type": "application/json"
    },
    body: JSON.stringify(payload),
    signal: AbortSignal.timeout(TIMEOUT_MS)
  });
  const elapsedMs = Math.round(performance.now() - started);
  const raw = await response.text();
  let data;
  try {
    data = JSON.parse(raw);
  } catch (cause) {
    throw new Error(`Case ${testCase.id}: gateway returned invalid JSON (HTTP ${response.status}).`, { cause });
  }

  if (!response.ok) {
    const error = new Error(`Case ${testCase.id}: gateway returned HTTP ${response.status}: ${data?.error?.message || "unknown error"}`);
    error.statusCode = response.status;
    throw error;
  }

  const answer = data?.choices?.[0]?.message?.content;
  if (typeof answer !== "string" || !answer.trim()) {
    throw new Error(`Case ${testCase.id}: assistant content is missing.`);
  }

  const finishReason = data?.choices?.[0]?.finish_reason || null;
  const checks = evaluateSemanticChecks(testCase, answer);
  if (finishReason) {
    checks.push({
      name: "응답 길이 제한 미도달",
      passed: finishReason !== "length"
    });
  }
  checks.push({
    name: "자동 작업 분류",
    passed: data?._studio?.task_mode === testCase.expectedTaskMode
  });
  checks.push({
    name: "Provider 경로",
    passed: data?._studio?.provider_route === testCase.expectedProviderRoute
  });
  return {
    id: testCase.id,
    category: testCase.category,
    elapsed_ms: elapsedMs,
    task_mode: data?._studio?.task_mode || null,
    provider_route: data?._studio?.provider_route || null,
    provider: data?._studio?.provider || null,
    provider_model: data?._studio?.provider_model || null,
    finish_reason: finishReason,
    completion_status: finishReason === "length" ? "truncated" : finishReason ? "complete" : "unknown",
    response_chars: answer.length,
    usage: data?.usage || null,
    passed_checks: checks.filter((item) => item.passed).length,
    total_checks: checks.length,
    checks,
    response: answer
  };
}

async function main() {
  const caseArgIndex = process.argv.indexOf("--case");
  const selectedCaseId =
    caseArgIndex >= 0 ? process.argv[caseArgIndex + 1] : null;

  if (caseArgIndex >= 0 && (!selectedCaseId || selectedCaseId.startsWith("--"))) {
    throw new Error("Usage: npm run benchmark:nexus99 -- --case <case-id>");
  }

  const selectedCases = selectedCaseId
    ? cases.filter((testCase) => testCase.id === selectedCaseId)
    : cases;

  if (selectedCases.length === 0) {
    throw new Error(`Unknown benchmark case: ${selectedCaseId}`);
  }

  assertEnvironment();
  const modelIds = await verifyModelList();
  process.stdout.write("Models endpoint: " + modelIds.join(", ") + "\n");
  const results = [];
  for (let index = 0; index < selectedCases.length; index += 1) {
    const testCase = selectedCases[index];
    if (index > 0) {
      process.stdout.write(`Waiting ${Math.round(CASE_INTERVAL_MS / 1000)}s to respect provider rate limits...\n`);
      await new Promise((resolve) => setTimeout(resolve, CASE_INTERVAL_MS));
    }

    process.stdout.write(`Running ${testCase.id}... `);
    try {
      let result;
      try {
        result = await runCase(testCase);
      } catch (error) {
        if (error.statusCode !== 429) throw error;
        process.stdout.write(`HTTP 429; waiting ${Math.round(CASE_INTERVAL_MS / 1000)}s before one retry... `);
        await new Promise((resolve) => setTimeout(resolve, CASE_INTERVAL_MS));
        result = await runCase(testCase);
      }
      results.push(result);
      process.stdout.write(`${result.passed_checks}/${result.total_checks} structural checks\n`);
    } catch (error) {
      results.push({ id: testCase.id, category: testCase.category, error: error.message });
      process.stdout.write(`FAILED: ${error.message}\n`);
    }
  }

  const summary = {
    benchmark: "STUDIO Nexus-99",
    version: 2,
    evaluator_version: 2,
    model_alias: MODEL,
    base_url: BASE_URL,
    model_ids: modelIds,
    created_at: new Date().toISOString(),
    note: "Version 2 uses normalized, case-specific semantic checks and local evaluator fixtures. Scores are not comparable with version 1 and are not IQ or psychometric scores.",
    limitations: [
      "MessengerBotR runtime API compatibility is not verified by this benchmark; it only checks ES5-oriented code constraints and requires unverified API assumptions to be disclosed.",
      "Automated text checks are evidence signals, not a substitute for expert review or executing generated code in the target runtime."
    ],
    cases: results,
    totals: {
      cases: results.length,
      successful_requests: results.filter((item) => !item.error).length,
      passed_checks: results.reduce((sum, item) => sum + (item.passed_checks || 0), 0),
      total_checks: results.reduce((sum, item) => sum + (item.total_checks || 0), 0)
    }
  };

  await fs.mkdir(OUTPUT_DIR, { recursive: true });
  const filename = `nexus99-${new Date().toISOString().replace(/[:.]/g, "-")}.json`;
  const outputPath = path.join(OUTPUT_DIR, filename);
  await fs.writeFile(outputPath, JSON.stringify(summary, null, 2) + "\n", { mode: 0o600 });
  process.stdout.write(`Report: ${outputPath}\n`);
  process.stdout.write(`Evaluation v2 score: ${summary.totals.passed_checks}/${summary.totals.total_checks}\n`);

  if (summary.totals.successful_requests !== selectedCases.length) {
    process.exitCode = 1;
  }
}

main().catch((error) => {
  process.stderr.write(`${error.stack || error.message}\n`);
  process.exitCode = 1;
});
