# Part III Foundations: Liveness, Ownership, and Flow

*Part III: Distributed Coordination, Streaming & Backpressure*

::: lecture
## Learning Objectives

By the end of this foundations chapter, you should be able to:

- order startup, readiness, drain, deregistration, and transport shutdown as distinct events;
- distinguish a deterministic key-to-shard decision from dynamic endpoint discovery and ownership fencing;
- explain why heartbeat TTL is an imperfect failure detector rather than proof that an old owner stopped; and
- identify which direction `request(n)` controls, where outbound readiness applies, and which application queues still need explicit bounds.

## Lifecycle Is a Protocol

A server is not ready merely because its constructor returned or its HTTP management port answers. A useful startup sequence creates state collaborators, binds the gRPC listener, begins registry registration, and then reports readiness according to the application's defined criteria. In the workshop, `InventoryGrpcServerLifecycle` delegates to a transport lifecycle at phase 0; `RegistryRegistrationLifecycle` is phase 10. Spring starts lower phases first and stops them in reverse order, so the listener starts before registration and registration stops before the listener.

The protocol has more than two states. A service may be constructed but not listening, listening but not registered, registered but not reachable from a client, draining, deregistered while its listener still exists, or fully stopped. Each state needs an explicit policy. A failed listener bind must unwind its executor and must not advertise an endpoint. A registry connection outage after a successful bind should leave the server alive while registration reconnects. In this implementation, the registration lifecycle remains `isRunning()` during reconnect, so the health contributor can report up even when the registry has not accepted the latest heartbeat; a deployment that requires confirmed membership needs a stronger readiness signal.

![Figure P3.1: Spring lifecycle phases start the listener before registration; shutdown closes mutation admission before deregistration and transport termination.](../figures/part3-foundations-lifecycle.svg)

### Worked Drain Timeline in the Workshop

For the inventory shard, the actual stop path is more specific than “reverse startup order”:

| Event | Component behavior | What this does not establish |
| :--- | :--- | :--- |
| 1. Registration stop begins | `running` becomes false, so the readiness contributor reports down | The readiness check does not verify a registry acknowledgement or that every client has refreshed its watch |
| 2. Mutation admission closes | The shared `InventoryMutationAdmission` rejects subsequent writes | Existing reads can still enter until the gRPC transport stops |
| 3. Drain wait | `InventoryShardDrain` waits up to `grpc.server.shutdown-wait-ms` for admitted mutations | If the bound expires, a warning is logged and the method proceeds to `flush`; this is not proof every admitted operation finished |
| 4. Persistence flush | The store is flushed, with an error logged and contained if the boundary reports a failure | In durable mode, `flush()` can block on the commit lock held during a journal write, so the drain bound is not a strict total-stop bound |
| 5. Registry stream completes | The registry evicts the endpoint immediately on client stream completion and pushes a topology snapshot | Existing clients may still hold an older snapshot or an already-open subchannel |
| 6. Server transport stops | gRPC receives graceful shutdown, waits, then uses a bounded forced fallback; the executor is closed only after server termination is confirmed | If the server is still unconfirmed, the executor remains available; neither wait proves every peer observed the new topology |

The admission gate is shared with the mutation dispatcher. A request admitted before draining can finish; a later mutation maps the closed gate to an unavailable result. The gRPC listener remains open between registry deregistration and transport shutdown, so discovery removal alone is not the safety mechanism. The closed gate prevents new mutations during that interval. If the drain wait expires, `InventoryShardDrain` still calls `store.flush()`. Because the durable wrapper takes its commit lock for `flush()` and holds that lock during file writes, a stalled write can delay the remainder of stop beyond the admission timeout; the warning only says the initial wait bound expired.

### Atomic Flags, Partial Startup, and Restart

An `AtomicBoolean` can make one transition visible and make a repeated `stop()` a no-op, but it is not a complete lifecycle state machine. A start can race a stop after `running` flips but before a scheduler or server is assigned. Correct ownership needs serialized start/stop transitions or an explicit state machine, cleanup for every partial-start stage, and tests for interruption and restart policy. The inventory registration lifecycle is designed for one Spring context lifetime: its `stopping` flag is not reset, so do not assume the same instance can be started again after stop. If restart is a requirement, implement and test it explicitly rather than adding another flag and assuming the race is solved.

Readiness also has limits. The server's `grpcLifecycle` health contributor checks the gRPC lifecycle and the registration lifecycle's `isRunning()` flag. That flag means the heartbeat scheduler is active; it does not wait for an accepted registration acknowledgement. The client readiness contributor checks started transport and polling lifecycles, not that every shard is currently reachable. These probes are useful lifecycle signals, not end-to-end proofs of registry convergence or durable-state health.

## Ownership Is Not Endpoint Discovery

Routing answers **which logical shard owns a key**. Discovery answers **which current address advertises that shard**. A transport then connects to that address. Combining these questions hides failure modes: finding a live server does not establish that it owns the SKU, and a deterministic hash does not tell a client whether the selected owner is alive.

