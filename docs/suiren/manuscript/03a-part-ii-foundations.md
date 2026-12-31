# Part II Foundations: State Changes, Retries, and Recovery

*Part II: Deterministic State & Single-Node Correctness*

::: lecture
## Learning Objectives

By the end of this foundations chapter, you should be able to:

- distinguish message delivery, method execution, state effect, and response observation;
- state an idempotency contract in terms of key scope, command identity, replay, conflict, and retention;
- identify the linearization point that keeps a stock invariant true under concurrent requests; and
- describe what a snapshot can restore and what a local file does not prove about durability or failover.

## Four Events, Not One “Request”

When a client says “I sent a reservation,” several events may be hidden inside that sentence. The client may have created a request object, gRPC may have accepted it, the server library may have received it, the handler may have run, the inventory transition may have committed, and the reply may or may not have reached the client. A timeout is an observation about the final event, not an audit record for all earlier events.

This distinction separates **delivery attempts** from **state effects**. An application-level no-retry policy—invoke the RPC once and make no application retry—is possible, but it may lose progress if the request never arrives. gRPC may still make transparent attempts before handler execution unless its retry subsystem is disabled. A retry-until-terminal policy can make repeated attempts after temporary failures, but a bounded policy may stop before the service processes the request. If a business workflow needs progress when the service recovers and a single intended state effect, the server must recognize logical duplicates, or the operation itself must be idempotent. No timeout alone can reveal whether the first attempt was applied.

The word *idempotent* describes the intended state effect of repeated identical commands: applying the same command more than once leaves the state as if it were applied once. That does not require every call to produce the same transport response, nor does it mean the network delivered the message once. A reservation that subtracts two units is not naturally idempotent; a server-side key and atomic deduplication rule can make repeated attempts have one intended effect.

## Worked Scenario: `Reserve(SKU-42, 2, K1)`

Suppose `SKU-42` has ten available units, and a client sends a reservation with key `K1`. The shard validates the request, checks the retry record, verifies stock, changes available stock to eight, records the command identity and decision, and only then acknowledges success. If the reply is lost, the client can retry. A correct retry returns the saved decision without changing stock again. The record and stock transition must share one commit boundary; recording the key afterward leaves a window where the stock changed but the retry record did not.

Now consider the key's meaning. A key must be unique within a documented scope—for example, a tenant, operation family, and shard ownership domain—and the server must retain enough information to distinguish an exact replay from reuse with different arguments. A sound record is conceptually `(scope, key) -> (canonical command fingerprint, original outcome, committed time)`. If `K1` later arrives with quantity three rather than two, the server should report a conflict, not replay success for a different request and not silently apply a second mutation. The exact record format is a design choice; the identity and conflict semantics are the contract.

Retention is also part of that contract. A five-minute deduplication window means the server promises duplicate recognition only during that window. Once the key expires, the same request may be treated as new. Retention does not automatically bound memory: lazy expiry only reclaims a key when it is revisited, unless a sweeper, bounded store, or other cleanup policy exists. Clients and APIs must coordinate how long they may retry.

## Concurrency: One State Owner, One Transition

Even if a key is unique, two calls can race. With ten units available, two threads may both read ten, each decide that a reservation of seven is valid, and each write three. The final state appears to have three units, but fourteen were promised. A single atomic check-and-update operation must determine which request linearizes first; the other observes the updated state and is rejected. For the same key, key-level serialization prevents duplicate execution. For independent keys on the same SKU, the SKU state transition still needs its own atomicity.

Immutable snapshots make safe values to share, but do not protect the mutable aggregate from concurrent writers. Records are shallowly immutable: a `record` containing a mutable collection needs defensive copying or an immutable component. Concurrency tests should create real overlapping attempts with a latch or barrier and use distinct command keys when testing independent reservations. Reusing the same key intentionally tests replay, not competition between independent commands.

## Durability: A Commit Has a Boundary Too

An in-memory state change survives neither process failure nor a host restart. A snapshot can preserve the product ledger, versions, and retry records together, allowing a new shard process to restore the prior state before it accepts requests. If stock is saved without the idempotency record, a retry after restart can deduct the same units again. If the retry timestamp is renewed during restore, an old key may be kept alive beyond the contract the server originally offered.

A synchronous persistence design can capture a coherent immutable state, write a temporary file, force the writes, atomically replace the visible snapshot when the file system supports that operation, and acknowledge only after the replacement call returns. These are separate boundaries, not one indivisible guarantee. Capturing stock and retry records together prevents an internally inconsistent snapshot; preserving write order prevents an older snapshot from replacing a newer one. Acknowledging after replacement makes the intended ordering visible to callers, but the strength of the recovery claim still depends on the write and storage guarantees.

The workshop writes through `Files.newOutputStream`, closes it, then opens a separate `FileChannel` for `force(true)`. Java SE 21's local-storage guarantee covers file changes since that channel was created, so this later-opened channel does not establish that earlier stream writes were forced. This limitation is not evidence of observed data loss. A design that writes and forces through the same channel would bring those writes within the API's stated local-storage guarantee; it would not, by itself, settle every question about the replacement or underlying storage.

