# Chapter 4: Timeouts, Retries, and the Idempotency Discipline

*Part II: Deterministic State & Single-Node Correctness*

::: lecture
## Learning Objectives

After this chapter, you should be able to separate transport retry policy from business idempotency, explain the lost-response ambiguity without claiming at-most-once attempts are impossible, and design a scoped key contract that distinguishes replay from conflicting key reuse.

## Lecture Notes: Timeouts and the Meaning of a Retry

Chapter 1 showed three windows in which a client can observe a deadline without knowing what the server did. A read-only lookup can usually be repeated without changing state, although a later reply may describe newer state. A reservation is different: if the first call deducts two units and its reply is lost, a second unprotected execution can deduct two more. “Retry the request” is therefore incomplete advice. First ask whether the operation's intended effect is idempotent and what the server records about the first attempt.

### Distilled Mechanics: Delivery, Effect, and Outcome

* **Attempt policy:** An at-most-once application-call policy invokes the RPC once and performs no application retry. gRPC can still make transparent attempts before handler execution unless its retry subsystem is disabled. Neither policy can ensure the server received or completed the operation; be explicit whether “attempt” means an application call, an RPC attempt, or handler execution.
* **Repeated attempts:** Retry-until-terminal strategies may make repeated attempts after temporary failure, but a bounded policy can stop before the service processes the request. Repeated execution can occur if an earlier state change succeeded and only its reply was lost.
* **Idempotent effect:** Repeating an identical operation has the same intended state effect as one execution. The response, logs, and other side effects can still differ.
* **Idempotency key:** A stable identity created once per logical command and reused on its retries. Generating a new key for each attempt defeats deduplication.
* **Replay record:** The server retains enough information to recognize a duplicate and return a defined response without applying the mutation again.
* **Conflict:** Reusing a scoped key with a different canonical command is not an exact retry. A robust contract rejects it instead of treating it as success.

RFC 9110 defines idempotency for HTTP request methods in terms of intended server effect; it does not prescribe gRPC application semantics. The useful distinction here is the same: repeated effect is not the same statement as one network delivery or identical response bytes. gRPC's retry guide says the retry subsystem is enabled by default, but there is no default retry policy. Transparent retries can still occur when the library knows the application did not process the call: the documented cases include retries while an RPC has not left the client and one retry after it reaches the server library but before application handling. A configured service policy can retry broader failure statuses; it still does not create an inventory idempotency contract. In gRPC-Java, `ManagedChannelBuilder.disableRetry()` disables the retry and hedging subsystem, while setting `maxRetryAttempts(0)` is not equivalent for transparent retries. Do not confuse these RPC-level retries with TCP segment retransmission or assume that a client timeout proves handler execution.

### Worked Timeline: `Reserve(K1, SKU-42, 2)`

Assume the SKU has ten available units and the server accepts the command. The timeline is:

1. The client creates one logical command and key `K1`; a transport attempt starts.
2. The shard validates the command and resolves the key within its documented scope.
3. Under the state owner's atomic boundary, it compares the key's canonical payload and checks available stock.
4. It changes available stock from ten to eight and records the result and commit time as one logical decision.
5. It returns a reply, but that reply is delayed beyond the client's deadline.
6. The client retries the same command with the same key. The server recognizes the exact command and returns the recorded result without another deduction.

If the retry changes quantity to five but keeps `K1`, a well-defined API returns a conflict. It must not replay `Reserved(8)` as though quantity five had succeeded, and it must not treat a changed command as an independent reservation. If the original command was rejected for insufficient stock, the API also needs to define whether that rejection is recorded and replayed or reevaluated later after replenishment. There is no universal answer; a payment-like command often freezes a decision for a key, while a reservation API could deliberately define a retry as a new decision only after expiry. State that choice.

This proposed reservation contract uses server-side deduplication because repeating the subtraction is not naturally idempotent and the client cannot determine from a lost reply whether it already happened. Not every retry requires a retry ledger: a read-only lookup can be repeated without deducting stock, and an operation explicitly designed to set a value to the same value may have an idempotent intended effect. Repeated reads can return newer data, and even an idempotent state effect does not guarantee identical responses or eliminate other side effects. Other contracts may use conditional updates or reconciliation; specify their behavior and failure limits rather than assuming a key is universally required.

![Figure 4.1: Under the proposed contract, a retry returns a recorded result only when its scoped key and command identity match.](../figures/ch04-idempotency-replay.svg)

### Scope, Fingerprints, and Retention

