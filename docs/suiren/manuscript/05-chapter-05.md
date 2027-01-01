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

#### Worked Trace: A Stale Version at the Boundary

Consider a **new**, valid reservation command for a product currently at version 3. Its expected version is 2. Inside `ledger.compute`, `applyMovement` compares the positive expected version with the snapshot it actually reads. The versions differ, so it leaves that snapshot in the map and records a `VersionConflict` containing the expected and actual versions. An expected version of `0` disables this particular comparison; it does not disable stock validation or supply a concurrency guarantee. A matching unexpired successful retry follows the earlier replay path, before this computation, so do not treat this example as the behavior of every repeated command.

The mapping function must return the value to retain in the map, not the domain decision. The workshop uses a local `AtomicReference<InventoryMutationOutcome>` as a holder for that separate decision: the callback sets it, returns the old or replacement snapshot, and the supplier reads the outcome after `compute` returns. The holder is not the reason the stock transition is atomic; the map computation supplies the single-key transition boundary. A design with a different result-carrying mechanism could meet the same contract.

At the gRPC boundary, `InventoryMutationOutcomeMapper` maps this `VersionConflict` to `ABORTED`. For a unary operation, `InventoryMutationDispatcher.respondUnary` reports the status through `onError`; in the bidirectional multiplexed operation, `InventoryMultiplexedStream` places the status code in the correlated frame's `ErrorDetail`. That frame error is not itself a terminal status for the whole stream. `ABORTED` also does not tell a caller to repeat a mutation blindly: a caller needs to reread or reconcile and decide whether its intent remains valid under the version and idempotency contract.

In the pinned workshop, `InMemoryInventoryStoreTest.reservesAllocatesReleasesAndChecksVersions` checks that a stale command produces `VersionConflict`; `InventoryMutationOutcomeMapperTest.mapsEveryMutationOutcomeToStatusAndProductMementos` checks the mapping. `InventoryGrpcServiceTest.createsReplaysReleasesAndListsProducts` observes `ABORTED` for a stale **unary release**, while `InventoryMultiplexedStreamTest.countsOneAbortedFailureForTheMultiplexedFrameInsteadOfItsNestedCommand` checks the status in a reserve frame and associated failure count. These are separate assertions at different boundaries; they are not a real-network test or proof of every concurrent schedule. From the pinned workshop root, run:

```powershell
mvn -B -fae -pl inventory-server -am test '-Dtest=InMemoryInventoryStoreTest,InventoryMutationOutcomeMapperTest,InventoryGrpcServiceTest,InventoryMultiplexedStreamTest' '-Dsurefire.failIfNoSpecifiedTests=false'
```

For stronger state evidence, add your own test that takes a snapshot before a stale command and compares availability, reservations, and version afterward. Do not describe that proposed assertion as one of the assertions already made by the listed stale-version store test.

The workshop's newer working tree also contains `InMemoryInventoryStoreTest.leavesSnapshotUnchangedWhenReservationUsesStaleVersion`, which is **not** in the pinned revision. It creates ten units, reserves four at version 1, and captures a snapshot with six available, four reserved, zero allocated, and version 2. A new reservation with a different key and stale expected version 1 returns `VersionConflict(1, 2)`. Comparing the complete snapshot before and after the rejection checks all record components, including quantities and version. Run the same command above in a checkout containing that test to observe this additional assertion; the pinned checkout runs the original tests only. This is a deterministic single-threaded state check, not evidence for every concurrent interleaving, retry, or recovery scenario.

The mapping function must remain short and local. It reads one immutable snapshot, checks the version and available balance, and returns a replacement snapshot or the existing value. It does not call the registry, write the journal, or wait on a remote peer. `ConcurrentHashMap` documents that competing updates may block while a computation runs, so the callback should be short and must not try to update another mapping in the same map. `ConcurrentMap`'s memory-consistency rule safely publishes an object inserted by one thread to a later retrieval by another; it does not make a mutable object graph safe after publication. This is why immutable snapshots and a per-key atomic operation complement rather than replace each other.

After a mutation, the store returns an immutable `InventorySnapshot`, not its mutable ledger. Its current components—strings, primitive quantities/version, and `Instant`—are immutable values. `InventoryProductMutator.list` creates a sorted stream result rather than returning the mutable map. Returning a live `Map` or a list that aliases internal mutable state would let callers bypass the owner after a lock or compute operation ends.

![Figure 5.1: Per-SKU atomic state transitions serialize one SKU; unrelated keys may proceed concurrently but can contend.](../figures/ch05-concurrency-lock-scope.svg)

### Lock Scope Is a Correctness and Performance Choice

A monitor object can protect state, but it does not automatically make a compound operation atomic if the code releases the monitor between reading and writing. `Collections.synchronizedMap` makes individual map calls synchronized; a sequence of `get`, conditional check, and `put` still needs an enclosing synchronization protocol. Prefer a state-owning method that performs the complete invariant transition.

