# Chapter 12: Capstone: Integrating the Resilient Inventory Mesh

*Part IV: Observability, Quality Gates & Capstone Synthesis*

::: lecture
## Lecture Notes: Putting Every Seam Together

In Chapters 1 through 11, you built and defended one discipline at a time: network boundary adapters, `.proto` contracts, encapsulated aggregates, idempotency, thread safety, atomic snapshots, explicit lifecycles, shard routing, backpressure, observability, and automated quality gates.

A capstone is not about writing lots of new code. It is about verifying that **every piece works together cleanly under failure**—without leaking responsibilities across module boundaries.

### Distilled Flint: End-to-End Architecture Checklist

1. **Boundary purity:** Zero `com.google.protobuf.*` or `io.grpc.*` imports inside domain packages.
2. **Idempotency & concurrency:** Duplicate and concurrent writes produce exact, deterministic outcomes.
3. **Recovery:** Restarting a shard restores stock balances and idempotency history intact.
4. **Routing & lifecycle:** Clients discover live shards, deregister cleanly on stop, and shut down without leaked threads.
5. **Observability:** Correlation IDs appear across client, registry, and shard logs.

### The Object-Oriented Core: Whole-System Cohesion

* **Cohesion Across Modules:** Each Maven module (`common-grpc`, `grpc-transport`, `registry`, `inventory-server`, `inventory-client`) has one clear job and explicit dependencies.
* **Conceptual Integrity (Brooks, 1995):** A well-designed system feels like it was built from one coherent set of principles—not a patchwork of mismatched patterns and quick hacks.
* **Human-in-Command Engineering:** Whether you wrote the code by hand or paired with an AI agent, you own the final diff, the trade-offs, and the verification evidence.

### Design Heuristic to Remember

> A resilient distributed system is rarely one clever trick. It is a series of small, honest boundaries that keep failing locally instead of collapsing globally.

### Failure Modes in the Wild

| Mistake | Named Principle or Smell Violated | What Happens in Production | Better Discipline |
| :--- | :--- | :--- | :--- |
| Testing only the happy path | Incomplete verification | System fails the first time a shard restarts | Test duplicates, timeouts, restarts, and concurrency end-to-end |
| Letting modules import each other in cycles | Acyclic Dependencies Principle | Changes cascade everywhere | Keep module dependency graph strictly acyclic |
| Shipping with unreviewed AI patches | Unverified delegation | Subtle invariant drift slips into production | Review diffs against invariants and run `mvn verify` |

### Architecture Seam Sketch


![Figure 12.1: End-to-end resilient inventory mesh across acyclic Maven modules.](../figures/ch12-capstone-mesh.svg)
```text
[ inventory-client ] ---> [ ShardRouter + Registry ] ---> [ inventory-server (Shards) ]
   (idempotent cmd,          (TTL heartbeats,                 (Monitor Object, ACL,
    correlation ID)           SmartLifecycle)                  atomic SnapshotStore)
```

### Distilled Mechanics: Tracing One `ReserveStock` Request End-to-End

Putting the entire architecture together means every invariant has a **single home** along the request path. When something breaks, you know immediately which seam owns the behavior.

![Figure 12.2: End-to-end ReserveStock ownership map.](../figures/ch12-end-to-end-trace.svg)

From client (`idempotencyKey`, `correlationId`) through `ShardRouter`, gRPC interceptors, the ACL boundary adapter, the Monitor-guarded `InventoryItem`, and atomic `SnapshotStore`, no single class carries two unrelated reasons to change.

### Check Your Intuition
*(Answers and reasoning appear in Appendix B.)*
1. Trace one `ReserveStock` call from the client through routing, interceptor, ACL adapter, aggregate, and snapshot store. Where does each invariant live?
2. Which single change would you make if you needed to replace file-based snapshots with a relational database tomorrow?
3. What does *conceptual integrity* mean when you review a pull request built by multiple people (or AI agents)?

### Further Reading & References
* Brooks, F. P. (1995). *The Mythical Man-Month* (Anniversary ed.). Addison-Wesley. (Conceptual Integrity.)
* Martin, R. C. (2003). *Agile Software Development, Principles, Patterns, and Practices*. Pearson. (Acyclic Dependencies Principle.)
:::

## Cleanroom Brief
Bring all modules together and prove end-to-end resilience across duplicate requests, concurrent contention, shard restart recovery, and graceful shutdown.

## Invariants
- All module boundaries remain acyclic and free of leaked wire types.
- End-to-end tests pass across restart, retry, and concurrent load scenarios.

## Portable Prompt Contract
```text
Task: Wire and verify the complete multi-module `grpc-inventory-workshop` system end-to-end.

Invariants:
- All module boundaries remain acyclic and free of leaked wire types.
- End-to-end tests pass across restart, retry, and concurrent load scenarios.

Constraints:
- Java 21, Spring Boot 4.2.1, explicit @Configuration / SmartLifecycle wiring.
- Immutable record mementos, sealed outcomes, "Ask, Don't Tell".
- Zero Lombok, zero reflection, zero *Utils/*Helper/*Common classes.
- Do not modify grading tests to make them pass.

Verification:
- Run `mvn -B -fae clean verify` and report test, PMD, and JaCoCo status.
```

## Prompt Clinic (Common Trap)
LLMs often add quick cross-module shortcuts to wire an end-to-end test, breaking the clean dependency graph you spent eleven chapters protecting.

## Tiered Hints
1. Verify each module's `pom.xml` dependencies stay minimal and acyclic.
2. Run restart and concurrency tests multiple times to flush out flakiness.
3. Review your final `git diff` against every invariant before marking the capstone complete.

## Verification Gate
Run `mvn -B -fae clean verify` and confirm all tests pass, PMD reports zero violations, and JaCoCo meets the repository thresholds.
