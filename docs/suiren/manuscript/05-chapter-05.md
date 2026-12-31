# Chapter 5: Concurrency Without Shared-Mutable Chaos

*Part II: Deterministic State & Single-Node Correctness*

::: lecture
## Learning Objectives

After this chapter, you should be able to identify the linearization point for a per-SKU mutation, explain the visibility guarantee provided by its concurrency primitive, design a deterministic overlap test, and distinguish immutable snapshots from deeply immutable object graphs.

## Lecture Notes: Interleavings and State Ownership

A single-node server can execute several RPC handlers at once. Imagine `SKU-42` has one available unit. Two threads each execute the informal sequence “read stock; if it is at least one, subtract one; save the result.” An unsafe interleaving is:

| Time | Thread A | Thread B | Visible stock |
| :--- | :--- | :--- | ---: |
| 1 | Reads 1 | — | 1 |
| 2 | — | Reads 1 | 1 |
| 3 | Decides its request can succeed | — | 1 |
| 4 | — | Decides its request can succeed | 1 |
| 5 | Writes 0 and reports success | — | 0 |
| 6 | — | Writes 0 and reports success | 0 |

Two callers were told they obtained the one available unit. The final integer looks plausible, but the history is not equivalent to any legal serial ordering. The defect is not that `int` addition is imprecise; it is that the read-check-write decision was not one atomic transition.

### Distilled Mechanics: Atomicity, Visibility, and Immutability

* **Atomicity:** Other operations must not observe or interleave with a partially completed invariant check and update. The operation has a linearization point at which it takes effect as one indivisible transition for that SKU.
* **Visibility:** A synchronization primitive establishes both exclusion and memory-ordering rules. A monitor unlock happens-before a later lock on the same monitor; concurrent collection operations provide their documented per-key guarantees. Do not infer visibility from timing or from a field being `private`.
* **Immutable values:** An object is safe to share only if its reachable state cannot be mutated through it. A record makes its component fields final, but a record containing a mutable `List` is not deeply immutable unless it copies or wraps the list appropriately.
* **Critical-section scope:** Protect the smallest shared invariant that must change together. Independent SKUs can proceed concurrently in the in-memory implementation; two writes to one SKU must serialize.
* **Deadlock discipline:** If an operation needs multiple locks, acquire them in one documented order or redesign the ownership boundary. A single per-SKU atomic update avoids inventing cross-SKU lock ordering for one-SKU commands.

### Worked Example: The Workshop's In-Memory Transition

The current `InMemoryInventoryStore` delegates stock movement to `InventoryStockMutator`. That mutator calls `ConcurrentMap.compute(sku, ...)`; within the per-key computation it reads the prior immutable `InventorySnapshot`, validates version and available stock, and returns either the old snapshot or a new one. The computation is the per-SKU state-transition boundary. Other SKU keys can update independently, subject to brief internal map coordination.

Idempotency adds another coordination dimension. `IdempotencyTracker` uses 64 striped locks for its internal command keys. Matching commands share a stripe and serialize; unrelated commands may also collide on a stripe and serialize even when their SKUs differ. The exact composite key in the workshop includes operation and payload, so a changed-payload reuse of the same caller key can take another stripe and still does not become a conflict. Chapter 4 described this limitation; do not infer a key-conflict guarantee from the lock.

The call order is deliberate. `InventoryStockMutator` first builds a canonical internal string from movement, URL-safe Base64 SKU, quantity, expected version, and URL-safe Base64 caller key. `executeOnce` acquires the stripe for that key. On a new key, its supplier calls `ledger.compute(sku, ...)`; on a matching successful retry, it returns the saved `Duplicate` result without entering the map computation again. Two distinct commands for the same SKU can hold different stripes, but `compute` serializes their mapping function for that SKU. Distinct SKUs may update concurrently, although retry-key stripe collisions and the map's internal coordination can cause contention.

