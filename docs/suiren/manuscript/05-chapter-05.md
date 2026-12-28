# Chapter 5: Concurrency Without Shared-Mutable Chaos

*Part II: Deterministic State & Single-Node Correctness*

::: lecture
## Lecture Notes: Thread Safety, Race Conditions, and Explicit Concurrency

A single-node Java server handles many client requests at the same time on different threads. If two threads call `reserve(1)` on the same item when stock is `1`, both threads can read `stock == 1`, both decide the reservation is valid, and both write `stock = 0`—overselling inventory by one unit. That bug is a **race condition** (specifically a *lost update* or *check-then-act* bug), and it often hides during single-threaded testing.

### Distilled Flint: Concurrency Basics in Java

1. **Critical section:** The small block of code that reads and updates shared state. Only one thread at a time should execute inside it.
2. **Mutual exclusion (`synchronized` / `ReentrantLock`):** Ensures only one thread enters a critical section at a time.
3. **Immutable objects:** An object whose state can never change after construction (like a Java `record`) is automatically thread-safe—multiple threads can read it freely with zero locks.
4. **Deadlock:** Two threads each hold one lock and wait forever for the other's lock. Prevented by acquiring locks in a single consistent order or keeping each lock scoped to one independent item/shard.

### The Object-Oriented Core: Patterns, Principles, and Consequences

* **Monitor Object Pattern:** Encapsulate both the mutable state *and* its lock inside the same class so external callers never have to remember to synchronize before calling it.
* **Least Contention & Narrow Scope:** Do not lock the entire inventory catalog to update one SKU. Isolate concurrency per item or per shard so unrelated SKUs execute in parallel.
* **Information Hiding (Parnas, 1972):** Never return a mutable reference from inside a lock; return an immutable `record` memento before releasing the lock.
* **No Side Effects Inside Locks:** Never perform network calls, disk flushes, or logging I/O while holding a lock; slow I/O turns a fast critical section into a bottleneck.

### Design Heuristic to Remember

> Protect every piece of mutable state behind a single owner that holds its own lock, keep the critical section tiny and free of I/O, and share only immutable records across threads.

### Failure Modes in the Wild

| Mistake | Named Principle or Smell Violated | What Happens in Production | Better Discipline |
| :--- | :--- | :--- | :--- |
| Updating `int stock` without synchronization | **Lost Update** / Race condition | Inventory oversells under concurrent load | Serialize mutations through a **Monitor Object** |
| Global lock across all SKUs | Coarse-grained locking | Throughput collapses as traffic grows | Lock per item/shard so unrelated work runs in parallel |
| Holding a lock during a gRPC call | Lock convoy / deadlock risk | Slow network stalls every waiting thread | Do network I/O outside the critical section |
| Returning mutable `Map` from getter | Broken **Information Hiding** | Callers mutate state outside the lock | Return immutable `record` snapshots |

### Architecture Seam Sketch


![Figure 5.1: Fine-grained per-SKU Monitor Object locking for parallel throughput.](../figures/ch05-concurrency-lock-scope.svg)
```text
Thread A ---> [ lock(SKU-1) ] ---> read -> validate -> update -> snapshot record ---> [ unlock ]
Thread B ---> [ waits for SKU-1 ]
Thread C ---> [ lock(SKU-2) ] ---> runs in parallel (no contention with SKU-1)
```

### Distilled Mechanics: Thread Interleaving and Lock Convoys

A **check-then-act** race condition happens when two threads interleave between reading `availableQuantity` and writing the updated value. In a single-threaded test, Thread 1 always finishes before Thread 2 begins, so the bug stays hidden.

![Figure 5.2: Check-then-act race condition vs. synchronized Monitor Object.](../figures/ch05-thread-interleaving.svg)

Keep locks **scoped to the owning SKU or shard** and **free of network or disk I/O**. Holding a `synchronized` lock across a slow gRPC call creates a **lock convoy** where every other thread piles up waiting on the socket instead of doing useful work.

### Check Your Intuition
*(Answers and reasoning appear in Appendix B.)*
1. Why is an immutable Java `record` safe to share across 100 threads without any `synchronized` keyword?
2. What happens to throughput if you put `synchronized` on a method that makes a slow network call?
3. Why does a single-threaded unit test rarely catch a race condition?

### Further Reading & References
* Goetz, B., Peierls, T., Bloch, J., Bowbeer, J., Holmes, D., & Lea, D. (2006). *Java Concurrency in Practice*. Addison-Wesley. (Monitor Object and lock scoping.)
* Oracle. (n.d.). *The Java Tutorials: Concurrency*. <https://docs.oracle.com/javase/tutorial/essential/concurrency/>
:::

## Cleanroom Brief
Ensure concurrent reservation requests against the same SKU remain strictly serializable without overselling or deadlocking.

## Invariants
- Under N concurrent threads reserving 1 unit from stock K (N > K), exactly K succeed and N - K fail.
- Final stock never drops below zero and matches `initial - accepted`.

## Portable Prompt Contract
```text
Task: Make concurrent reservations safe on a single node without leaking locks or returning mutable state.

Invariants:
- Under N concurrent threads reserving 1 unit from stock K (N > K), exactly K succeed and N - K fail.
- Final stock never drops below zero and matches `initial - accepted`.

Constraints:
- Java 21, Spring Boot 4.2.1, explicit @Configuration / SmartLifecycle wiring.
- Immutable record mementos, sealed outcomes, "Ask, Don't Tell".
- Zero Lombok, zero reflection, zero *Utils/*Helper/*Common classes.
- Do not modify grading tests to make them pass.

Verification:
- Run `mvn -B -fae clean verify` and report test, PMD, and JaCoCo status.
```

## Prompt Clinic (Common Trap)
LLMs often wrap a non-thread-safe `HashMap` inside `Collections.synchronizedMap` and assume compound check-then-act logic is now atomic.

## Tiered Hints
1. Guard compound check-and-deduct logic inside a single critical section.
2. Keep locks private inside the owning object; never lock on `String` literals or external parameters.
3. Use `CountDownLatch` in tests to force threads to collide simultaneously.

## Verification Gate
Run `mvn -B -fae clean verify` and confirm all tests pass, PMD reports zero violations, and JaCoCo meets the repository thresholds.
