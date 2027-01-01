# Chapter 9: Bidirectional Streaming and Backpressure

*Part III: Distributed Coordination, Streaming & Backpressure*

::: lecture
## Learning Objectives

After this chapter, you should be able to choose an RPC shape for a conversation, distinguish inbound credits from outbound readiness, identify the application and transport buffers that remain, distinguish whole-call deadlines from per-frame timeout mechanisms, and design terminal cleanup for cancellation, status errors, and half-close.

## Lecture Notes: A Stream Is a Conversation, Not a Queue

Streaming changes the lifetime and shape of an RPC, not the laws of memory. A server-streaming call can return a catalog sequence after one request; a client-streaming call can collect replenishment inputs and return one summary; a bidirectional call can accept commands and emit correlated events independently. The inventory contract exposes `ListProducts`, `Replenish`, `StreamOrders`, and `MultiplexedSession` for these different conversations. A bidi RPC is one HTTP/2 stream with two message directions, not one globally ordered request/response pair.

| Shape | Inventory RPC | Useful when | What still needs a bound |
| :--- | :--- | :--- | :--- |
| Unary | `CreateProduct`, `Release` | One command has one result | Per-call waiting and concurrent requests |
| Server streaming | `ListProducts` | One request yields a sequence | Snapshot size and outbound production |
| Client streaming | `Replenish` | A batch of commands yields one summary | Inbound credits, per-item work, and aggregate counters |
| Bidirectional | `StreamOrders`, `MultiplexedSession` | Both sides exchange independent messages over a long-lived call | Each direction, correlations, capacity, deadlines, cancellation, and reconnect |

Choose streaming when the conversation benefits from incremental messages, long-lived affinity, or independent input and output. It does not automatically reduce work or latency: a stream that retains every message in a list may use more memory than a set of bounded unary calls. A long-lived stream also ties up a session lifecycle and needs an explicit terminal and reconnect policy.

### Distilled Mechanics: Inbound Demand and Outbound Readiness

`request(n)` is a **local gRPC-Java API call** by the receiving application, permitting its runtime to deliver up to `n` more messages to that side's inbound observer. For example, a server can invoke it on its `ServerCallStreamObserver` to control delivery to its request observer. In manual inbound flow control, the receiver disables automatic requests, requests a bounded number, processes those messages, and requests more only when it has capacity. It does not cap the size in bytes of each message, every HTTP/2 buffer, or an application queue filled before the request call.

That message count is not an HTTP/2 `WINDOW_UPDATE` frame or a byte allowance sent directly to the peer. The transport separately manages stream- and connection-level byte windows; demand and consumption can affect transport progress, but one `request(n)` does not imply one window update or an immediate readiness change. Figure P3.3 illustrates a *proposed* manual-demand arrangement, not the current order or multiplexed handlers, which use automatic inbound flow control.

In gRPC-Java, `CallStreamObserver.request(int)` is documented as safe to invoke from multiple threads. That guarantee is specific to the demand method; it does not make concurrent `onNext`, `onError`, or `onCompleted` calls on the associated `StreamObserver` safe.

Outbound flow is a separate direction. `CallStreamObserver.isReady()` indicates that the observer can currently accept more outbound messages without excessive internal buffering, and `setOnReadyHandler()` notifies the producer when the observer becomes ready. This is a local advisory signal, not a peer-issued credit or byte quota. The callback can be delayed, so check `isReady()` again when it runs. A producer should stop calling `onNext` while not ready and resume when ready, but any application queue in front of it still needs a capacity and overflow policy. If the application has a 10,000-element queue, a transport readiness signal does not make that queue bounded.

Return to Figure P3.3 in Part III Foundations to follow the local signals alongside the separate HTTP/2 byte windows and application queue bounds.

### Worked Example: A Slow Product Consumer

The workshop's `ProductListStream` copies the product response list, installs `setOnReadyHandler`, and emits while the `ServerCallStreamObserver` reports ready. This prevents the method from continuously writing when the transport is above its readiness threshold. It does not bound the copied product list itself, which has already been materialized before the stream drains. A large catalog therefore still needs pagination, storage-backed iteration, or a separately enforced result cap if the response snapshot cannot fit comfortably in memory.

