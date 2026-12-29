# Suiren Documentation Completion Backlog

Proposed checklist for completing the manuscript and its companion `suiren-starter` incrementally. Items remain open until implemented and verified.

## Front matter

- [ ] Provide a usable clone/archive location and explain the expected red baseline.

## Chapters

- [ ] **Chapter 1:** Verify the unary adapter walkthrough against the unchanged contract tests.
- [ ] **Chapter 2:** Make protobuf extension and adapter directions explicit and runnable.
- [ ] **Chapter 3:** Validate record invariants and SKU ownership in the aggregate examples.
- [ ] **Chapter 4:** Add idempotency conflict behavior; correct delivery-guarantee claims.
- [ ] **Chapter 5:** Specify per-SKU concurrency tests with distinct request keys.
- [ ] **Chapter 6:** Define snapshot ordering and filesystem durability limitations.
- [ ] **Chapter 7:** Explain lifecycle ordering, partial startup, and bounded draining.
- [ ] **Chapter 8:** Introduce module extraction, discovery, ownership, and fencing limits.
- [ ] **Chapter 9:** Distinguish inbound credits from outbound readiness and bounded queues.
- [ ] **Chapter 10:** Document concrete correlation, MDC, and bounded-cardinality metrics.
- [ ] **Chapter 11:** Implement and explain enforceable PMD and JaCoCo gates.
- [ ] **Chapter 12:** Reconcile the capstone reactor, exercises, diagrams, and end-to-end verification.

## Appendices and build

- [ ] Correct answers, fix cross-platform document builds, and validate assets and output formats.