In this workshop, the client maps a nonblank SKU with `Math.floorMod(sku.hashCode(), totalShards)`. The registry watch returns endpoint snapshots with `instanceId`, `shardId`, `totalShards`, host, and port. `RegistryNameResolver` translates those snapshots to address groups; `ShardAwareLoadBalancer` reads the shard attributes and `TARGET_SKU` metadata to choose an endpoint. Long-lived bidirectional sessions instead attach `TARGET_INSTANCE` metadata so their stream remains pinned to one logical instance. If no ready endpoint matches the required shard or instance, the picker returns `UNAVAILABLE` rather than silently sending the command to another shard.

Determinism is conditional on a common topology. If all clients use three shards, the same SKU maps to the same shard. Changing `totalShards` changes the modulo result for many keys; it is not a transparent endpoint refresh. A topology update does not move inventory, reconcile duplicate copies, or fence an old owner. A safe reshard requires an explicit migration or ownership protocol: stop or fence the old writer, move state, publish a new ownership epoch, and ensure clients do not write under conflicting views. The current registry carries a revision for snapshots but does not issue a fencing token that the inventory store checks on every mutation.

The configured identity is another assumption: `InventoryServerConfiguration` uses the stable logical value `inventory-<shardId>`, and the registry catalog is keyed by that ID. It supports the workshop's one-owner-per-shard deployment and lets a replacement reuse the logical ID. It is not a unique pod identity for two concurrent replicas of one shard; overlapping owners with the same ID overwrite the registry entry rather than receive independent fencing.

![Figure P3.2: A pure key-to-shard rule and a dynamic shard-to-address registry solve different questions.](../figures/part3-foundations-ownership-discovery.svg)

### Heartbeats and TTL Are Imperfect Failure Detection

The server sends registration heartbeats every 2,000 ms by default. The registry expires entries after 6,000 ms and its reaper runs every half-timeout after an initial timeout. A completed heartbeat stream evicts immediately; the TTL sweep handles cases where the stream does not close cleanly. The endpoint catalog updates the last-heartbeat time on every message but broadcasts a topology snapshot only when membership or routing fields change, so ordinary heartbeats do not send a new topology for each tick.

These numbers provide a detection target, not a proof of process failure. A network partition, scheduler pause, overloaded registry, or long stop-the-world pause can make a live shard miss its lease. Conversely, a stale client view can outlive the eviction until the watch update arrives or reconnects. A registry can report that an endpoint has not renewed; it cannot by itself prove the previous process has stopped mutating. Fencing requires an ownership token enforced at the state boundary or a deployment mechanism that prevents simultaneous writers.

## Streaming Has Two Directions of Flow Control

Choose an RPC shape for the conversation, not because “streaming is faster”:

| Shape | Workshop example | Message direction |
| :--- | :--- | :--- |
| Unary | `CreateProduct`, `Release` | One request, one response |
| Server streaming | `ListProducts` | One request, a response sequence |
| Client streaming | `Replenish` | A request sequence, one summary after client half-close |
| Bidirectional streaming | `StreamOrders` and `MultiplexedSession` | Independent request and response sequences |

These names come from the workshop's `proto/src/main/proto/inventory.proto`; the fresh starter has a smaller contract. The workshop sends reservation commands within its bidirectional RPCs, not through a unary reservation RPC.

Each gRPC stream has terminal signals and callback ownership. `onError` and `onCompleted` terminate a direction; in a bidirectional call, a client's `onCompleted()` half-closes its request side but does not inherently mean the server has already sent every response. Implementations of `StreamObserver` are not generally safe for concurrent calls: serialize `onNext` with terminal callbacks for each observer, and make cleanup idempotent when cancellation and completion race.

`request(n)` is **local inbound demand**: a consumer asks its local gRPC runtime to deliver up to `n` more messages to its inbound observer. On a server, manual inbound flow control can disable automatic requests and replenish demand after processing. This Java API call is not itself an HTTP/2 message sent to the peer. The transport separately manages HTTP/2 stream and connection byte windows, including `WINDOW_UPDATE` frames; do not assume one such frame per requested message. For outbound messages, `CallStreamObserver.isReady()` and `setOnReadyHandler()` provide a local advisory signal about avoiding excessive internal buffering, not a peer-issued message quota. Even then, an application queue in front of the observer needs a finite capacity and a policy for saturation or cancellation.

![Figure P3.3: Illustrative manual inbound demand and outbound readiness are local gRPC-Java signals; HTTP/2 byte windows and application queue bounds are separate.](../figures/part3-foundations-stream-directions.svg)

### What the Workshop Currently Bounds