The readiness handler and drain routine also need a no-lost-wakeup design. A boolean `draining` guard prevents two emitters from writing concurrently, but if a ready callback arrives while the guard is held and the current drain then exits, the implementation must recheck readiness after releasing the guard or otherwise schedule another drain. A deterministic test should force that interleaving rather than assume the callback timing is favorable.

### Worked Example: Multiplexed Commands

`InventoryClientSessions.send(frame)` supplies a local `Duration` to `StreamFrameMultiplexer`. The default settings use 10 seconds, and the multiplexer schedules that timeout for the frame's pending future while enforcing the configured `maxInFlight` count (1,024 by default). When the local timer wins, the future fails with `FrameTimeoutException` and its correlation is removed; this is a client-side wait limit, not a deadline transmitted in the frame. The admission limit is a count of logical commands awaiting a response, not a byte limit.

It is not a bound on bytes: one frame may be much larger than another, and gRPC can retain outbound messages in transport buffers after `onNext`. `InventoryClientShardSession.send` writes directly to the active `ClientCallStreamObserver`; it does not check `isReady()` or install an outbound-ready callback. A local frame timeout removes its correlation and frees a map slot, but it does not retract a message already written to the shared stream or cancel server work for just that frame. A timed-out request may still be queued or executing when a later request is admitted. Therefore the in-flight map and local timeouts provide useful limits on pending correlations, not a full memory or server-work bound on the whole stream. A stronger writer can combine byte limits, a bounded queue, `isReady()` gating, and operation idempotency while preserving correlation deadlines.

The schema has a separate `int64 deadline_epoch_ms` field. In the current client, `send(frame, Duration)` does not derive this field from the `Duration`, and `InventoryClientShardSession` writes the supplied protobuf frame unchanged. The in-repository Java caller does not set the field. A caller that supplies a positive epoch-millisecond value opts into the server's one-time pre-dispatch check: the server compares it with its own wall clock and returns a correlated `StreamFrame` containing an `ErrorDetail` whose code is `DEADLINE_EXCEEDED` if the timestamp is earlier than the check. Because the comparison is strictly `now > deadline`, equality is accepted; zero (the proto3 default when absent) and negative values bypass this check.

That absolute timestamp is not equivalent to a native gRPC deadline. A native deadline is attached to the whole RPC; if applied to this long-lived `MultiplexedSession`, it would bound the session rather than one message. The current session client does not attach a whole-call deadline. gRPC propagates remaining time as a timeout to avoid depending on perfectly synchronized host clocks, whereas the application-defined epoch field is compared against the server's wall clock and can be affected by clock skew. A native deadline terminates the caller's RPC and signals cancellation to the server, but server application code must observe and cooperate with cancellation; it does not roll back a mutation already committed. The frame timestamp check is even narrower: it runs once before dispatch and neither cancels work that starts afterward nor rolls back a later mutation.

The local `Duration` and the wire timestamp therefore have independent owners and outcomes. If the local timer expires first, the caller gets an exceptional future and the already-written command may still run; a late response has no pending correlation. If the server's positive-timestamp check rejects first, it sends an ordinary correlated response frame with an error payload; the bidi RPC itself remains open, and the client future can complete normally with that frame before its local timeout. Neither observation proves that a mutation was undone. Cancelling the shared gRPC call terminates the whole session, not only one submitted frame. For a mutating retry, preserve the logical idempotency identity and treat an ambiguous local timeout as uncertain, not as proof that the server did nothing.

The server's `InventoryOrderStream` and `InventoryMultiplexedStream` process each incoming message in its callback and immediately write one response frame. They do not manually call `request(n)` or gate their outbound writes on `isReady()`. `InventoryReplenishmentStream` processes each item synchronously and retains only integer totals, not a list of the full incoming batch, then emits one summary when the client half-closes. These are implementation facts; do not describe the server adapters as using explicit manual flow control.

### Observer Serialization, Half-Close, and Cleanup

`StreamObserver` has `onNext`, `onError`, and `onCompleted`, but its methods are not generally thread-safe for concurrent writers. If an application sends from multiple threads, it must serialize writes and order terminal calls after preceding messages. Do not call `onNext` after `onError` or `onCompleted`. In a bidirectional stream, the client can complete its request direction while the server is still allowed to send responses; the application decides when its response direction is complete. The current order and multiplexed handlers complete the response side when their inbound observer completes, which is an exercise policy, not a transport requirement.

