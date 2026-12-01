# Learning memory: evaluation protocol

Goal: show, with numbers, that the on-device memory helps, and that it never makes a suggestion unsafe.

## Arms

| Arm | What the decision layer may use |
| --- | --- |
| A | Rules plus model only. Memory empty and switched off. |
| B | A plus glossary (dialect term to canonical key), preference priors and cache. |
| C | B plus retrieval of 2 to 4 stored examples as few-shot context. |

Also score the rules-only arm (no model) as the floor used by the "beats rules-only by 10 points" gate.

## Data

- Use the 120-item Arabic/English set (tolbaprint_eval120.jsonl). Keep the item `group` field (egyptian, msa, english).
- 4-fold split with `MemoryEvalHarness.splitByFold`: the memory is filled ONLY from the other three folds, then the held-out fold is scored. Rotate so each item is scored once. This blocks leakage (an item can never retrieve itself).
- Fill the memory the way production does: through `LearningStore.recordAccepted` with `AcceptanceEvidence(true, true)`, so the PII cleaner and caps run in the eval too. Count how many fill attempts were refused and report it.
- Run each arm 3 times on the real phone (cold start, warm, after 100 more stored examples) and report the median.

## Metrics

1. Accuracy overall and per group (exact match of the structured answer after the Kotlin validators).
2. Validator rejection rate per arm (a proposal that fails validation counts as wrong and is also counted separately).
3. p50 and p95 latency, including retrieval time (target for retrieval alone: under 50 ms at 5,000 examples; measure it).
4. Memory size after the run (rows, bytes) and number of evictions.
5. Paired significance C vs A and B vs A: exact McNemar (`MemoryEvalHarness.mcnemar`). Report only lifts with p < 0.05. With 120 items a lift under about 8 points usually cannot be told from noise; say so.

## Gates (from the design)

Overall >= 85%, Egyptian >= 80%, at least 10 points over rules-only, p95 <= 4 s. `MemoryEvalHarness.gates` checks them. The memory arms must also hold: zero suggestions that bypass the validators, zero stored rows that contain a raw email, phone, card, national id or secret (scan the exported JSON with the cleaner's patterns).

## Honest limits

- The built-in embedder is lexical (hashed character n-grams). It matches spelling and dialect overlap, not meaning. If C does not beat B on paraphrase items, plug in a neural embedder behind `Embedder` and re-run; do not tune thresholds on the held-out fold.
- `minRetrievalCosine` (0.55) and the quality weights are starting values. Tune them on the training folds only.
- Learning shows over time. Also run a "week of use" simulation: replay 200 accepted answers from one synthetic user and check that accuracy on that user's own held-out items rises while other users' items do not drop.
