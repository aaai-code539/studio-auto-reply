# STUDIO Nexus-99 Benchmark v1

This suite measures six narrow capability groups through the deployed OpenAI-compatible gateway:

1. Formal logic with universal and existential quantifiers.
2. Quantitative reasoning with probability, non-replacement draws, and independent verification.
3. Argument analysis: causation, missing premises, counterexamples, and evidence burden.
4. JavaScript implementation with stable ordering, validation, and prototype-sensitive keys.
5. JavaScript debugging under concurrent requests and failed-promise cleanup.
6. MessengerBotR v41 / API2 / Rhino ES5 syntax and runtime compatibility.

## Run

From Termux or Linux with Node.js 22+:

```sh
cd ~/studio-auto-reply/backend
export STUDIO_API_TOKEN="$(cat "$HOME/.studio-api-token")"
npm run benchmark:nexus99
unset STUDIO_API_TOKEN
```

Optional:

```sh
export STUDIO_GATEWAY_URL="https://studio-nexus-gateway.onrender.com"
```

The token is read from the environment and never written to source or the report. Reports are written to `benchmarks/results/` with mode `0600`; do not commit them because they contain model outputs.

## Interpretation

The structural checks detect required concepts and syntax patterns. They do not prove the answer is logically valid, the code compiles, or an implementation is safe. Manually score each response from 0 to 4 for correctness, completeness, edge cases, evidence quality, security, maintainability, and compatibility.

Run at least three times against the same reported `provider` and `provider_model`; compare medians and manual score distributions. A fallback may change the underlying model, so do not compare different upstream models as though they were one model.

This is not an IQ test and must not be converted into a human IQ score. AI model capability should be reported as task-specific accuracy, pass rate, latency, and expert-reviewed quality.
