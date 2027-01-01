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

Measured after the four foundations chapters and subsequent chapter expansions. Foundations and Chapters 13–15 have no historical baseline; all nineteen chapters in this snapshot meet the 3:1 minimum under the same counting rules.

| Chapter | Baseline instructional / exercise | Revised instructional words | Revised exercise words | Revised ratio |
| --- | ---: | ---: | ---: | ---: |
| Part I Foundations — The Network Is Not a Method Call | New | 1,317 | 301 | 4.38:1 |
| 1 — Why `main()` Breaks at the Network Boundary | 750 / 143 | 3,046 | 576 | 5.29:1 |
| 2 — Designing the `.proto` Seam Without Leaking State | 248 / 95 | 2,018 | 315 | 6.41:1 |
| 3 — Objects, Not Bags of Data | 157 / 139 | 1,828 | 281 | 6.51:1 |
| Part II Foundations — State Changes, Retries, and Recovery | New | 1,602 | 339 | 4.73:1 |
| 4 — Timeouts, Retries, and the Idempotency Discipline | 527 / 272 | 3,723 | 860 | 4.33:1 |
| 5 — Concurrency Without Shared-Mutable Chaos | 488 / 277 | 2,706 | 641 | 4.22:1 |
| 6 — Durability Through Snapshots and Mementos | 424 / 262 | 3,023 | 715 | 4.23:1 |
| Part III Foundations — Liveness, Ownership, and Flow | New | 1,709 | 548 | 3.12:1 |
| 7 — Explicit Lifecycle and Graceful Shutdown | 358 / 247 | 2,851 | 624 | 4.57:1 |
| 8 — Service Discovery and Shard Routing | 411 / 253 | 2,233 | 678 | 3.29:1 |
| 9 — Bidirectional Streaming and Backpressure | 429 / 232 | 3,193 | 800 | 3.99:1 |
| Part IV Foundations — Evidence, Operations, and Limits | New | 1,349 | 389 | 3.47:1 |
| 10 — Observability: Logs, Metrics, and Trace Context | 377 / 273 | 2,568 | 630 | 4.08:1 |
| 11 — Automated Architecture Gates (PMD, JaCoCo, and Tests) | 343 / 271 | 2,485 | 549 | 4.53:1 |
| 12 — Capstone: Integrating the Resilient Inventory Mesh | 353 / 277 | 3,208 | 593 | 5.41:1 |
| 13 — Server-Rendered Lookup and Live Inventory Snapshots | New | 3,059 | 895 | 3.42:1 |
| 14 — From a Local Process to a Container | New | 5,075 | 751 | 6.76:1 |
| 15 — Controlled Experiments With Chaos | New | 2,980 | 362 | 8.23:1 |

All 19 chapters have revised counts. The minimum is a diagnostic alongside technical accuracy and teaching quality, not a substitute for either.