Cancellation is a terminal event, not a successful empty response. Stop producing, cancel scheduled deadlines or reconnect tasks owned by the call, remove correlated frames, and complete pending futures with one terminal failure. `InventoryStreamLifecycle` uses an atomic terminal guard to record a server stream once; `ProductListStream` installs a server cancellation handler; the client multiplexer removes pending requests when response, deadline, stream failure, or explicit cancellation wins. Only one path should win a race and release the corresponding active gauge.

### Worked Test Route: What the Multiplexer Actually Verifies

At workshop revision `19ad164f0c0abd20fa2ef8ae2f99d3d083a97120`, run this from the workshop root to inspect a deterministic reference suite:

```bash
mvn -B -fae -pl grpc-transport -Dtest=StreamFrameMultiplexerTest test
```

Compare `expiresOverdueFramesAndCleansCapacity`, `failsAllAndSelectedRequestsOnStreamInterruption`, `handlesRemovalRacesAndADeadlineThatExpiresBeforeSchedulerReturns`, `doesNotCountTimeoutWhenCallerAlreadyCompletedTheFuture`, and `updatesSharedFrameMetricsForResponsesAndDeadlineExpiration`. The fixture injects a clock and scheduler callbacks, so the tested expiration and removal order does not depend on sleeping. These are selected interleavings, not a simultaneous four-way race among response, timeout, cancellation, and session failure. The suite demonstrates cleanup and single-winner behavior for the orders it drives; it does not prove a production scheduling guarantee for every ordering.

### Following an Interrupted Shard

Imagine two pending reserve frames, A and B, with different correlation IDs and SKUs routed to different shards. A correlation ID identifies a particular waiting response; the SKU determines the shard, using `Math.floorMod(sku.hashCode(), totalShards)`. `InventoryClientSessions` owns one shared correlation multiplexer and a session for each configured shard. Before writing a frame, the multiplexer registers the request and its future, so an immediate response can find its waiter.

If A's shard stream reports an error, `InventoryClientShardSession` calls its shard-specific failure callback and schedules a reconnect. The session group selects pending requests whose SKU maps to that shard and passes them to `failMatchingInFlight`. Their entries are removed, their timeout tasks are cancelled, and their futures are completed exceptionally with the failure. B is not selected merely because it shares the multiplexer: it can remain pending and complete when its own response arrives. Stopping the entire session group instead uses `failAllInFlight`, which selects every remaining pending request. A reconnect opens a new stream; it does not by itself establish whether an earlier mutation ran or automatically replay that mutation.

The distinction is visible in the existing in-process `InventoryClientSessionsTest.routesBothMutationTypesAndFailsRequestsOnTheInterruptedShard`: a fake service interrupts the stream carrying `SKU-0`, both pending requests for that shard fail, and the pending `SKU-1` request remains incomplete until the test supplies its response. The test also waits for a reconnect. It is a selected in-process scenario, not a proof of isolation for every concurrent interleaving or a test of a remote pod failure. The generic `StreamFrameMultiplexerTest.failsAllAndSelectedRequestsOnStreamInterruption` separately checks a predicate-selected failure followed by failure of all remaining entries; its generic frames do not themselves model shards.

**Question:** What happens if a response for A arrives after A's entry was removed? **Answer:** If the ID has not been reused, `completeInbound` finds no waiter, logs an unmatched-frame warning, and returns `false`; it cannot change the already failed future. `expiresOverdueFramesAndCleansCapacity` demonstrates this unmatched path after a timeout, not after the shard-interruption test above. A callback from a superseded shard stream can instead be discarded by the session's generation check before reaching the multiplexer; `InventoryClientShardSessionTest.ignoresCallbacksFromAStreamSupersededBeforeItStarts` exercises that separate path.

There is an important qualification: the map rejects an ID only while it is in flight. If a caller reuses A's ID for a new pending request and an old response reaches the multiplexer, matching by ID alone cannot distinguish the old response from the new one. Use fresh correlation IDs for attempts rather than relying on an unmatched-response check after reuse. This identity is separate from the idempotency key: a retry can have a fresh correlation ID while preserving the original logical mutation's idempotency identity.

