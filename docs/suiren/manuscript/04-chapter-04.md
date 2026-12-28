# Chapter 4: Timeouts, Retries, and the Idempotency Discipline

*Part II: Deterministic State & Single-Node Correctness*

::: lecture
## Lecture Notes: Why Networks Repeat Requests and How Idempotency Saves State

In Chapter 1, you saw that a network call can time out even when the server succeeded in processing it. When a client sees a timeout, the natural instinct is to **retry** the request. For a read-only lookup (`getStock`), retrying is safe. For a state-changing write (`reserveStock`), blind retrying is dangerous: if the first request actually deducted 5 units and only the reply was lost, the retry deducts another 5 units. That is the **duplicate delivery** problem.

### Distilled Flint: Idempotency Basics

1. **Idempotency:** An operation is *idempotent* if running it once and running it multiple times with the same inputs produces the exact same resulting state.
2. **Idempotency key:** A unique client-generated identifier attached to a mutating request (for example, a UUID or order-command ID).
3. **Outcome replay (caching the decision):** When the server processes a new key, it records `(idempotency_key -> outcome)` alongside the state change. If the same key arrives again, the server skips the mutation and replays the exact original outcome.
4. **Conflict detection:** If the same key arrives again with *different* arguments (for example, a different quantity or SKU), the server must reject it rather than silently pretending it succeeded.

### The Object-Oriented Core: Patterns, Principles, and Consequences

* **Command Pattern (Gamma et al., 1994):** Representing a reservation as an immutable `record` command (`ReserveCommand(key, sku, qty)`) makes it easy to inspect, hash, compare, and store its identity.
* **Single Source of Truth & Atomicity:** Checking the idempotency key and mutating stock must happen together as one atomic step inside the aggregate. Splitting the check and the update across two separate classes introduces a **race condition** (**Check-Then-Act** defect).
* **Single Responsibility Principle (SRP) (Martin, 2003):** The client decides *when* to retry (transport policy); the aggregate guarantees *safety* under duplicate keys (domain invariant).
* **Value Object Semantics:** Two commands with the same key and different payloads represent a caller bug; immutable Java `record` equality makes detecting payload mismatch explicit and bug-free.

### Design Heuristic to Remember

> Never rely on the network delivering a write exactly once. Give every write a unique key, record the outcome atomically with the state change, and replay that outcome on duplicate arrival.

### Failure Modes in the Wild

| Mistake | Named Principle or Smell Violated | What Happens in Production | Better Discipline |
| :--- | :--- | :--- | :--- |
| Retrying `reserve` without a key | Idempotency invariant | Customers are double-charged or stock is double-deducted | Require an `idempotency_key` on every mutation |
| Checking the key outside the lock/aggregate | **Check-Then-Act** race condition | Two concurrent retries both pass the check and mutate twice | Deduplicate inside the aggregate boundary |
| Returning `true` blindly on duplicate key | Contract honesty | Caller loses whether the original call succeeded or lacked stock | Store and replay the original **sealed outcome** |

### Architecture Seam Sketch


![Figure 4.1: Deterministic idempotency replay preventing double-deduction on retried writes.](../figures/ch04-idempotency-replay.svg)
```text
Reserve(key="K1", qty=2) [1st] ---> [ Aggregate / Ledger ] ---> deducts 2, saves K1 -> Reserved(8)
Reserve(key="K1", qty=2) [2nd] ---> [ Aggregate / Ledger ] ---> sees K1, replays Reserved(8)
```

### Distilled Mechanics: The Lost-ACK Ambiguity

Over an unreliable network, **at-most-once** delivery cannot be guaranteed without coordination because of the **Two-Generals / Lost-ACK** problem: when a client times out waiting for a reply to `Reserve(K1, qty=2)`, it cannot distinguish **Case A** (the request vanished before arriving) from **Case B** (the server deducted 2 units and the reply vanished on the return trip).

![Figure 4.2: Why at-most-once fails on an unreliable network.](../figures/ch04-lost-ack-ambiguity.svg)

Because the client must retry to make progress, **the server must be the authority on deduplication**. By storing `(idempotency_key -> (commandFingerprint, sealedOutcome))` atomically with the stock update, the server replays the exact original result on duplicate delivery and returns a **conflict outcome** if the same key ever arrives with a different payload.

### Check Your Intuition
*(Answers and reasoning appear in Appendix B.)*
1. Why is "at-most-once" delivery impossible over an unreliable network without sacrificing availability?
2. What should the server return if a client reuses `idempotency_key="K1"` with `qty=5` after previously sending `qty=2`?
3. Why must deduplication live on the server rather than relying only on the client not to retry?

### Further Reading & References
* Gamma, E., Helm, R., Johnson, R., & Vlissides, J. (1994). *Design Patterns: Elements of Reusable Object-Oriented Software*. Addison-Wesley. (Command.)
* Kleppmann, M. (2017). *Designing Data-Intensive Applications*. O'Reilly Media. (Idempotency and unreliable networks.)
* Martin, R. C. (2003). *Agile Software Development, Principles, Patterns, and Practices*. Pearson. (SRP.)
:::

## Cleanroom Brief
Make mutating inventory operations safe under duplicate delivery by enforcing idempotency keys and replayable outcomes.

## Invariants
- Replaying the same `idempotency_key` with the same payload returns the original outcome without double-deducting stock.
- Reusing an `idempotency_key` with a different payload returns a conflict outcome.

## Portable Prompt Contract
```text
Task: Implement idempotency tracking inside the reservation boundary so duplicate requests replay deterministically.

Invariants:
- Replaying the same `idempotency_key` with the same payload returns the original outcome without double-deducting stock.
- Reusing an `idempotency_key` with a different payload returns a conflict outcome.

Constraints:
- Java 21, Spring Boot 4.2.1, explicit @Configuration / SmartLifecycle wiring.
- Immutable record mementos, sealed outcomes, "Ask, Don't Tell".
- Zero Lombok, zero reflection, zero *Utils/*Helper/*Common classes.
- Do not modify grading tests to make them pass.

Verification:
- Run `mvn -B -fae clean verify` and report test, PMD, and JaCoCo status.
```

## Prompt Clinic (Common Trap)
LLMs frequently implement deduplication using an unbounded `HashSet` of keys that loses the original outcome and causes memory leaks.

## Tiered Hints
1. Store the immutable command fingerprint alongside its sealed outcome.
2. Check whether retries happen inside the client adapter rather than leaking into callers.
3. Think about what happens when two identical requests arrive concurrently.

## Verification Gate
Run `mvn -B -fae clean verify` and confirm all tests pass, PMD reports zero violations, and JaCoCo meets the repository thresholds.