`ATOMIC_MOVE` concerns the namespace replacement, subject to provider support; it does not by itself establish that the new file or its directory entry will survive every failure. Nor does `force` promise durability across all providers, controllers, or remote volumes. A successful local restart test is evidence for the tested scenario, not proof of survival after arbitrary power loss. A local snapshot supports single-owner recovery; it is not fencing, replication, or automatic cross-host failover.

## What the Workshop Implements—and What the Exercise Proposes

The repository map and pinned revisions are in **Technical Requirements & Environment Setup** and **How to Use This Book**. Your Chapter 3 `suiren-starter` working copy owns the cleanroom `org.suiren` model; the following names belong instead to the separate `grpc-inventory-workshop` reference. They are not files to look for in a fresh starter. Chapter 4 offers a design-only path, an implementation path in your working copy, and a reference-inspection path with a runnable checkpoint.

The current workshop's `InventoryStockMutator` builds an internal command key from the operation, SKU, quantity, expected version, and caller key. `IdempotencyTracker` serializes equal internal keys and records successful `Applied` snapshots for the configured five-minute default. It does not store a separate caller-key fingerprint, so the same caller key with a changed payload becomes a different internal key rather than a conflict. It also does not retain every rejected outcome as an exact replay. Those are implementation limits, not guarantees to infer from the type name.

In durable mode, `PersistentInventoryStore` serializes mutations through one commit lock and writes a complete product-plus-retry snapshot while that lock is held. This is how its current write ordering avoids an older snapshot overwriting a newer one; it also means disk work is inside a coarse critical section. If a journal write fails, the delegate has already changed in memory and later mutations fail; the read methods are not guarded by the failed-commit flag. Do not describe that behavior as rollback or as a fully atomic disk-and-memory transaction. Chapter 6 will examine the gap and the stronger design choices.

The three numbered chapters now separate these concerns: Chapter 4 develops retries and idempotency, Chapter 5 develops in-memory concurrency, and Chapter 6 develops snapshot ordering and recovery. Their exercises may propose stronger semantics than the current workshop code; where they do, the text labels the proposal rather than silently claiming the behavior exists.

## Trade-Offs and Limits

An idempotency key is not a magic “exactly once” switch. It needs a scope, stable command identity, an outcome policy, a retention window, and a storage lifetime consistent with the retry promise. A global lock makes durable ordering easy to explain but limits unrelated mutations; moving file I/O outside that lock requires a sequence or commit protocol that cannot publish snapshots out of order. A local journal improves restart recovery only while the journal is intact and the shard's ownership is controlled.

## Recap

- A timeout cannot tell whether the command was applied; transport retries do not define business idempotency.
- At-most-once application calls are possible by not retrying, at the cost of progress; a single intended state effect needs an explicit operation and coordination contract.
- A retry key must identify a logical command, replay a defined outcome, reject conflicts, and expire according to a documented policy.
- Concurrency requires an atomic transition at the state owner's boundary.
- Recovery needs stock, versions, and deduplication state captured in one coherent snapshot, with filesystem guarantees stated precisely.

Figure P2.1 illustrates the **proposed** fingerprint-and-outcome contract, not the current workshop's composite-key behavior. Its optional durable path depicts a same-channel write and force before a supported atomic move; the workshop's actual separate-channel sequence and its limitations are described above. Neither path establishes universal power-loss durability or distributed fencing.

![Figure P2.1: Proposed commit boundary for a scoped fingerprint, stock transition, recorded outcome, and optional snapshot.](../figures/part2-foundations-commit-boundary.svg)
:::

## Check Your Intuition
*(Answers and reasoning appear in Appendix B.)*

1. What can “send once and never retry” guarantee, and what can it not guarantee when the request may be lost?
2. Why should a retry record contain both a command fingerprint and an original outcome?
3. Why does a per-key lock not by itself make two independent reservations against one SKU atomic?
4. What is the difference between atomic replacement of a file name and durable survival of every storage failure?

## Applied Exercise: Mark the Commit Timeline

Draw the sequence for a reservation from client send through server validation, stock transition, retry-record creation, snapshot persistence, acknowledgement, and reply. Put a failure marker before server receipt, after the state transition but before persistence, after persistence but before reply, and after the retry window expires. For each marker, write what the client knows, what the shard may have changed, and whether a retry is safe under the current workshop behavior or only under the stronger proposed contract. Mark application calls, transparent attempts, and handler executions separately.

## Applied Exercise: Define the Key Contract

Write a key scope for a multi-operation inventory API. Specify which command fields form the canonical fingerprint, what response is replayed for an exact retry, what happens when the same key is reused with another SKU or quantity, and how the five-minute retention limit affects a delayed client. Then classify the current workshop's composite key as either an implementation of that conflict contract or a limitation, and explain why. Test the exact expiry boundary.

## Applied Exercise: Choose Which Outcomes Are Recorded

For `Applied`, `InsufficientStock`, and `VersionConflict`, decide whether a retry should replay the original decision or reevaluate current state after replenishment/version change. State how your choice affects the idempotency record, the response, and the promise made to a caller. Compare that policy with the current tracker, which records successful `Applied` snapshots but does not cache every rejected result.

## Verification Note

Do not treat “exactly once” as a delivery property established by a passing unit test. Later exercises must state whether they validate one process, one shard owner, local durable restart, or a distributed failover claim.