### How the Fake Timer Makes an Ordering Reproducible

The transport test fixture uses a mocked `ScheduledExecutorService`, not a running clockwork scheduler. Its `schedule` answer captures the supplied `Runnable` in an `AtomicReference` and returns a mocked `ScheduledFuture`; the test owns the decision to invoke that callback. `MutableClock.advance` changes the time read by the multiplexer, but advancing the clock does not run the callback by itself. Conversely, invoking the callback before advancing far enough observes time remaining and schedules another callback. This is how `handlesEarlyTimerFireBySchedulingTheRemainingDeadline` checks rescheduling without waiting for real time.

For `expiresOverdueFramesAndCleansCapacity`, read the sequence as a small experiment: admit one request into capacity one; observe that a second is rejected; advance the clock to the deadline; invoke the captured callback; then check exceptional completion, the timeout counter, an unmatched late response, and admission of a new request. The test's `CompletionException` assertion alone does not assert the exact underlying exception type; the production expiration path constructs `FrameTimeoutException`. The capacity assertion observes a newly admitted future, rather than reading a private map size.

The fixture's single reference holds the most recently scheduled callback, so it is not a general queue of every pending timer. `handlesRemovalRacesAndADeadlineThatExpiresBeforeSchedulerReturns` deliberately runs a callback *inside* the mock's `schedule` answer before returning its task handle; it checks that the returned handle is cancelled and the counter increments. The response/selection race in the same test is a controlled reentrant ordering, not a claim that the test launches competing threads. To investigate a different race, capture each needed callback separately and state the order your test actually invokes; a manual callback models that order, not the operating system scheduler.

**Question:** Does a timeout counter tell us that a shard stream failed? **Answer:** No. With shared transport metrics, `grpc.transport.frames.timeouts` counts a timeout only when expiration successfully completes the future exceptionally, while `grpc.transport.frames.active` tracks pending frame admission and removal. The existing metrics test asserts active `1` then `0` for a response, and active `0` plus timeout count `1` after an expiration. It does not assert those metrics for the interrupted-shard scenario. Neither a removed pending entry nor a zero active gauge proves server work was cancelled.

For a *proposed* isolated metrics test, start with a fresh registry, admit one frame on each of two shards, and prevent either deadline from firing. The expected active gauge is `2`; after failing only the first shard it is `1`, with timeout count still `0`. Deliver the unaffected shard's response and expect active `0`, still with no timeout. Delivering an unmatched old response afterward should not decrement the gauge again. These are expectations for a new controlled test, not assertions made by the existing shard-session test.

### What the Workshop Bounds—and What It Does Not

| Boundary | Workshop behavior | Remaining limit |
| :--- | :--- | :--- |
| Product-list output | Sends only while `isReady()` and resumes from `onReady` | Materializes the full response list before sending |
| Client frame requests | Caps pending correlations and applies a local per-frame `Duration` | Counts correlations, not bytes or still-running timed-out frames; writes do not wait for `isReady()`; the separate wire timestamp is only a server precheck |
| Incoming order/replenishment messages | Processes callbacks directly with default inbound flow control | No explicit application-selected `request(n)` window |
| HTTP/2 and gRPC internals | Uses transport flow-control windows | These are not a substitute for application queue and message-size limits |
| Terminal callbacks | Uses an atomic lifecycle guard and pending-map cleanup | Races still require serialized observers and exactly-once completion paths |

An inbound credit window limits how many messages gRPC delivers to the consumer before it asks for more. It does not account for bytes already in the network, messages queued by the producer, objects retained by a callback, the response list built by `ListProducts`, or a client queue above the transport. State each buffer owner and its bound. If a capacity is reached, choose an intentional policy—pause, reject, drop only if the product semantics permit it, or persist elsewhere—rather than silently allocating more memory.

### Failure Modes and Design Responses

| Mistake | Result | More precise discipline |
| :--- | :--- | :--- |
| Treat `request(n)` as a bound on both directions | Outbound response production can still outrun its consumer | Use inbound demand and outbound readiness separately |
| Emit while `isReady()` is false and queue without a cap | Application memory grows even though transport applies flow control | Pause the producer and bound any queue explicitly |
| Assume a count limit is a byte limit | A few large messages can consume substantial memory | Bound serialized message size and total queued bytes where needed |
| Complete a response stream on a worker while another thread calls `onNext` | Observer calls can race or violate terminal ordering | Serialize all writes and terminal events through one owner |
| Ignore cancellation after a deadline | Timers, futures, and application work remain active | Remove pending correlations and stop producers when the call terminates |

