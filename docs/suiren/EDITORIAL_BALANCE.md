# Suiren Editorial Balance

This report tracks the manuscript's instructional-to-exercise word balance. Counts are produced by `python build/chapter-balance.py` from `docs/suiren`; the ratio is instructional words divided by exercise words.

## Counting rules

- Instructional prose is prose inside a chapter's `::: lecture` container before `Check Your Intuition`, including worked-example explanations, explanatory bullets, and table text.
- Exercise prose includes `Check Your Intuition`, cleanroom briefs, invariants, prompt clinics, tiered hints, verification instructions, and repeated portable prompt contracts. Text-fenced prompt contracts are counted wherever they recur.
- Exclude headings, references, figure lines/captions, all non-text fenced blocks (including Java, `.proto`, shell, and ASCII diagrams), and appendix answers.
- A foundations chapter has no historical baseline; its first count is reported after drafting. Baseline values for existing chapters are preserved here so later revisions are comparable.

## Existing chapter baseline

Measured before the Part I editorial expansion. The baseline confirms the section-specific imbalance; Chapter 1 is already above the target band, while Chapters 2–12 do not meet the 3:1–4:1 target.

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

Measured after all four foundations chapters and Chapters 1–12 expansions. Foundations chapters have no historical baseline; all sixteen current chapters meet the 3:1–4:1 target under the same counting rules.

| Chapter | Baseline instructional / exercise | Revised instructional words | Revised exercise words | Revised ratio |
| --- | ---: | ---: | ---: | ---: |
| Part I Foundations — The Network Is Not a Method Call | New | 1,178 | 301 | 3.91:1 |
| 1 — Why `main()` Breaks at the Network Boundary | 750 / 143 | 1,249 | 324 | 3.85:1 |
| 2 — Designing the `.proto` Seam Without Leaking State | 248 / 95 | 1,148 | 287 | 4.00:1 |
| 3 — Objects, Not Bags of Data | 157 / 139 | 897 | 264 | 3.40:1 |
| Part II Foundations — State Changes, Retries, and Recovery | New | 1,329 | 339 | 3.92:1 |
| 4 — Timeouts, Retries, and the Idempotency Discipline | 527 / 272 | 1,581 | 493 | 3.21:1 |
| 5 — Concurrency Without Shared-Mutable Chaos | 488 / 277 | 1,406 | 463 | 3.04:1 |
| 6 — Durability Through Snapshots and Mementos | 424 / 262 | 1,767 | 520 | 3.40:1 |
| Part III Foundations — Liveness, Ownership, and Flow | New | 1,810 | 548 | 3.30:1 |
| 7 — Explicit Lifecycle and Graceful Shutdown | 358 / 247 | 1,825 | 543 | 3.36:1 |
| 8 — Service Discovery and Shard Routing | 411 / 253 | 1,422 | 474 | 3.00:1 |
| 9 — Bidirectional Streaming and Backpressure | 429 / 232 | 1,588 | 498 | 3.19:1 |
| Part IV Foundations — Evidence, Operations, and Limits | New | 1,361 | 374 | 3.64:1 |
| 10 — Observability: Logs, Metrics, and Trace Context | 377 / 273 | 1,686 | 483 | 3.49:1 |
| 11 — Automated Architecture Gates (PMD, JaCoCo, and Tests) | 343 / 271 | 1,359 | 428 | 3.18:1 |
| 12 — Capstone: Integrating the Resilient Inventory Mesh | 353 / 277 | 1,924 | 593 | 3.24:1 |

All 16 chapters now have revised counts. The numeric target is checked alongside technical accuracy and teaching quality; it is not a substitute for either.