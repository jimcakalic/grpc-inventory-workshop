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

![Figure 4.1: A retry returns a recorded result only when the scoped key and command identity match.](../figures/ch04-idempotency-replay.svg)

### Scope, Fingerprints, and Retention

The pair `(scope, key)` identifies a logical command. Scope can include tenant or principal, operation family, and the shard that owns the command. The fingerprint should cover every field that changes the intended effect: operation, SKU, quantity, relevant expected version, and any business option. Canonicalization must be deterministic; do not hash an unordered representation whose serialization changes between retries. Persist the original outcome and timestamp with the state effect if restart-safe replay is promised.

Retention is a public behavior, not a cleanup implementation detail. The workshop defaults to 300,000 milliseconds (five minutes) through `grpc.inventory.idempotency-retention-ms`. A retry after that interval may be a new command. The current tracker removes an expired entry when that key is looked up, but a stream of unique keys that are never revisited can leave expired entries in memory; TTL alone is not a hard memory bound. A bounded store needs active cleanup or explicit capacity/eviction behavior, and evicting a key early shortens the deduplication promise.

### What the Workshop Currently Does

`InventoryStockMutator` builds an internal key from movement type, SKU, quantity, expected version, and the caller's key. `InventoryProductMutator` similarly includes product data. `IdempotencyTracker.executeOnce` serializes equal internal keys and records an `Applied` snapshot, but not every rejected outcome. Because changed request fields produce a different internal key, the current workshop does not detect reuse of the same caller key with a different payload as a conflict. A successful duplicate returns a `Duplicate` snapshot result, not necessarily the exact original sealed outcome. The code therefore demonstrates duplicate suppression for matching successful commands, not the stronger conflict-and-exact-response contract proposed by this chapter.

This distinction matters to your exercise. A production-grade record can be keyed by `(scope, caller key)` and store the fingerprint and response separately. The current workshop chooses a composite internal key instead. Do not silently call these equivalent. A request can be sent to a different shard after topology changes; a shard-local record only protects the owner that has it, so routing and ownership must keep retries on the right state owner or use a shared/fenced coordination mechanism.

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

![Figure 4.2: A lost reply leaves the client uncertain; the retry record, not the timeout, resolves a later attempt.](../figures/ch04-lost-ack-ambiguity.svg)

### Trade-Offs and Limits

Storing full responses costs space and couples the record format to the API; storing a snapshot or compact outcome costs less but may not reproduce the original response exactly. Longer retention helps delayed retries but increases storage and versioning work. A key scope that is too narrow can collide across tenants or operations; one that is too broad may fail to recognize a retry routed to a different owner. Conflict behavior is safer than silently applying a changed command, but callers must treat the conflict as a client contract error and choose a new key only for a genuinely new business intent.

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
3. Why is server-side deduplication required if clients are allowed to retry?
4. Does the workshop's five-minute lazy expiry guarantee a bounded retry map? Why or why not?

## Cleanroom Brief

Design a stronger reservation idempotency contract with scoped caller keys, canonical command fingerprints, atomic state and record updates, a defined policy for rejected outcomes, conflict reporting, and explicit expiry. Clearly label which behavior exists in the workshop and which behavior your exercise adds.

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

Run the applicable tests for duplicate, conflict, retention, and concurrency semantics. Run `mvn -B -fae clean verify` when the exercise implementation is complete; report the actual PMD and JaCoCo configuration rather than claiming the current workshop enforces behavior it does not.