Do not make a network call while holding an inventory lock. If the remote peer is slow, all operations waiting on that lock wait too. Disk I/O is subtler. The in-memory store can keep its per-SKU compute short and free of I/O. The current `PersistentInventoryStore` uses one commit lock around every mutation and holds it while writing the snapshot. That coarse choice prevents two persistence writes from publishing snapshots out of order, but serializes unrelated SKUs and puts file latency in the critical section. Moving disk I/O outside the lock is not a free optimization: a sequence number, ordered writer, immutable commit queue, or another protocol must preserve snapshot order and acknowledgment semantics.

#### Comparing Coordination Boundaries

Suppose most commands independently reserve units of one SKU, but a new bundle command must reserve one unit of each of two SKUs **together or neither**, with no observer allowed to see a half-reserved bundle. Compare the following designs for a single process before choosing a storage technology:

| Boundary | What it can protect | Cost and limitation |
| :--- | :--- | :--- |
| Per-SKU atomic update | One SKU's complete check and replacement; independent SKUs can usually progress concurrently | A hot SKU still serializes; two separate updates do not make a bundle atomic, even if each succeeds individually |
| Fixed SKU lock stripes | One SKU, or a bundle if all participating stripes are held for the complete check and update and all relevant readers follow the same protocol | Bounded lock count but unrelated SKUs can collide; more stripes trade memory for less accidental contention. Acquire distinct stripes in a consistent order, deduplicate a shared stripe, and release safely to avoid deadlock |
| One global state lock | A bundle if every relevant reader and writer uses the lock and the implementation validates and commits both changes as one decision | Simple local ordering, but unrelated SKUs queue behind the slowest holder; handle errors without exposing partial updates |
| Transactional store | A multi-item transaction, if its isolation, constraints, commit, and recovery contract enforce the required invariant | Infrastructure, contention, abort/retry, and operational costs; verify isolation and failure semantics rather than assuming any database suffices |

For the independent workload, per-SKU computation is a reasonable starting point when its contention and durability meet the requirements; measure hot-key and collision behavior rather than predicting throughput from the lock count. The workshop's `inventory-server/src/main/java/com/workshop/inventory/server/domain/InventoryStockMutator.java` uses `ledger.compute` for a single SKU. Its `IdempotencyTracker.java` stripes are selected by internal *command key*, not SKU, so acquiring one of those locks is not the proposed bundle protocol. The fixed stripes coordinate duplicate commands as well as occasional unrelated collisions; they do not provide a multi-SKU transaction.

For a local bundle, an all-participant ordered SKU-lock protocol can provide atomic visibility only if no relevant access bypasses it and the two changes are staged or otherwise protected against partial failure. A reader requiring a consistent view of both SKUs must hold both distinct stripes across the entire observation; two separately locked reads can straddle a bundle commit and see a mixed-time view. The same principle applies to the global lock: hold it across the whole multi-item observation. Merely nesting two map computations is not that protocol; the `ConcurrentHashMap` guidance above cautions against updating another mapping from a computation. A shared global lock can be a defensible simpler choice at low contention, but it is not automatically restart-safe. The workshop's `PersistentInventoryStore.java` uses a global commit lock and snapshot write for its existing individual operations; it does not implement the proposed bundle operation. Cross-process or restart-safe atomicity needs an appropriate shared transactional boundary and recovery design, not just Java locks.

If the business can tolerate intermediate states instead of requiring an atomic bundle, a saga with explicit reservations, compensation, expiry, and reconciliation is another possible design. It changes the observable contract: compensation can fail or be delayed, so it is not a substitute for the stated no-partial-visibility invariant. Compare that change with the operational and contention cost of a transaction, and test the selected behavior at its actual boundary.

### Deterministic Concurrency Tests

Avoid `Thread.sleep` as a synchronization mechanism. A sleep only makes a schedule more likely; it does not prove that two handlers reached the vulnerable region together. A test can use a `CountDownLatch` as a start gate so all worker tasks are ready before the test releases them, then collect results with bounded `Future.get` calls. For a deliberately unsafe two-step implementation, a test-only collaborator or injected barrier at the read/validate boundary can force the exact interleaving. Do not add a production hook merely to make a test pass.

Use a unique idempotency key for each independent reservation in the oversell test. With stock `K = 7` and `N = 20` concurrent one-unit commands, exactly seven should be `Applied`, thirteen should be rejected, and the final available balance should be zero. If all 20 requests share one key and payload, the test asks a different question: whether one logical command is applied once and duplicates are recognized. Test those invariants separately.

A start gate makes the inputs ready before release; it does not force both workers to enter the state transition at the same instant or prove every possible schedule safe. Use at least as many worker threads as tasks waiting at the gate: otherwise queued tasks cannot signal readiness and the test can deadlock. Bound both the readiness wait and result collection, release waiting workers even on failure, and shut down the executor. The small reference fixture below supplies the coordination; extending its assertions and trying a controlled unsafe implementation are part of the exercise.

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

