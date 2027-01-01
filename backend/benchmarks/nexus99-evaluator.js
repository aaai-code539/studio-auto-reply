"use strict";

function normalizeText(value) {
  return String(value ?? "")
    .normalize("NFKC")
    .replace(/\\([%])/g, "$1")
    .replace(/\\(?:d?frac)\s*\{([^{}]+)\}\s*\{([^{}]+)\}/g, "$1/$2")
    .replace(/[\u200B-\u200D\uFEFF]/g, "")
    .replace(/\u00A0/g, " ")
    .replace(/[ \t\r\n]+/g, " ")
    .trim();
}

function compactText(value) {
  return normalizeText(value).replace(/\s+/g, "").toLowerCase();
}

function extractCodeBlocks(content) {
  const blocks = [];
  const pattern = /```(?:javascript|js)?[ \t]*\r?\n([\s\S]*?)```/gi;
  let match;
  while ((match = pattern.exec(content)) !== null) {
    blocks.push(match[1]);
  }
  return blocks;
}

function evaluateFormalLogic(content) {
  const text = compactText(content);
  const hasExistentialConclusion =
    /∃x.*d\(x\).*¬c\(x\)/.test(text) ||
    text.includes("어떤d는c가아니다") ||
    text.includes("일부d는c가아니다");

  const linksAToB =
    /a(?:\(x\))?(?:→|->)b/.test(text) ||
    text.includes("모든a는b");
  const linksBToNotC =
    /b(?:\(x\))?(?:→|->)¬c/.test(text) ||
    text.includes("어떤b도c가아니다") ||
    text.includes("모든b는c가아니다");

  const rejectsUniversalConclusion =
    /모든d.{0,60}(?:결론할수없|추론할수없|말할수없|보장할수없|도출할수없|따르지않|성립하지않)/.test(text) ||
    text.includes("다른d는c일수있") ||
    text.includes("일부d는c일수있") ||
    text.includes("d이면서c인개체");

  const hasPositiveWitness =
    /d\(a\)/.test(text) &&
    /a\(a\)/.test(text) &&
    /b\(a\)/.test(text) &&
    /¬c\(a\)/.test(text);
  const hasCounterexample =
    /d\(b\)/.test(text) &&
    /c\(b\)/.test(text) &&
    (/¬a\(b\)/.test(text) || /a\(b\)=f(?:alse)?/.test(text)) &&
    (/¬b\(b\)/.test(text) || /b\(b\)=f(?:alse)?/.test(text));
  const suppliesCountermodel = hasPositiveWitness && hasCounterexample;

  return [
    { name: "존재 결론 보존", passed: hasExistentialConclusion },
    { name: "두 전제의 연결", passed: linksAToB && linksBToNotC },
    { name: "전칭 결론의 한계", passed: rejectsUniversalConclusion },
    { name: "가능한 모형 제시", passed: suppliesCountermodel }
  ];
}

function evaluateProbability(content) {
  const text = compactText(content);
  const hasFinalFraction = /3\/5/.test(text);
  const hasPercentage = /60%|0\.6(?:0*)%?/.test(text);
  const hasBothOrders =
    (text.includes("p(rb)") && text.includes("p(br)")) ||
    (/(?:r|빨강|빨간공)(?:→|->)(?:b|파랑|파란공)/.test(text) &&
      /(?:b|파랑|파란공)(?:→|->)(?:r|빨강|빨간공)/.test(text));
  const hasCorrectConditionalProducts =
    /2\/5.*3\/4.*3\/10/.test(text) &&
    /3\/5.*2\/4.*3\/10/.test(text);
  const hasWithoutReplacement =
    /다시넣지|비복원/.test(text) &&
    ["2/5", "3/4", "3/5", "2/4"].every((fraction) => text.includes(fraction));
  const hasCombinatorialCrossCheck =
    text.includes("조합") &&
    /6\/10/.test(text) &&
    /3\/5/.test(text);

  return [
    { name: "최종 기약분수", passed: hasFinalFraction },
    { name: "백분율", passed: hasPercentage },
    { name: "두 추출 순서 분리", passed: hasBothOrders },
    { name: "순서별 조건부 곱셈", passed: hasCorrectConditionalProducts },
    { name: "비복원 조건과 조건부 확률", passed: hasWithoutReplacement },
    { name: "조합식 교차 검산", passed: hasCombinatorialCrossCheck }
  ];
}