### Trade-Offs and Limits

Manual inbound demand gives the application finer control but adds bookkeeping and can stall a stream if it forgets to request more. Readiness-based writing avoids continuously feeding an unready transport but still needs an application queue policy. A fixed in-flight count is simple and deterministic; a byte-weighted limit tracks memory more closely but requires trustworthy size estimates. The right combination depends on message size, consumer latency, and whether dropping or rejecting data is acceptable.

### Choosing the Conversation Before the Mechanism

Consider two hypothetical clients. An occasional administrative lookup needs one current answer and can tolerate setting up an independent call. A busy client must submit multiple commands over time and receive their results independently. A unary call is a plausible first choice for the lookup: each operation has its own lifecycle and deadline, though concurrent calls still need capacity limits. A bidirectional session may fit the second conversation when its independent message directions and session affinity are useful, but it introduces correlation, per-command waiting limits, reconnection, and shared-stream cleanup. Measure the actual workload before claiming a performance advantage.

Neither choice removes uncertainty about a mutation whose reply is lost. For the shared session, define limits on pending correlations, message sizes and any application-owned outbound queue, including what happens at saturation. Check outbound readiness and serialize observer writes if that is part of the chosen design. The existing workshop has the count limit and local timer described above; it does not yet implement all of these proposed outbound bounds. The choice of RPC shape does not itself supply idempotency, cancellation of individual frames, or a full byte budget.

### Recap

- Pick a stream shape for the conversation and lifecycle, not an unmeasured speed claim.
- `request(n)` controls inbound message delivery; `isReady()` guides outbound production.
- Neither signal bounds every application queue, message size, or transport buffer.
- The workshop bounds pending correlations by count and a local per-frame `Duration`; the wire timestamp is a separate one-time server precheck, and neither mechanism cancels a frame already written to the shared stream.
- Serialize observer calls and make cancellation, terminal cleanup, and pending-future completion exactly once.

### Further Reading & References
* gRPC Authors. (n.d.). *Flow Control*. <https://grpc.io/docs/guides/flow-control/>
* gRPC Authors. (n.d.). *Deadlines*. <https://grpc.io/docs/guides/deadlines/>
* gRPC Authors. (n.d.). *Status Codes*. <https://grpc.io/docs/guides/status-codes/>
* gRPC-Java. (n.d.). *StreamObserver Javadoc*. <https://grpc.github.io/grpc-java/javadoc/io/grpc/stub/StreamObserver.html>
* gRPC-Java. (n.d.). *CallStreamObserver Javadoc*. <https://grpc.github.io/grpc-java/javadoc/io/grpc/stub/CallStreamObserver.html>
* gRPC-Java. (n.d.). *ServerCallStreamObserver Javadoc*. <https://grpc.github.io/grpc-java/javadoc/io/grpc/stub/ServerCallStreamObserver.html>
* gRPC-Java. (n.d.). *ClientCallStreamObserver Javadoc*. <https://grpc.github.io/grpc-java/javadoc/io/grpc/stub/ClientCallStreamObserver.html>
:::

## Check Your Intuition
*(Answers and reasoning appear in Appendix B.)*

1. Why is a `StreamObserver` not safe for concurrent `onNext` calls from multiple application threads?
2. Which direction does `request(n)` control, and which signal guides outbound writes?
3. Why does `ProductListStream` still need a result-size or pagination policy even though it checks `isReady()`?
4. What does `maxInFlight` bound in `StreamFrameMultiplexer`, and what work may continue after a frame timeout?
5. How do a whole-RPC deadline, the local per-frame `Duration`, and `deadline_epoch_ms` differ? What do zero or negative timestamps mean, and what can clock skew or a late mutation change?
6. Would you start with unary calls or a bidirectional session for an occasional lookup and for independently answered commands sent over time? Explain a cost, a capacity policy, and a failure policy for each choice.

## Cleanroom Brief