The mapping function must remain short and local. It reads one immutable snapshot, checks the version and available balance, and returns a replacement snapshot or the existing value. It does not call the registry, write the journal, or wait on a remote peer. `ConcurrentHashMap` documents that competing updates may block while a computation runs, so the callback should be short and must not try to update another mapping in the same map. `ConcurrentMap`'s memory-consistency rule safely publishes an object inserted by one thread to a later retrieval by another; it does not make a mutable object graph safe after publication. This is why immutable snapshots and a per-key atomic operation complement rather than replace each other.

After a mutation, the store returns an immutable `InventorySnapshot`, not its mutable ledger. Its current components—strings, primitive quantities/version, and `Instant`—are immutable values. `InventoryProductMutator.list` creates a sorted stream result rather than returning the mutable map. Returning a live `Map` or a list that aliases internal mutable state would let callers bypass the owner after a lock or compute operation ends.

![Figure 5.1: Per-SKU atomic state transitions serialize one SKU; unrelated keys may proceed concurrently but can contend.](../figures/ch05-concurrency-lock-scope.svg)

### Lock Scope Is a Correctness and Performance Choice

A monitor object can protect state, but it does not automatically make a compound operation atomic if the code releases the monitor between reading and writing. `Collections.synchronizedMap` makes individual map calls synchronized; a sequence of `get`, conditional check, and `put` still needs an enclosing synchronization protocol. Prefer a state-owning method that performs the complete invariant transition.

Do not make a network call while holding an inventory lock. If the remote peer is slow, all operations waiting on that lock wait too. Disk I/O is subtler. The in-memory store can keep its per-SKU compute short and free of I/O. The current `PersistentInventoryStore` uses one commit lock around every mutation and holds it while writing the snapshot. That coarse choice prevents two persistence writes from publishing snapshots out of order, but serializes unrelated SKUs and puts file latency in the critical section. Moving disk I/O outside the lock is not a free optimization: a sequence number, ordered writer, immutable commit queue, or another protocol must preserve snapshot order and acknowledgment semantics.

### Deterministic Concurrency Tests

Avoid `Thread.sleep` as a synchronization mechanism. A sleep only makes a schedule more likely; it does not prove that two handlers reached the vulnerable region together. A test can use a `CountDownLatch` as a start gate so all worker tasks are ready before the test releases them, then collect results with bounded `Future.get` calls. For a deliberately unsafe two-step implementation, a test-only collaborator or injected barrier at the read/validate boundary can force the exact interleaving. Do not add a production hook merely to make a test pass.

Use a unique idempotency key for each independent reservation in the oversell test. With stock `K = 7` and `N = 20` concurrent one-unit commands, exactly seven should be `Applied`, thirteen should be rejected, and the final available balance should be zero. If all 20 requests share one key and payload, the test asks a different question: whether one logical command is applied once and duplicates are recognized. Test those invariants separately.

For durable mode, the commit lock changes the concurrency profile: all mutations on the store serialize, including distinct SKUs. This makes its snapshot write order simple but may limit throughput. A test should assert the intended state/result contract, not assume a particular lock implementation or thread schedule.

### Failure Modes and Design Responses

| Mistake | Observable effect | Better discipline |
| :--- | :--- | :--- |
| Separate stock read from conditional write | Both callers may report success against one unit | Put check and transition in one per-key atomic operation |
| Assume a record is deeply immutable | A caller can mutate an aliased collection after publication | Defensively copy mutable components or use immutable values |
| Use one global in-memory lock for every SKU | Unrelated work waits unnecessarily | Match lock scope to the invariant boundary |
| Move persistence outside the commit lock without ordering | Older snapshots may replace newer state | Define ordered commits and acknowledgment before narrowing the lock |
| Reuse one key for independent concurrent commands | Correct deduplication may turn intended operations into replays | Give each logical command its own stable key |

![Figure 5.2: A controlled interleaving demonstrates check-then-act failure and its atomic alternative.](../figures/ch05-thread-interleaving.svg)

### Trade-Offs and Limits

Per-SKU atomicity does not make a multi-SKU transfer atomic; that operation needs a larger transaction boundary or a saga-like business protocol. A striped lock array bounds lock-object count but introduces harmless contention between unrelated keys that map to one stripe. A global durable commit lock is easier to reason about than an ordered asynchronous journal, but its throughput and failure behavior must be explicit. Deterministic unit tests can establish the state invariant under selected schedules; they do not prove scheduler fairness, performance under production load, or cross-process coordination.