The pair `(scope, key)` identifies a logical command. Scope can include tenant or principal, operation family, and the shard that owns the command. The fingerprint should cover every field that changes the intended effect: operation, SKU, quantity, relevant expected version, and any business option. Canonicalization must be deterministic; do not hash an unordered representation whose serialization changes between retries. Persist the original outcome and timestamp with the state effect if restart-safe replay is promised.

Retention is a public behavior, not a cleanup implementation detail. The workshop defaults to 300,000 milliseconds (five minutes) through `grpc.inventory.idempotency-retention-ms`. A retry after that interval may be a new command. The current tracker removes an expired entry when that key is looked up, but a stream of unique keys that are never revisited can leave expired entries in memory; TTL alone is not a hard memory bound. A bounded store needs active cleanup or explicit capacity/eviction behavior, and evicting a key early shortens the deduplication promise.

#### Proposed Fingerprint Evolution

Suppose V1 defines the canonical identity for a reservation as `(operation, SKU, quantity)` and records `K1`, its V1 fingerprint, the outcome, and the original expiry. V2 adds an effect-bearing warehouse option. Recomputing a V2 fingerprint for an old record without knowing what absence meant can produce a false conflict; silently ignoring a new option can instead mistake a different reservation for an exact retry. A change to canonicalization, hash algorithm, scope, or included fields is a contract and data migration, not just a code cleanup.

One **proposed**, unimplemented approach stores a fingerprint-scheme version alongside each retained record and compares retries using the recorded version's rules. Specify whether the V1 default warehouse can be reconstructed and whether a V2 option outside that legacy meaning must conflict. If an old record lacks enough information to make a safe comparison, reject or require reconciliation rather than executing again or claiming an exact match. A retained outcome also needs a versioned representation or a tested mapping that an older or newer response adapter can understand; do not rewrite its business meaning during migration.

Keep old comparators and outcome decoders available through the promised retry horizon, including records restored after restart and the supported rollback window. Preserve original record times and expiry rather than renewing them at migration. Test an exact old retry, a changed new option, expiry, restart, and a rollback with retained V2 records; do not let an old writer erase new fields or records. A downgrade that cannot interpret retained entries must be blocked or use a tested compatible representation until those entries expire. The workshop's composite string keys and successful-snapshot records do not supply this versioned-fingerprint protocol.

### What the Workshop Currently Does

`InventoryStockMutator` builds an internal key from movement type, SKU, quantity, expected version, and the caller's key. `InventoryProductMutator` similarly includes product data. `IdempotencyTracker.executeOnce` serializes equal internal keys and records an `Applied` snapshot, but not every rejected outcome. Because changed request fields produce a different internal key, the current workshop does not detect reuse of the same caller key with a different payload as a conflict. A successful duplicate returns a `Duplicate` snapshot result, not necessarily the exact original sealed outcome. The code therefore demonstrates duplicate suppression for matching successful commands, not the stronger conflict-and-exact-response contract proposed by this chapter.

This distinction matters to your exercise. A production-grade record can be keyed by `(scope, caller key)` and store the fingerprint and response separately. The current workshop chooses a composite internal key instead. Do not silently call these equivalent. A request can be sent to a different shard after topology changes; a shard-local record only protects the owner that has it, so routing and ownership must keep retries on the right state owner or use a shared/fenced coordination mechanism.

### Reading the Reference as Evidence

Your Chapter 3 `suiren-starter` working copy has the item and its tests, but no retry ledger from the published baseline. In the separate pinned workshop, `inventory-server/src/main/java/com/workshop/inventory/server/domain/InventoryStockMutator.java` constructs the internal key and calls `IdempotencyTracker.java`. The corresponding `inventory-server/src/test/java/com/workshop/inventory/server/domain/IdempotencyTrackerTest.java` tests the tracker directly, without exercising a real remote call.

In `recordsReplaysExpiresAndAllowsACommandAgain`, a controlled clock starts at a known instant. The test executes a supplier that returns an `Applied` snapshot, observes that a second execution under the same internal key returns `Duplicate`, advances the clock six minutes past a five-minute retention window, and observes an `Applied` result again. This is a useful, repeatable example of replay and expiry without sleeping. The snapshot is supplied by the test: this particular case does not prove stock was deducted once, nor does it test what happens when two threads arrive simultaneously.

The test calls the tracker with one already-constructed internal key. It therefore cannot establish that the mutator detects a changed quantity under the same *caller* key; in fact, that change forms a different internal key in the current implementation. A stronger design needs a test through its own public boundary that sends the same caller key with different effect-bearing fields and asserts both conflict and unchanged stock. A concurrency test needs controlled overlapping attempts and a state assertion as well as result assertions; seeing one `Duplicate` in a sequential test is not evidence that concurrent independent keys preserve the stock invariant. These distinctions make the reference a starting point for investigation, not a hidden solution to the proposed contract.