Design a streaming boundary that makes message directions, in-flight work, readiness, queue capacity, and terminal cleanup explicit. Separate what the workshop already implements from any new flow-control behavior you propose.

## Invariants

- Serialize writes to each `StreamObserver`; never write after a terminal signal.
- Inbound credits, outbound readiness, application queue capacity, message size, and in-flight request count are distinct limits.
- Every admitted correlated frame completes exactly once through response, timeout, cancellation, or session failure.
- Cancellation terminates producers and releases timers and pending futures owned by the call.

## Portable Prompt Contract
```text
Task: Design or verify bounded behavior for the inventory's streaming RPCs and multiplexed frames.

Invariants:
- Serialize StreamObserver writes and terminal signals.
- Bound pending correlations and any application-owned queue; state whether the limit is a count or bytes.
- Treat request(n) as inbound demand and isReady as outbound readiness.
- Release pending futures and deadline work exactly once on terminal events.

Constraints:
- Java 21, explicit gRPC lifecycle wiring, no Lombok or reflection.
- Do not claim inbound credits bound outbound queues, message size, or all HTTP/2 buffers.
- Keep the workshop's actual automatic-flow-control behavior distinct from proposed manual control.

Verification:
- Test saturation, readiness transitions, half-close, cancellation, deadline races, and terminal cleanup without Thread.sleep.
```

## Applied Exercise: Inventory the Buffers

For `ListProducts`, `Replenish`, `StreamOrders`, and `MultiplexedSession`, list the producer, consumer, direction, current application buffer, and current bound. Add a slow-consumer scenario and show where `request(n)`, `isReady()`, or `maxInFlight` applies. Identify the full product snapshot that `ProductListStream` materializes and the bytes-per-frame limit missing from a count-only cap.

## Applied Exercise: Design a Terminal Race Test

Arrange a response, deadline, cancellation, and session failure to compete for the same correlated frame. Specify the single allowed winner, the future result for each winning path, the pending-map size, timeout counter, active-frame gauge, and whether a late response is ignored. Use injected schedulers or controlled callbacks; do not rely on sleeps or call observer methods concurrently unless the test is explicitly verifying serialization.

Use the worked test route above as a baseline, then design the additional competition the existing suite does not force. If you implement it, add a deterministic test and assert exactly-once future completion, map and gauge cleanup, and timeout accounting; otherwise label your outcome table as a design proposal, not implementation evidence.

## Applied Exercise: Compare the Three Deadline Scopes

For one reserve frame, compare (a) a native deadline attached to `MultiplexedSession`, (b) the client's local `Duration`, and (c) a caller-supplied positive `deadline_epoch_ms`. Record which component owns each clock, whether the result is a terminal RPC status, an exceptional local future, or a correlated error frame, and whether a mutation already dispatched can continue. Repeat with the protobuf field absent, zero, negative, equal to the server's current time, and positive but evaluated under a skewed server clock. State which cases the current workshop client actually creates and why none of the timeout observations implies rollback.

## Applied Exercise: Trace a Shard Interruption

From the workshop root, run `mvn -B -fae -pl inventory-client -am test` and inspect `InventoryClientSessionsTest.routesBothMutationTypesAndFailsRequestsOnTheInterruptedShard` alongside the generic test route above. Write the outcome of each pending future before and after the test supplies the other shard's response. Then propose, but do not claim exists, a test that delivers an old response after interruption and separately checks the active-frame gauge and timeout counter. State whether the callback reaches the multiplexer or is suppressed as a stale session callback, and use distinct IDs for the old and new attempts.

## Prompt Clinic (Common Trap)

An unbounded `ArrayList` remains unbounded even when gRPC applies inbound flow control. A `maxInFlight` request count also does not tell you how many bytes the channel or each frame retains.

## Tiered Hints

1. Draw separate arrows for inbound demand and outbound readiness before adding a queue.
2. Give every queue a capacity and define behavior at saturation; give count-based limits a separate message-size policy.
3. Use a single observer owner for writes and one atomic terminal path for cancellation, deadlines, and stream errors.

## Verification Gate

Run the focused streaming and multiplexer tests for readiness, capacity, cancellation, deadlines, half-close, and duplicate terminal callbacks. Run `mvn -B -fae clean verify` when implementation changes; do not claim a bounded memory guarantee broader than the measured limits.