### Worked Fixture: Two Independent Commands

To practice the coordination first, use this complete **reference fixture** in a disposable copy of the pinned workshop, not in `org.suiren`. Save it as `inventory-server/src/test/java/com/workshop/inventory/server/domain/ReservationGateWalkthroughTest.java`. It uses the workshop's four-argument `reserve` (`0L` disables the version check), its `InventoryMutationOutcome`, and a fixed clock; those types are not in the fresh starter. The two distinct keys describe two independent commands, not retries.

```{.java .keep-together .compact-fixture}
package com.workshop.inventory.server.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class ReservationGateWalkthroughTest {
    @Test
    void oneUnitCannotSatisfyTwoIndependentCommands() throws Exception {
        var clock = Clock.fixed(Instant.EPOCH, ZoneOffset.UTC);
        var store = new InMemoryInventoryStore(new IdempotencyTracker(Duration.ofMinutes(5), clock), clock);
        store.replenish("SKU-42", 1);
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var first = executor.submit(() -> {
                ready.countDown();
                if (!start.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("start timed out");
                return store.reserve("SKU-42", 1, "K1", 0L);
            });
            var second = executor.submit(() -> {
                ready.countDown();
                if (!start.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("start timed out");
                return store.reserve("SKU-42", 1, "K2", 0L);
            });
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            var results = java.util.List.of(first.get(5, TimeUnit.SECONDS), second.get(5, TimeUnit.SECONDS));
            assertEquals(1, results.stream().filter(InventoryMutationOutcome.Applied.class::isInstance).count());
            assertEquals(1, results.stream().filter(InventoryMutationOutcome.InsufficientStock.class::isInstance).count());
            assertEquals(0, store.inspect("SKU-42").orElseThrow().availableQuantity());
        } finally {
            start.countDown();
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS));
        }
    }
}
```

From the workshop root, run `mvn -B -fae -pl inventory-server -am test`. The new test should pass with one applied result, one insufficient-stock result, and zero remaining, regardless of which key wins. The command also runs the prerequisite modules' tests; it is not the full `verify` gate. On the starter-implementation route, translate the coordination into your own test around your own store boundary and outcome types; Chapter 3's `InventoryItem` alone neither tracks keys nor promises thread safety. The reference fixture is evidence for its tested schedule and outcomes, not a proof of all interleavings.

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
5. When would per-SKU updates, SKU lock stripes, or a global lock be appropriate, and why does an atomic two-SKU bundle require a wider protocol?
6. For a new command with expected version 2 and current version 3, what does the map retain, what does the result holder carry, and how do unary and multiplexed gRPC callers observe the rejection?

## Cleanroom Brief

Make concurrent inventory transitions linearizable per SKU without exposing mutable ledger state or introducing an unnecessary global in-memory lock.

## Invariants

- With stock `K = 7` and `N = 20` independent one-unit commands using distinct keys, exactly seven succeed, thirteen are rejected, and final available stock is zero.
- A repeated identical command with one stable key applies once and returns a duplicate/replay result on later attempts.
- No returned snapshot or collection allows a caller to mutate the store's internal state.

## Portable Prompt Contract
```{.text .keep-together}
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

Adapt the worked two-worker fixture to twenty independent keys and seven units, then write the separate same-key test.

### Applied Exercise: Choose the Invariant Boundary

For the independent reservations and all-or-nothing two-SKU bundle in **Comparing Coordination Boundaries**, choose and justify a design for each. Compare per-SKU atomic updates, fixed SKU stripes, a global lock, and a transactional store by invariant scope, hot-key or collision contention, lock memory, and failure or operational cost. If the two SKUs share one stripe, how does your acquisition protocol avoid taking the same non-reentrant lock twice? Which readers must participate? Explain when a saga would be acceptable and what guarantee it gives up. Identify which workshop components are evidence for single-SKU behavior, rather than an implementation of your bundle design.

## Prompt Clinic (Common Trap)

Wrapping a map in a synchronized wrapper does not make a multi-call read-check-write sequence atomic. Likewise, adding `synchronized` to a method that performs disk or network I/O can turn unrelated requests into a queue behind a slow operation.

## Tiered Hints

1. Put the complete invariant check and state replacement in the same per-SKU atomic operation.
2. Separate independent command keys from duplicate retries; use a start latch and bounded waits rather than sleeps.
3. Return immutable snapshots and account for mutable components inside records.

## Verification Gate

Run the focused concurrency tests repeatedly using deterministic coordination, then run `mvn -B -fae clean verify` when the implementation is complete. Report actual tests and JaCoCo thresholds; a finite test suite is evidence for its scenarios, not a proof of all schedules.