### Recap

- The read, validation, and state change must share one linearization boundary.
- The in-memory workshop uses per-SKU `ConcurrentMap.compute` and striped retry-key locks.
- Records are only shallowly immutable; snapshots must not leak mutable aliases.
- Use start gates and barriers, not sleeps, and distinct keys for independent operations.
- Durable mode's global commit lock preserves current write order but serializes mutations and includes I/O.

### Further Reading & References
* Goetz, B., Peierls, T., Bloch, J., Bowbeer, J., Holmes, D., & Lea, D. (2006). *Java Concurrency in Practice*. Addison-Wesley.
* Oracle. (n.d.). *The Java Tutorials: Concurrency*. <https://docs.oracle.com/javase/tutorial/essential/concurrency/>
* Oracle. (n.d.). *ConcurrentHashMap (Java SE 21)*. <https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/concurrent/ConcurrentHashMap.html>
* Oracle. (n.d.). *The Java Language Specification, §17.4.5: Happens-before Order*. <https://docs.oracle.com/javase/specs/jls/se21/html/jls-17.html#jls-17.4.5>
:::

## Check Your Intuition
*(Answers and reasoning appear in Appendix B.)*

1. What does an immutable record protect, and what can still be mutable through one of its components?
2. What happens to throughput when unrelated SKUs share a global lock around a slow operation?
3. Why is a single-threaded test insufficient evidence for a check-then-act invariant?
4. Why must the oversell test use distinct keys for independent reservations, and what should a shared-key test establish instead?

## Cleanroom Brief

Make concurrent inventory transitions linearizable per SKU without exposing mutable ledger state or introducing an unnecessary global in-memory lock.

## Invariants

- With stock `K = 7` and `N = 20` independent one-unit commands using distinct keys, exactly seven succeed, thirteen are rejected, and final available stock is zero.
- A repeated identical command with one stable key applies once and returns a duplicate/replay result on later attempts.
- No returned snapshot or collection allows a caller to mutate the store's internal state.

## Portable Prompt Contract
```text
Task: Make inventory transitions safe under concurrent single-node requests and explain the linearization point.

Invariants:
- With stock K = 7 and N = 20 independent one-unit commands using distinct keys, exactly seven succeed and thirteen are rejected.
- A repeated identical command with one stable key applies once.
- Returned values do not expose mutable store state.

Constraints:
- Java 21, explicit state ownership, immutable boundary mementos, no reflection or Lombok.
- Keep network and file I/O out of the in-memory critical section; explain durable-mode ordering separately.
- Do not use Thread.sleep or modify grading tests to force a desired result.

Verification:
- Use a deterministic start gate, assert outcomes and final quantity, and separately test same-key replay.
```

## Applied Exercise: Design Two Tests, Not One

Write one test for independent concurrent commands: seed seven units, create twenty workers with distinct keys, release them from a latch, and verify seven applied outcomes, thirteen rejections, and zero available units. Write a second test with one stable key and identical payload and verify one state transition plus duplicate responses. Explain which test would fail if key replay were mistaken for independent concurrency. Do not assert which worker wins.

## Prompt Clinic (Common Trap)

Wrapping a map in a synchronized wrapper does not make a multi-call read-check-write sequence atomic. Likewise, adding `synchronized` to a method that performs disk or network I/O can turn unrelated requests into a queue behind a slow operation.

## Tiered Hints

1. Put the complete invariant check and state replacement in the same per-SKU atomic operation.
2. Separate independent command keys from duplicate retries; use a start latch and bounded waits rather than sleeps.
3. Return immutable snapshots and account for mutable components inside records.

## Verification Gate

Run the focused concurrency tests repeatedly using deterministic coordination, then run `mvn -B -fae clean verify` when the implementation is complete. Report actual tests and JaCoCo thresholds; a finite test suite is evidence for its scenarios, not a proof of all schedules.
