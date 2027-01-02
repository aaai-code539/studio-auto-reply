"use strict";

const CRITICAL_CHECKS = Object.freeze([
  "격리 환경 독립 실행 테스트",
  "생성 테스트 실행",
  "변이 테스트로 후보 테스트 민감도 검증"
]);

function getGrade(score) {
  if (score >= 95) return "S";
  if (score >= 90) return "A";
  if (score >= 80) return "B";
  if (score >= 70) return "C";
  return "F";
}

function assessSpartanCase(checks, execution = null) {
  if (!Array.isArray(checks) || checks.length === 0) {
    return { status: "unscored", score: null, grade: "UNRANKED", reason: "missing_checks", rewards: [], penalties: [] };
  }

  const executionStatuses = [
    execution?.status,
    execution?.hidden_tests?.status,
    execution?.candidate_tests?.status,
    execution?.mutation_tests?.status
  ];
  if (executionStatuses.some((status) => status === "unavailable" || status === "timed_out")) {
    return { status: "unscored", score: null, grade: "UNRANKED", reason: "test_infrastructure_unavailable", rewards: [], penalties: [] };
  }

  const passed = checks.filter((check) => check?.passed === true).length;
  const failedChecks = checks.filter((check) => check?.passed !== true).map((check) => check.name || "unnamed_check");
  const rawScore = Math.round((passed / checks.length) * 1000) / 10;
  const criticalFailures = failedChecks.filter((name) => CRITICAL_CHECKS.includes(name));
  const score = criticalFailures.length > 0 ? Math.min(rawScore, 59) : rawScore;
  const rewards = [];
  const penalties = [];

  if (execution?.hidden_tests?.status === "passed") rewards.push("hidden_tests_passed");
  if (execution?.candidate_tests?.status === "passed") rewards.push("candidate_tests_passed");
  if (execution?.mutation_tests?.status === "killed") rewards.push("mutation_killed");
  if (score === 100) rewards.push("perfect_case");
  for (const name of failedChecks) penalties.push(name);
  if (criticalFailures.length > 0) penalties.push("critical_gate_failed");

  return {
    status: "scored",
    score,
    raw_score: rawScore,
    grade: getGrade(score),
    critical_gate: criticalFailures.length === 0 ? "passed" : "failed",
    rewards,
    penalties
  };
}

function summarizeSpartanAssessments(assessments, expectedCount) {
  const scored = assessments.filter((assessment) => assessment?.status === "scored");
  if (scored.length !== expectedCount || expectedCount === 0) {
    return {
      status: scored.length > 0 ? "partial" : "unscored",
      score_percent: null,
      grade: "UNRANKED",
      scored_cases: scored.length,
      expected_cases: expectedCount
    };
  }
  const score = Math.round((scored.reduce((sum, assessment) => sum + assessment.score, 0) / scored.length) * 10) / 10;
  return {
    status: "scored",
    score_percent: score,
    grade: getGrade(score),
    scored_cases: scored.length,
    expected_cases: expectedCount
  };
}

module.exports = { assessSpartanCase, summarizeSpartanAssessments, getGrade };