### Retry Budgets and Status Policy

A retry loop should be bounded by the request's remaining deadline and an attempt budget. Backoff with jitter prevents many clients from synchronizing into a retry wave after one outage. Retry only statuses the operation policy considers transient; `UNAVAILABLE` may justify another attempt, while `ABORTED` can mean the caller must refresh state or reconcile a version conflict. `DEADLINE_EXCEEDED` is ambiguous about the write's effect. A status is evidence about the RPC, not proof that the business transition did or did not happen.

For example, a client might choose a short initial delay, double it after each failed attempt, cap the delay, and randomize within a documented range. Those numbers belong to an operation's latency and service budget, not to an arbitrary universal recipe. The next delay plus a new RPC attempt must fit inside the original deadline; do not let each retry silently receive a fresh full timeout. Keep the same idempotency key and command across transport retries. If an `ABORTED` response requires a refreshed version, the client is creating a new command decision and must decide whether it is still the same business intent before reusing a key.

Keep stream reconnection separate from command retry. Reopening a bidirectional stream restores a transport session; it does not itself replay a particular mutation. If the client resends frames after reconnection, each frame needs stable logical identity and the server needs the matching idempotency behavior. Never generate a fresh key just because a transport stream was recreated.

### Failure Modes and Design Responses

| Mistake | Result | More precise discipline |
| :--- | :--- | :--- |
| Treating one timeout as proof that no mutation happened | A retry may apply the same effect twice | Use a stable key and server-side atomic deduplication |
| Retrying every status forever | Retry storm and work beyond the user's deadline | Bound attempts, budget, and backoff; select statuses deliberately |
| Using the caller key without binding it to command fields | Changed payload can be mistaken for an exact retry | Store and compare a canonical fingerprint; report conflict |
| Recording the key after changing stock | A process failure between those actions permits a second effect | Commit state and retry record at one defined boundary |
| Assuming a five-minute TTL caps memory | Unique expired entries can remain indefinitely | Add cleanup or a bounded store and document early-eviction semantics |

Figure 4.2 compares two histories that produce the same client timeout. If the first request never reached the server, an identical retry may be its first execution, subject to validation and current stock. If the server already applied it, an exact retry at the same owner can receive the workshop's `Duplicate` snapshot when the successful record is still retained. A timeout alone cannot tell the client which history occurred; an expired or unavailable record cannot supply the earlier decision.

![Figure 4.2: A never-received request can execute on retry; a retained matching success can yield a duplicate snapshot.](../figures/ch04-lost-ack-ambiguity.svg)

### Trade-Offs and Limits

Storing full responses costs space and couples the record format to the API; storing a snapshot or compact outcome costs less but may not reproduce the original response exactly. Longer retention helps delayed retries but increases storage and versioning work. A key scope that is too narrow can collide across tenants or operations; one that is too broad may fail to recognize a retry routed to a different owner. Conflict behavior is safer than silently applying a changed command, but callers must treat the conflict as a client contract error and choose a new key only for a genuinely new business intent.

### Worked Starting Point: A Retry Decision Table

Start from the Chapter 3 checkpoint in your own starter for a design or implementation; there is no retry tracker to invoke until you design and build one. A decision table states expected behavior before choosing classes or asking an agent for code. This example describes the **proposed** contract, not the current workshop's changed-payload behavior:

| Starting state and input | Expected decision | Stock after decision |
| :--- | :--- | ---: |
| `SKU-42` has 10; first `K1` reserves 2 | Apply and record the successful result | 8 |
| Same owner, retained `K1`, same command | Replay the recorded result; do not deduct again | 8 |
| Same owner, retained `K1`, quantity changed to 5 | Conflict; do not execute the changed command | 8 |

The recorded result belongs to one scoped key and one command identity; it is not permission to treat a different quantity as the original decision. For reference inspection, the named tracker test establishes sequential replay and expiry for an internal key, not changed-payload conflict or a stock deduction. Your table supplies expected decisions, not an implementation of them.

### Recap

- At-most-once attempts are possible by not retrying, but no-retry cannot guarantee progress.
- Timeouts do not reveal remote effects; transport retries and stream reconnects are not business idempotency.
- A scoped key, canonical payload identity, atomic state transition, defined outcome replay, and retention window form one contract.
- The current workshop suppresses matching successful composite commands, but does not detect changed-payload reuse or replay every rejection.
- TTL, retry budgets, and routing ownership all limit the guarantee.