`ProductListStream` copies its product response list and drains records while the server observer reports `isReady()`, resuming from the ready handler. It also accounts for cancellation and finishes its stream once. The inventory order and replenishment adapters use ordinary inbound `StreamObserver` callbacks and do not manually call `request(n)`; they process each callback directly. `StreamFrameMultiplexer` admits at most the configured `maxInFlight` pending frames, fails excess submissions immediately, and serializes its writer callback under its admission lock. This bounds the number of logical client requests in flight, not the byte size of each frame or every buffer inside the gRPC transport. The writer does not gate each `onNext` call on `isReady()`.

Inbound credits alone would not bound an application's own outbound queue, nor would `isReady()` alone bound a producer's queue while the transport is not ready. Conversely, a bounded request map is a useful application limit but is not equivalent to explicit inbound flow control. Cancellation must remove pending correlations and prevent future sends; stream errors must complete every pending future exactly once. The transport's own HTTP/2 windows, per-message limits, application queues, and in-flight request count are separate resource boundaries.

## Trade-Offs and Limits

Short unary calls are simple to deadline and retry; long-lived streams reduce repeated setup but require a lifecycle, per-message correlation, cancellation rules, and a reconnect policy. Discovery removes address hard-coding but adds stale views and failure detection. Hash routing keeps the same key on one owner only while topology agrees; resharding is a data migration. Readiness lets an orchestrator stop sending new work, but it does not replace mutation admission or ownership fencing.

## Recap

- Lifecycle phases order components; admission closure, drain, flush, deregistration, and socket termination are distinct events.
- Readiness and heartbeat TTL are operational signals, not proof of registry convergence or owner termination.
- A routing function chooses a logical shard; a registry supplies changing endpoints; neither migrates or fences data.
- `request(n)` controls inbound demand; `isReady()` controls outbound transport readiness; application queues still need capacity limits.
- Stream callbacks are serialized per observer and terminal cleanup must tolerate races and cancellation.
:::

## Check Your Intuition
*(Answers and reasoning appear in Appendix B.)*

1. Why does this shard close mutation admission and flush before completing its registry stream, even though its gRPC listener is still bound?
2. What can the registry infer when a heartbeat TTL expires, and what does it need before claiming a new writer is fenced?
3. Why can changing `totalShards` move a SKU even when the routing function is deterministic?
4. Which direction does `request(n)` control, and what separately controls outbound readiness?

## Applied Exercise: Draw Startup and Drain States

Draw the listener phase 0 and registration phase 10 startup, then reverse them for stop. Include readiness, the shared mutation gate, the bounded admission wait, the flush, heartbeat stream completion, registry snapshot push, and transport termination. Add one partial-start failure (listener bind or registry unavailable) and state which resources must be closed, whether the shard is ready, and what clients may still know. Mark the timeout path where the drain window expires and shutdown continues.

## Applied Exercise: Map Owners and Buffers

For a SKU write, label the key-to-shard function, registry endpoint view, selected `instanceId`, and actual gRPC session. Then draw a bidirectional call with one inbound request credit, one outbound-not-ready interval, and a bounded application queue. List which bytes or messages can still be buffered at each layer and what happens at capacity. Identify which guarantees the workshop currently implements and which need a stronger migration, fencing, or stream-flow-control design.

## Applied Exercise: Interpret a Missed Lease

Compare three causes of a missed heartbeat: the shard process terminates, the network partitions while the process remains active, and the heartbeat scheduler pauses while request handlers still run. For each case, record what the registry observes, when the endpoint may be evicted, whether the old shard might still accept a write, and what action actually fences it. Explain why all three cases can look the same to a TTL-based registry.

## Applied Exercise: Calculate a Credit Window

Assume a server disables automatic inbound flow control and requests three messages. The client sends ten messages while the server processes them slowly. State how many messages may be delivered to the observer before the server requests more, what may still be buffered below the observer, and when the next `request(3)` occurs. Then analyze a separate outbound queue of five responses while `isReady()` is false: define its finite capacity and the action at saturation. Do not combine the two directions into one “stream buffer” number.

## Applied Exercise: Plan an Ownership Transition

Write a transition from three shards to four without allowing two owners to accept writes for the same SKU. List the stop/fence, snapshot transfer, ownership-epoch publication, endpoint registration, and client-refresh events in order. Identify the point where writes may resume and the test that proves a stale owner is rejected. Then compare that design with the workshop's fixed modulo picker and explain which transition guarantees are not implemented.

## Applied Exercise: Design Probe Semantics

Decide whether readiness means “the gRPC listener is bound,” “the heartbeat scheduler is active,” or “the registry acknowledged this endpoint.” Choose one meaning and define its behavior during listener start, registry reconnect, mutation drain, flush failure, and deregistration. State which existing health contributor supplies only lifecycle state and what additional acknowledgement state a stronger probe would need.

## Verification Note

Test lifecycle transitions and stream demand separately. A passing fixed-topology routing test does not prove a safe reshard, and a passing `request(n)` test does not prove all application and transport buffers are bounded.