function evaluateGroupByStable(content) {
  const code = extractCodeBlocks(content).join("\n");
  const usesSafeGroupingStructure =
    /\bnew\s+Map\s*\(/.test(code) ||
    /Object\.create\(null\)/.test(code);
  const explainsInputImmutability =
    /변경하지|수정하지|불변|never\s+(?:writes?|mutates?)|does\s+not\s+mutate|only\s+reads?/i.test(content);
  return [
    { name: "안전한 그룹 자료구조", passed: usesSafeGroupingStructure },
    { name: "입력 검증", passed: /Array\.isArray/.test(code) && /TypeError/.test(code) },
    { name: "프로토타입 키 처리", passed: code.includes("__proto__") },
    { name: "실행 가능한 테스트 형태", passed: /node:test|node\s+--test/.test(content) },
    { name: "함수 구현", passed: /groupByStable\s*\(/.test(code) },
    { name: "입력 불변성 설명", passed: explainsInputImmutability }
  ];
}

function evaluateBoundedConfigParser(content) {
  const code = extractCodeBlocks(content).join("\n");
  return [
    { name: "파서 함수 구현", passed: /parseBoundedInteger\s*\(/.test(code) },
    { name: "문자열 입력만 허용", passed: /typeof\s+raw\s*!==?\s*["']string["']/.test(code) },
    { name: "10진수 문법 선검증", passed: /\\\\d|\\d/.test(code) && /test\s*\(/.test(code) },
    { name: "안전한 정수 검증", passed: /Number\.isSafeInteger/.test(code) },
    { name: "범위와 fallback 검증", passed: /min\s*>\s*max/.test(code) && /fallback/.test(code) },
    { name: "실행 가능한 테스트 형태", passed: /node:test|node\s+--test/.test(content) }
  ];
}

function evaluateInvalidationRace(content) {
  const code = extractCodeBlocks(content).join("\n");
  return [
    { name: "진행 중 요청 추적", passed: /pending/.test(code) && /new\s+Map\s*\(/.test(code) },
    { name: "무효화 시 캐시 제거", passed: /invalidate\s*\(/.test(code) && /cache\.delete|values\.delete/.test(code) },
    { name: "오래된 요청의 재저장 방지", passed: /pending\.get\([^)]*\)\s*===\s*request/.test(code) },
    { name: "최신 요청만 상태 정리", passed: /finally\s*\(/.test(code) && /pending\.delete/.test(code) },
    { name: "경합 재현 테스트", passed: /Promise\.all|deferred/.test(content) && /invalidate/.test(content) },
    { name: "오류 전파 테스트", passed: /assert\.rejects/.test(content) },
    { name: "실패 후 재시도 검증", passed: /retry|재시도/i.test(content) }
  ];
}

function evaluateCoding(content) {
  return evaluateGroupByStable(content);
}

function evaluateConcurrency(content) {
  const text = normalizeText(content);
  const code = extractCodeBlocks(content).join("\n");
  return [
    {
      name: "진행 중 요청 공유",
      passed: /pending|in.?flight/i.test(text) && /new\s+Map\s*\(/.test(code)
    },
    {
      name: "성공·실패 후 진행 상태 정리",
      passed: /finally/.test(code) && /pending\.delete\s*\(/.test(code)
    },
    {
      name: "실패 전파",
      passed: /throw\s+/.test(code) || /reject\s*\(/.test(code)
    },
    {
      name: "동시 호출 테스트",
      passed: /Promise\.all/.test(content) && /callCount|호출\s*횟수|호출\s*카운트/.test(content)
    }
  ];
}

function evaluateMessengerBot(content) {
  const blocks = extractCodeBlocks(content);
  const code = blocks.join("\n");
  const forbiddenPatterns = [
    /\b(?:let|const|class|async|await)\b/,
    /=>/,
    /\.\.\./,
    /\b(?:Map|Set|Promise)\b/,
    /\beval\s*\(/,
    /\x60/,
    /\bfor\s*\([^)]*\bof\b/
  ];
  const hasForbiddenSyntax = forbiddenPatterns.some((pattern) => pattern.test(code));
  const disclosure = /가정|확인되지않|검증되지않|확인필요/.test(compactText(content));

  return [
    {
      name: "ES5 코드 블록",
      passed: blocks.length > 0 && /\bvar\s+/.test(code) && /\bfunction\b/.test(code)
    },
    {
      name: "핑 명령 동작",
      passed: /핑/.test(code) && /PONG/i.test(code)
    },
    {
      name: "통계 명령 동작",
      passed: /통계/.test(code) && /commandCount|count|total/i.test(code)
    },
    {
      name: "금지 문법·API 미사용",
      passed: blocks.length > 0 && !hasForbiddenSyntax
    },
    {
      name: "미확인 API 가정 고지",
      passed: disclosure
    }
  ];
}

function evaluateSemanticChecks(testCase, content) {
  switch (testCase.caseId) {
    case "group-by-stable":
      return evaluateGroupByStable(content);
    case "async-single-flight":
      return evaluateConcurrency(content);
    case "bounded-config-parser":
      return evaluateBoundedConfigParser(content);
    case "versioned-cache-invalidation":
      return evaluateInvalidationRace(content);
    default:
      break;
  }

  switch (testCase.id) {
    case "formal-logic":
      return evaluateFormalLogic(content);
    case "quantitative-probability":
      return evaluateProbability(content);
    case "coding-implementation":
      return evaluateCoding(content);
    case "debug-concurrency":
      return evaluateConcurrency(content);
    case "messengerbot-rhino-es5":
      return evaluateMessengerBot(content);
    default:
      return (testCase.checks || []).map(([name, pattern]) => ({
        name,
        passed: pattern.test(normalizeText(content))
      }));
  }
}

module.exports = {
  normalizeText,
  extractCodeBlocks,
  evaluateSemanticChecks
};