### Further Reading & References
* gRPC Authors. (n.d.). *Retry*. <https://grpc.io/docs/guides/retry/>
* gRPC-Java. (n.d.). *ManagedChannelBuilder.disableRetry()*. <https://grpc.github.io/grpc-java/javadoc/io/grpc/ManagedChannelBuilder.html#disableRetry()>
* IETF. (2022). *RFC 9110: HTTP Semantics*, §9.2.2. <https://www.rfc-editor.org/rfc/rfc9110.html#section-9.2.2>
* Kleppmann, M. (2017). *Designing Data-Intensive Applications*. O'Reilly Media.
* Martin, R. C. (2003). *Agile Software Development, Principles, Patterns, and Practices*. Pearson.
:::

## Check Your Intuition
*(Answers and reasoning appear in Appendix B.)*

1. What can an at-most-once attempt policy guarantee, and what progress can it fail to make?
2. What should a strong API do if `K1` first reserves quantity 2 and later arrives with quantity 5?
3. Under the proposed contract, why retain a server-side retry record for an ambiguous reservation retry, and how does that differ from retrying a naturally idempotent operation?
4. Does the workshop's five-minute lazy expiry guarantee a bounded retry map? Why or why not?

## Cleanroom Brief

Design a stronger reservation idempotency contract with scoped caller keys, canonical command fingerprints, atomic state and record updates, a defined policy for rejected outcomes, conflict reporting, and explicit expiry. Clearly label which behavior exists in the workshop and which behavior your exercise adds.

Choose a design-only, starter-implementation, or reference-inspection route as described in **How to Use This Book**. Identify the repository and starting revision in your evidence; the reference is not a substitute for implementing a required exercise.

Extend the worked decision table with rows for an insufficient-stock rejection, expiry, and concurrent identical arrivals. State which rejections your design records and what each row expects. For an implementation, turn the rows into tests through your own public boundary, using a controlled clock for expiry. For reference inspection, run the Chapter 4 gate and compare the table with the named tracker test.

## Invariants

- An exact retry within the retention window does not apply the state transition a second time.
- Reusing a scoped key with a different command fingerprint returns conflict under the proposed contract.
- The key's expiry timestamp is not renewed merely by restoring a snapshot.
- Retry attempts remain bounded by the caller's deadline and configured budget.

## Portable Prompt Contract
```text
Task: Design server-side idempotency for a mutating inventory command and explain how it differs from the workshop's composite-key implementation.

Invariants:
- An exact retry within the retention window does not apply the state transition a second time.
- Reusing a scoped key with a different command fingerprint returns conflict under the proposed contract.
- The key's expiry timestamp is not renewed merely by restoring a snapshot.

Constraints:
- Java 21, immutable record mementos, sealed outcomes, and explicit adapter/domain boundaries.
- Keep retry policy, business outcome, and transport reconnection as separate concepts.
- Do not claim transport delivery exactly once or change grading tests.

Verification:
- Test exact duplicate replay, changed-payload conflict, rejection policy, expiry, and concurrent duplicate arrival with an injected Clock.
```

## Applied Exercise: Classify the Timeline

For `Reserve(K1, SKU-42, 2)`, classify four cases: request lost before server receipt; stock changed but reply lost; retry arrives with the same payload; retry arrives with a different payload. For each, record whether the request can be recognized, what response the proposed contract returns, and whether state may change. Then state what the current workshop does in the changed-payload case and why that is a limitation rather than conflict detection.

## Prompt Clinic (Common Trap)

A set of previously seen keys is not enough: it loses the original outcome, has no changed-payload rule, and may grow without bound. A retry implementation also must not treat every gRPC status as proof that replay is safe.

## Tiered Hints

1. Keep the stable caller key separate from a deterministic fingerprint of all effect-bearing command fields.
2. Serialize check, mutation, and record creation at one state-owner boundary; decide which rejected outcomes are recorded.
3. Use an injected clock for expiry and bounded attempts for retry policy; test a repeated key with different fields.

## Verification Gate

For **design-only**, submit a decision table, ownership sketch, and expected replay, conflict, rejection, expiry, and concurrency tests; report that the design is unverified. For **reference inspection**, record the source and test paths, observed replay and expiry, and the proposed claims that the test does not establish. From the workshop root, run the server and prerequisite modules' tests:

```bash
mvn -B -fae -pl inventory-server -am test
```

That test-phase checkpoint is not the full PMD/JaCoCo gate. For **starter implementation**, add your own tests for those cases, using an injected clock for expiry, and run `mvn -B -fae clean verify` from the starter root. Keep `UnaryLookupContractTest` unchanged and confirm PMD and your Chapter 1 coverage floor pass. Report the repository, revision, tests, and gates actually run; the other routes do not satisfy an instructor's implementation requirement.
