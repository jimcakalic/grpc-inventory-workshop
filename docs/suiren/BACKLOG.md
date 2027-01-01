# Suiren Documentation Completion Backlog

Historical editorial completion checklist for the original four-part expansion through Chapter 12 and its companion `suiren-starter`. Its whole-book integration checkpoint refers to that earlier scope, not the later Chapters 13–15 expansion or its outstanding verification; the remaining notes document the validation and rendering limitations at that checkpoint.

## Part I — From Procedural Java to Wire Contracts

- [x] Measure and record the original per-chapter instructional/exercise counts with a reproducible counting method.
- [x] Add the unnumbered Part I foundations chapter on local/remote calls, data boundaries, uncertainty, types, and the starter learning path.
- [x] Provide the public starter clone location and accurately explain its intentionally red Chapter 1 baseline and actual PMD/JaCoCo setup.
- [x] **Chapter 1:** Expand the lookup trace and map each unchanged contract test to its observable outcome.
- [x] **Chapter 1:** Establish an evidence-based coverage check after the lookup exercise and keep it active as later code and tests grow.
- [x] **Chapter 2:** Explain Protobuf defaults, presence, compatibility, mapping direction, and a worked reservation contract.
- [x] **Chapter 3:** Explain aggregate ownership, command and memento invariants, SKU validation, and exhaustive switch limits.
- [x] Update foundations and Chapter 1–3 questions and Appendix B answers; record revised Part I ratios.

## Part II — Deterministic State & Single-Node Correctness

- [x] Add the unnumbered Part II foundations chapter on delivery attempts, idempotency, concurrency, and local recovery.
- [x] **Chapter 4:** Explain replay/conflict/retention, retry budgets, at-most-once attempt limits, and the current composite-key behavior.
- [x] **Chapter 5:** Explain per-SKU atomic transitions, visibility, shallow immutability, deterministic tests, and distinct request keys.
- [x] **Chapter 6:** Define stock-plus-retry snapshot ordering, write-failure behavior, and filesystem durability limits.
- [x] Update Part II questions, Appendix B reasoning, diagrams, and measured ratios.

## Part III — Distributed Coordination, Streaming & Backpressure

- [x] Add the unnumbered Part III foundations chapter on lifecycle, ownership/discovery, TTL failure detection, and flow-control directions.
- [x] **Chapter 7:** Explain phase ordering, partial startup, readiness, admission/drain/flush ordering, and the limits of configured shutdown bounds.
- [x] **Chapter 8:** Explain the actual resolver/picker paths, topology agreement, TTL staleness, data movement, and fencing limits.
- [x] **Chapter 9:** Distinguish inbound credits from outbound readiness, describe remaining buffers, and define cancellation/terminal cleanup.
- [x] Update Part III questions, Appendix B reasoning, diagrams, prompt entries, and measured ratios.

## Part IV — Observability, Quality Gates & Capstone

- [x] Add the unnumbered Part IV foundations chapter on evidence scope, telemetry, and staged migration.
- [x] **Chapter 10:** Document actual metadata precedence, MDC cleanup, meter IDs/tags, cardinality, and timeout semantics.
- [x] **Chapter 11:** Distinguish the fresh starter's report-only JaCoCo, the learner's Chapter 1 floor, and the workshop's enforced per-module gates.
- [x] **Chapter 12:** Reconcile the actual reactor, multiplexed request path, local recovery, SSE updates, and migration route.
- [x] Update both appendices, Part IV visuals, prompt entries, and all 16 revised ratios.

## Earlier whole-book integration checkpoint

- [x] Update both explicit build input lists and the main-matter boundaries for the new foundations chapters without redesigning the deferred footer.
- [x] Check all chapter and figure references, image-prompt entries, the 57-question answer mapping, and all 16 revised instructional/exercise ratios.
- [x] Reconcile the complete table of contents, book README, appendices, and migration path from the starter to the workshop reactor.
- [x] Build PDF and DOCX through both entry points and inspect heading order, cover/contents, footer section metadata, and embedded assets.

## Validation notes

- Both Bash and PowerShell build entry points completed for PDF and DOCX. The Bash entry point was run from the repository root.
- DOCX structure preserves the cover, front-matter, and main-matter sections; heading extraction confirms foundations, numbered chapters, and appendices appear in order.
- The PDF extraction shows the cover on page 1 and Roman-numbered contents on page 2. A page-by-page visual review of all footer placements was not completed.
- WeasyPrint reports three unsupported CSS properties. DOCX contains 30 media entries but warns that `rsvg-convert` is unavailable for SVG PNG fallbacks; compatibility with viewers requiring PNG fallback was not visually checked.
- The counting script reports instructional/exercise ratios; counts are recorded in `EDITORIAL_BALANCE.md`. The editorial minimum is 3:1, with no upper limit that requires removing useful teaching material.