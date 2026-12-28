# Chapter 6: Durability Through Snapshots and Mementos

*Part II: Deterministic State & Single-Node Correctness*

::: lecture
## Lecture Notes: Surviving Restarts Without Breaking Encapsulation

In-memory objects are fast, but RAM is volatile: the moment a server restarts, crashes, or deploys a new version, every in-memory map vanishes. To survive restarts, state must be written to **durable storage** (like disk or a database) and reloaded on startup.

A naive beginner writes `saveToFile(item.getStock(), item.getOrders())` inside the domain object itself, mixing file I/O directly into business logic. That makes the domain hard to test and tightly coupled to one storage format.

### Distilled Flint: Persistence Boundaries

1. **Snapshot / Memento:** A complete, immutable copy of an aggregate's state at a point in time, represented as a Java `record`.
2. **Atomic write (temp-file + rename):** Writing directly over an existing file risks leaving a half-written, corrupted file if the JVM crashes mid-write. Writing to a temporary file first and atomically renaming it prevents partial corruption.
3. **Repository port:** A narrow interface (`SnapshotStore`) that defines *what* persistence does (`save`, `load`) without exposing *how* (local disk, SQLite, Oracle, S3).

### The Object-Oriented Core: Patterns, Principles, and Consequences

* **Memento Pattern (Gamma et al., 1994):** Capture and restore an object's internal state without violating encapsulation. The aggregate exports an immutable `record` memento and can be reconstructed from one.
* **Dependency Inversion Principle (DIP) (Martin, 2003):** The domain depends on an abstract `SnapshotStore` interface, while the file-system adapter depends on the domain memento. You can swap disk for a database—or an in-memory fake in unit tests—with zero changes to domain logic.
* **Single Responsibility Principle (SRP) (Martin, 2003):** Domain objects enforce invariants; persistence adapters serialize and write bytes safely.
* **Open/Closed Principle (OCP) (Martin, 2003):** Adding a new storage backend means adding a new adapter class, not rewriting the aggregate.

### Design Heuristic to Remember

> Separate *what state must survive* (the immutable memento) from *how bytes reach disk* (the repository adapter).

### Failure Modes in the Wild

| Mistake | Named Principle or Smell Violated | What Happens in Production | Better Discipline |
| :--- | :--- | :--- | :--- |
| File I/O inside `InventoryItem` | **SRP**, **DIP** | Unit tests require real disk files; storage changes break domain code | Isolate persistence behind a `SnapshotStore` interface |
| Overwriting snapshot file directly | Durability / Atomicity | Crash mid-write leaves truncated, unreadable file | Write to temp file and move/rename atomically |
| Losing idempotency records on restart | **Idempotency** invariant | Retries after restart double-deduct stock | Include idempotency state in the persisted memento |

### Architecture Seam Sketch


![Figure 6.1: Atomic temp-file-to-rename snapshot persistence behind the SnapshotStore port.](../figures/ch06-atomic-snapshot.svg)
```text
[ InventoryItem ] --(export immutable memento)--> [ SnapshotStore interface ] <-- [ FileSnapshotStore ]
                                                                                    (temp file -> atomic rename)
```

### Distilled Mechanics: Crash-Safe Persistence

If a process crashes halfway through writing directly over `inventory.snap`, the operating system leaves behind a truncated, corrupted file—losing both stock balances and the idempotency ledger.

![Figure 6.2: In-place overwrite crash vs. atomic temp-file rename.](../figures/ch06-atomic-rename.svg)

Writing the full immutable `record` memento to a sibling temp file, flushing it to disk, and calling `Files.move(..., ATOMIC_MOVE, REPLACE_EXISTING)` ensures the filesystem switches from the old complete file to the new complete file in a single step.

### Check Your Intuition
*(Answers and reasoning appear in Appendix B.)*
1. Why must the idempotency ledger be saved inside the snapshot alongside the stock counts?
2. How does the **Memento pattern** let you persist an aggregate without adding public setters?
3. What happens if the JVM crashes halfway through writing directly to `inventory.snap`?

### Further Reading & References
* Gamma, E., Helm, R., Johnson, R., & Vlissides, J. (1994). *Design Patterns: Elements of Reusable Object-Oriented Software*. Addison-Wesley. (Memento.)
* Martin, R. C. (2003). *Agile Software Development, Principles, Patterns, and Practices*. Pearson. (SRP, OCP, DIP.)
:::

## Cleanroom Brief
Persist and restore aggregate state across process restarts using immutable `record` mementos and an atomic repository seam.

## Invariants
- Restarting the server restores exact stock balances and idempotency history.
- A simulated crash during save never corrupts the last good snapshot.

## Portable Prompt Contract
```text
Task: Implement durable snapshot save and restore behind a `SnapshotStore` interface using immutable record mementos.

Invariants:
- Restarting the server restores exact stock balances and idempotency history.
- A simulated crash during save never corrupts the last good snapshot.

Constraints:
- Java 21, Spring Boot 4.2.1, explicit @Configuration / SmartLifecycle wiring.
- Immutable record mementos, sealed outcomes, "Ask, Don't Tell".
- Zero Lombok, zero reflection, zero *Utils/*Helper/*Common classes.
- Do not modify grading tests to make them pass.

Verification:
- Run `mvn -B -fae clean verify` and report test, PMD, and JaCoCo status.
```

## Prompt Clinic (Common Trap)
LLMs often add Java reflection or Jackson `@JsonProperty` annotations directly onto domain aggregates instead of mapping cleanly inside the adapter.

## Tiered Hints
1. Keep serialization annotations out of the domain module.
2. Write to a sibling temp file, flush, and use `Files.move(..., ATOMIC_MOVE, REPLACE_EXISTING)`.
3. Test restart recovery by creating a fresh aggregate instance from the loaded memento.

## Verification Gate
Run `mvn -B -fae clean verify` and confirm all tests pass, PMD reports zero violations, and JaCoCo meets the repository thresholds.
