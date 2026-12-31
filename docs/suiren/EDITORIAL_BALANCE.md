# Suiren Editorial Balance

This report tracks the manuscript's instructional-to-exercise word balance. Counts are produced by `python build/chapter-balance.py` from `docs/suiren`; the ratio is instructional words divided by exercise words.

The editorial minimum is 3:1, not a maximum: a higher ratio does not require cutting useful explanation or adding exercises to lower it. Retain substantive teaching and existing exercises, avoid padding, and judge clarity and learning value alongside the counts.

## Counting rules

- Instructional prose is prose inside a chapter's `::: lecture` container before `Check Your Intuition`, including worked-example explanations, explanatory bullets, and table text.
- Exercise prose includes `Check Your Intuition`, cleanroom briefs, invariants, prompt clinics, tiered hints, verification instructions, and repeated portable prompt contracts. Text-fenced prompt contracts are counted wherever they recur.
- Exclude headings, references, figure lines/captions, all non-text fenced blocks (including Java, `.proto`, shell, and ASCII diagrams), and appendix answers.
- A foundations chapter has no historical baseline; its first count is reported after drafting. Baseline values for existing chapters are preserved here so later revisions are comparable.

## Existing chapter baseline

Measured before the Part I editorial expansion. Chapter 1 already exceeded the 3:1 minimum, while Chapters 2–12 fell below it.

| Chapter | Instructional words | Exercise words | Ratio |
| --- | ---: | ---: | ---: |
| 1 — Why `main()` Breaks at the Network Boundary | 750 | 143 | 5.24:1 |
| 2 — Designing the `.proto` Seam Without Leaking State | 248 | 95 | 2.61:1 |
| 3 — Objects, Not Bags of Data | 157 | 139 | 1.13:1 |
| 4 — Timeouts, Retries, and the Idempotency Discipline | 527 | 272 | 1.94:1 |
| 5 — Concurrency Without Shared-Mutable Chaos | 488 | 277 | 1.76:1 |
| 6 — Durability Through Snapshots and Mementos | 424 | 262 | 1.62:1 |
| 7 — Explicit Lifecycle and Graceful Shutdown | 358 | 247 | 1.45:1 |
| 8 — Service Discovery and Shard Routing | 411 | 253 | 1.62:1 |
| 9 — Bidirectional Streaming and Backpressure | 429 | 232 | 1.85:1 |
| 10 — Observability: Logs, Metrics, and Trace Context | 377 | 273 | 1.38:1 |
| 11 — Automated Architecture Gates (PMD, JaCoCo, and Tests) | 343 | 271 | 1.27:1 |
| 12 — Capstone: Integrating the Resilient Inventory Mesh | 353 | 277 | 1.27:1 |

## Revised counts

Measured after all four foundations chapters and Chapters 1–12 expansions and updated for subsequent edits. Foundations chapters have no historical baseline; all sixteen chapters in this snapshot meet the 3:1 minimum under the same counting rules.

| Chapter | Baseline instructional / exercise | Revised instructional words | Revised exercise words | Revised ratio |
| --- | ---: | ---: | ---: | ---: |
| Part I Foundations — The Network Is Not a Method Call | New | 1,196 | 301 | 3.97:1 |
| 1 — Why `main()` Breaks at the Network Boundary | 750 / 143 | 2,066 | 546 | 3.78:1 |
| 2 — Designing the `.proto` Seam Without Leaking State | 248 / 95 | 1,148 | 287 | 4.00:1 |
| 3 — Objects, Not Bags of Data | 157 / 139 | 1,138 | 251 | 4.53:1 |
| Part II Foundations — State Changes, Retries, and Recovery | New | 1,602 | 339 | 4.73:1 |
| 4 — Timeouts, Retries, and the Idempotency Discipline | 527 / 272 | 2,042 | 628 | 3.25:1 |
| 5 — Concurrency Without Shared-Mutable Chaos | 488 / 277 | 1,409 | 463 | 3.04:1 |
| 6 — Durability Through Snapshots and Mementos | 424 / 262 | 1,950 | 561 | 3.48:1 |
| Part III Foundations — Liveness, Ownership, and Flow | New | 1,869 | 548 | 3.41:1 |
| 7 — Explicit Lifecycle and Graceful Shutdown | 358 / 247 | 1,825 | 543 | 3.36:1 |
| 8 — Service Discovery and Shard Routing | 411 / 253 | 1,456 | 474 | 3.07:1 |
| 9 — Bidirectional Streaming and Backpressure | 429 / 232 | 2,046 | 623 | 3.28:1 |
| Part IV Foundations — Evidence, Operations, and Limits | New | 1,377 | 389 | 3.54:1 |
| 10 — Observability: Logs, Metrics, and Trace Context | 377 / 273 | 1,830 | 483 | 3.79:1 |
| 11 — Automated Architecture Gates (PMD, JaCoCo, and Tests) | 343 / 271 | 1,681 | 466 | 3.61:1 |
| 12 — Capstone: Integrating the Resilient Inventory Mesh | 353 / 277 | 2,387 | 593 | 4.03:1 |

All 16 chapters have revised counts. The minimum is a diagnostic alongside technical accuracy and teaching quality, not a substitute for either.