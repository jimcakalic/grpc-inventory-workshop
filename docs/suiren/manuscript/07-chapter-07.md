# Chapter 7: Explicit Lifecycle and Graceful Shutdown

*Part III: Distributed Coordination, Streaming & Backpressure*

::: lecture
## Learning Objectives

After this chapter, you should be able to derive startup and shutdown order from `SmartLifecycle` phases, explain the shard's actual admission/drain/flush/deregister/transport sequence, calculate how independent time bounds compose, and identify what a boolean guard does not solve during partial startup or concurrent stop.

## Lecture Notes: Lifecycle as an Ordered Protocol

Lifecycle methods coordinate resources that have different owners. The inventory store is constructed before the transport starts; the gRPC server binds before the registration stream advertises the shard. Shutdown must stop admitting state changes before it persists and removes the endpoint. These are observable protocol transitions, not incidental calls in `close()`.

### Distilled Mechanics: Spring Phases and Resource Dependencies

Spring's `SmartLifecycle` extends `Phased`. Lower phase values start first; stop occurs in the reverse order. A dependent component should therefore use a higher phase than the component it needs. Explicit `depends-on` relationships take precedence over phase ordering, and components with equal phase values do not have a guaranteed relative order. In the workshop, `InventoryGrpcServerLifecycle` delegates to a transport lifecycle at phase 0, and `RegistryRegistrationLifecycle` reports phase 10. The listener binds first; registration starts afterward and sends an immediate heartbeat.

This phase rule is not “start every resource in a constructor, then undo the constructor.” A constructor wires collaborators and validates configuration. `start()` acquires owned runtime resources and must unwind partial acquisition if a later operation fails. `stop()` closes those resources in the dependency-safe order. A component that cannot restart after `stop()` must say so; this registration lifecycle is one-shot because its `stopping` flag is not reset.

### Revisit the Optional Starter Runtime

The separately supplied, unpublished starter preview from Chapter 1 has a much smaller lifecycle than the workshop. The pinned public starter does not contain these files. In that preview, `LocalGrpcConfiguration` builds an unstarted plaintext gRPC server bound to `127.0.0.1:9091`, a channel to the same address, and the learner's `GrpcInventoryClient`. `LocalGrpcLifecycle` owns transport startup and shutdown for that Spring context; `ExampleInventoryService` supplies fixed lookup data. Construction and configuration are distinct from `start()`, which starts the server. An unsuccessful start requests immediate shutdown of both resources. The adapter's learner-owned lookup remains unfinished until Chapter 1 is completed.

Read `LocalGrpcLifecycle.stop()` as a concrete ownership exercise: it marks itself not running, requests server and channel shutdown, and waits with one shared five-second graceful budget. If either has not terminated, it requests forced shutdown and waits with a shared one-second fallback budget. Interruption requests forced shutdown and restores the thread's interrupt flag. A stopped server or channel cannot be restarted by this lifecycle. The waits are bounded attempts, not proof that all callbacks finished or a guarantee of total process-exit time; ordinary Spring bean destruction also requests resource cleanup. This preview has no shard registration, persistence, mutation-admission drain, or registry acknowledgement. Do not import the workshop's richer shutdown promises into it.

This small example answers a practical question before the more complicated timeline: **who is responsible for closing a resource that another object uses?** Spring creates the collaborators, but the explicit lifecycle coordinates their use and stopping. Chapter 14 returns to the same process boundary inside a container. Compare the preview lifecycle with the workshop sequence below rather than assuming that the two implementations provide identical guarantees.

### Why Own the Transport Explicitly?

A Spring integration that configures gRPC for you can reduce repetitive setup and give a team a useful set of defaults. This workshop instead wires the server and channel explicitly so learners can inspect which component starts the listener, which one advertises it, and which one owns shutdown. That visibility costs code and maintenance: the team must configure security, lifecycle order, errors, and dependencies correctly. A managed integration may be a better fit when its documented behavior and extension points meet the application's needs. Neither choice makes discovery or failure handling correct automatically.

At the pinned workshop revision, `InventoryGrpcServerLifecycle` passes the inventory service, settings, and phase 0 to `grpc-transport`'s `GrpcServerLifecycle`. On `start()`, the latter creates an application-owned `Executors.newVirtualThreadPerTaskExecutor()`, supplies it to the Netty gRPC server builder, configures the accepted sockets, and starts the server. On a handled bind or startup failure it requests executor shutdown; during normal stop, the transport shutdown collaborator waits for server termination before closing that executor. The executor handles application tasks supplied by gRPC; do not confuse it with all of Netty's transport event-loop resources. The smaller unpublished starter preview has its own lifecycle and should not be assumed to use the workshop's executor or socket configuration.

Java 21 **virtual threads** are lightweight threads suited to many concurrent tasks that spend time waiting. A bounded platform-thread pool is an alternative with a different scheduling and capacity profile. Virtual threads do not make a single calculation faster, make shared state safe, or remove limits on connections, memory, or downstream systems; blocking behavior and workload still matter. Measure an actual workload before claiming a throughput or latency improvement. In particular, do not treat the number of virtual threads as a substitute for application admission and backpressure.

The workshop also passes `grpc.server.tcp-no-delay` to Netty's `TCP_NODELAY` child option; its inventory server defaults to `true`. Enabling it disables Nagle's algorithm on accepted TCP sockets, which can avoid waiting for additional small writes but may increase packet overhead. This setting does not guarantee one write per packet, remove HTTP/2 flow control, prevent network buffering, or guarantee a response deadline. It is a choice to measure, not proof that the network behaves like a local method call.

### Worked Timeline: The Shard's Real Stop Path

During Spring shutdown, the phase-10 registration lifecycle stops before the phase-0 gRPC server. Its `stop()` method first flips `running` false, which drops the registration-based readiness indicator. It then invokes `InventoryShardDrain.prepareForDeregistration`: close shared mutation admission, wait up to the configured drain duration for admitted mutations, and flush the store. Only after that does it complete the heartbeat request stream. The registry evicts the endpoint on completion and pushes an updated snapshot. Spring then stops the server lifecycle, which closes admission again defensively and asks gRPC to shut down gracefully.

The foundations scenario separated local admission from a stale discovery view. Here the task is to identify the owner and evidence at each actual transition, including what happens if a wait expires:

| Event | Component behavior | What this does not establish |
| :--- | :--- | :--- |
| 1. Registration stop begins | `running` becomes false, so the readiness contributor reports down | The readiness check does not verify a registry acknowledgement or that every client has refreshed its watch |
| 2. Mutation admission closes | The shared `InventoryMutationAdmission` rejects subsequent writes | Existing reads can still enter until the gRPC transport stops |
| 3. Drain wait | `InventoryShardDrain` waits up to `grpc.server.shutdown-wait-ms` for admitted mutations | If the bound expires, a warning is logged and the method proceeds to `flush`; this is not proof every admitted operation finished |
| 4. Persistence flush | The store is flushed, with an error logged and contained if the boundary reports a failure | In durable mode, `flush()` can block on the commit lock held during a journal write, so the drain bound is not a strict total-stop bound |
| 5. Registry stream completes | The registry evicts the endpoint on observing client stream completion and pushes a topology snapshot | Existing clients may still hold an older snapshot or an already-open subchannel |
| 6. Server transport stops | gRPC receives graceful shutdown, waits, then uses a bounded forced fallback; the executor is closed only after server termination is confirmed | If the server is still unconfirmed, the executor remains available; neither wait proves every peer observed the new topology |

![Figure 7.1: The actual listener phase, registration phase, and shard stop sequence.](../figures/ch07-smart-lifecycle.svg)

The client sends `onCompleted()` on its registration observer but does not wait for a deregistration acknowledgement before its `stop(callback)` returns. It then calls `shutdownNow()` on the heartbeat scheduler without awaiting its termination. There is also a callback race to account for: `sendHeartbeat` checks `running` and later calls `onNext`, while `stop` can complete the same observer from another thread. Because gRPC `StreamObserver` calls are not guaranteed thread-safe, a heartbeat that passed the check may overlap `onCompleted`. A robust design would serialize both operations through one stream owner and define when the stop callback may run; current code should not be described as waiting for the heartbeat task or acknowledgement to finish.

### Read the Waits as Separate Contracts

Each wait has a different subject. `InventoryShardDrain` waits for the mutation-admission counter to reach zero; it does not wait for arbitrary reads or the registry watch to converge. The persistence flush waits for the store's synchronous file operation. `InventoryGrpcServerShutdown` waits for the gRPC server, first gracefully and then after the forced fallback. Its executor is kept alive until transport termination is confirmed. These are separate resource owners and the same configured duration does not make them one atomic deadline.

| Stage | What is awaited | On timeout or failure |
| :--- | :--- | :--- |
| Mutation drain | Admitted mutation count reaches zero | Log that the first bound expired, then proceed to `flush()` |
| Persistent flush | Store's commit lock and journal operation complete | The current journal call has no separate timeout; failure is contained, but a stalled write can delay the stop thread |
| gRPC graceful shutdown | Active server calls and transport termination | Request forced shutdown and wait again |
| Executor termination | After the server is terminated, wait for the executor to close; on timeout, call `shutdownNow()` and wait again | The executor can remain alive after the forced bound and produce a warning |
| Spring stop callback | The lifecycle method has completed its own synchronous work | It is not a registry acknowledgement and does not prove clients applied a watch update |

With the default 5-second setting, the mutation drain takes one bound. The server may then use a 5-second graceful wait and a second 5-second forced wait. If it terminates after that fallback, executor shutdown can add its own 5-second graceful wait and 5-second forced wait: up to 25 seconds of configured waits, before registration completion, callbacks, and process-exit time. If the server still has not terminated after the forced server wait, the lifecycle returns after the nominal 15-second drain/server path and deliberately leaves the executor available. Since the journal flush is not time-bounded, neither figure is a hard total-stop deadline. An operational termination grace should exceed the intended path, while the implementation needs a persistence timeout or cancellable/ordered writer before it can claim a strict total bound.

This also explains why “flush after the wait” is not equivalent to “flush within the wait.” The drain's `await` can return false at five seconds, but `PersistentInventoryStore.flush()` then attempts to acquire `commitLock`. If a mutation is holding that lock during `FileChannel.force(true)` or `Files.move`, the stop thread waits for that write. A test that blocks the mutation and verifies the drain timeout should also assert whether it expects the subsequent flush to block; otherwise it only proves the admission wait, not the whole stop duration.

### Readiness and Partial Startup

Readiness should be withdrawn before new mutations are admitted to a shard that is draining. The current health contributor checks the gRPC lifecycle and `RegistryRegistrationLifecycle.isRunning()`. That flag indicates that the registration lifecycle considers itself running; `start()` sets it before creating the heartbeat scheduler, and a reconnect loop can keep it true while the registry has not accepted the latest heartbeat. Readiness is therefore a lifecycle signal, not proof that scheduling has started, registry membership is confirmed, or the shard is reachable end to end. If the deployment needs confirmed registration, it needs an acknowledgement-backed readiness state and a policy for registry outages.

On startup, a bind failure must leave no registered endpoint and must release any executor or partially built server the lifecycle owns. A registry connection failure after binding is a different case: the listener can remain active while registration backs off. Tests should exercise both transitions. On shutdown, a registry stream completion removes the endpoint promptly, but clients may hold a prior resolver snapshot or an already-open channel; the admission gate protects writes until the listener itself stops.

Treat every start step as a resource acquisition with a matching failure path. The Spring store beans are constructed before the transport lifecycle starts; the server lifecycle then creates its application executor and gRPC server, and the registration lifecycle owns its heartbeat scheduler and request observer. If TLS material validation fails, the context should fail before binding. If server creation or bind fails, the server lifecycle must close the executor it created and must not proceed to registration. If registration cannot connect after bind, the current client uses retry backoff and remains a live lifecycle component; it does not unwind the listener automatically. These are different failure policies and should be tested independently.

`SmartLifecycle.stop(Runnable callback)` gives the container a completion signal for a component. The component may perform synchronous cleanup and then run the callback, or start asynchronous cleanup and call it only when owned resources reach the defined end state. The inventory registration lifecycle performs drain, flush, stream completion, and scheduler shutdown on the stopping thread, then returns; it does not await the scheduler's termination or a registry acknowledgement. A delayed flush can therefore delay the Spring stop callback, while the callback itself does not prove registry convergence. A production design should state which conditions the callback means rather than treating it as “all peers have stopped.”

For a deterministic partial-start test, inject a failing bind or a collaborator that rejects the second acquisition. Assert the first acquired resource is closed exactly once, no registration is advertised, readiness remains down, and a later stop call is harmless. For a stop test, block an admitted mutation with a latch, initiate shutdown on a separate test executor, verify a later mutation is rejected, then release the admitted operation and assert the ordering through persistence and transport termination. Use bounded latch waits; do not make a test hang until the build timeout.

### Why `AtomicBoolean` Is Not a Lifecycle State Machine

An atomic flag can make duplicate `stop()` calls idempotent, but it does not serialize all resource acquisition with cleanup. If `start()` sets `running` and has not yet stored its scheduler while `stop()` sees `running`, the stop path may miss the not-yet-assigned resource. If start and stop overlap around server construction, an outer flag can report stopped while the underlying server becomes active. Spring normally sequences lifecycle phases; direct calls, partial-start errors, and tests still need explicit ownership rules.

Model the lifecycle as serialized states such as `NEW`, `STARTING`, `RUNNING`, `STOPPING`, and `STOPPED`, or guard resource assignment and teardown with a lifecycle lock. Acquire resources into local variables, publish them only after successful start, and close every partially acquired resource on failure. Complete Spring's stop callback only after the component's owned cleanup has reached its defined terminal state. If restart is unsupported, reject it clearly instead of resetting a flag without rebuilding all collaborators.

![Figure 7.2: A stop flag makes duplicate cleanup harmless but does not serialize partial start/stop races.](../figures/ch07-idempotent-stop.svg)

### Failure Modes and Design Responses

| Mistake | Result | More precise discipline |
| :--- | :--- | :--- |
| Register before the listener binds | Clients can receive an endpoint that refuses connections | Give the listener a lower phase than registration and unwind failed binds |
| Deregister before closing mutation admission | A client with a stale view can still send a new write | Close the shared admission gate before waiting and completing registration |
| Treat `isRunning()` as registry acknowledgement | Health can remain up while reconnect is pending | Track acknowledged membership if readiness requires it |
| Treat the drain timeout as a total shutdown deadline | A synchronous `flush()` can wait on the persistent commit lock beyond the admission bound | Bound persistence waits separately or label the full stop as potentially unbounded |
| Spend the full transport bound and then give no time to the orchestrator | In-flight callbacks may be terminated as soon as the container grace expires | Budget the drain, graceful wait, forced wait, and exit margin together |
| Use an `AtomicBoolean` as the only resource guard | Concurrent partial start and stop can leak or revive resources | Serialize lifecycle transitions and test failure cleanup |

### Trade-Offs and Limits

Waiting longer can improve the chance that admitted work finishes, but extends deployment time and can exceed the orchestrator's kill deadline. A short wait makes rollout responsive but increases the likelihood of an incomplete operation; persistent ordering then determines what a retry can recover. Registry removal is fast but cannot instantly update every resolver. Readiness controls new routing only after the control plane observes it; the server must still reject new writes locally during drain.

### Worked Verification Route: Read Lifecycle Evidence

At workshop revision `19ad164f0c0abd20fa2ef8ae2f99d3d083a97120`, the lifecycle evidence is split across focused tests. From that repository's root, run:

```bash
mvn -B -fae -pl inventory-server -am \
  -Dtest=InventoryGrpcServerLifecycleTest,\
InventoryServerReadinessHealthIndicatorTest,InventoryShardDrainTest,\
RegistryRegistrationLifecycleTest \
  -Dsurefire.failIfNoSpecifiedTests=false test
```

`InventoryGrpcServerLifecycleTest` checks phase 0, repeated start/stop, failed-bind cleanup, forced termination with an open stream, and restoration of interrupt status. `InventoryServerReadinessHealthIndicatorTest` checks stopped, draining, and ready states. `InventoryShardDrainTest` checks closed admission, flush after the drain window, and contained flush failure; `RegistryRegistrationLifecycleTest` uses an in-process registry to check heartbeat completion, including after a flush failure. These tests establish selected local transitions, not remote resolver convergence, fencing of an old shard, or race freedom in every complete Spring startup/shutdown schedule. Use the test names to identify which invariant a result supports, rather than calling the suite a live deployment drill.

### Recap

- Phase 0 binds the listener before phase 10 registration; stop is the reverse dependency order.
- The shard closes mutation admission, waits, flushes, completes registration, then terminates gRPC.
- Configured waits can total 25 seconds if both server and executor need forced waits; synchronous persistence flush can exceed that path if its commit lock is held by a stalled write.
- Current readiness tracks lifecycle activity, not an accepted registry acknowledgement.
- An atomic flag prevents some duplicate cleanup, not all partial-start or concurrent stop races.

### Further Reading & References
* Spring Framework. (n.d.). *SmartLifecycle Javadoc*. <https://docs.spring.io/spring-framework/docs/current/javadoc-api/org/springframework/context/SmartLifecycle.html>
* gRPC-Java. (n.d.). *Server Javadoc*. <https://grpc.github.io/grpc-java/javadoc/io/grpc/Server.html>
* Oracle. (Java 21). *Virtual Threads*. <https://docs.oracle.com/en/java/javase/21/core/virtual-threads.html>
* Oracle. (Java 21). *StandardSocketOptions: TCP_NODELAY*. <https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/net/StandardSocketOptions.html#TCP_NODELAY>
:::

## Check Your Intuition
*(Answers and reasoning appear in Appendix B.)*

1. Why does this shard close mutation admission and flush before completing its registry stream, even though its gRPC listener is still bound?
2. What does the health contributor actually learn from `RegistryRegistrationLifecycle.isRunning()`?
3. If the drain and each individual graceful and forced server and executor wait can take five seconds, how long must the process termination budget account for before adding exit margin? What remains outside those timed waits?
4. Which race is not prevented by `AtomicBoolean.compareAndSet` alone?
5. What do the workshop's virtual-thread executor and `TCP_NODELAY` setting each control, and which limits remain?

## Cleanroom Brief

Specify a lifecycle protocol for the listener, registry registration, mutation admission, persistence boundary, and owned executor. Keep construction side-effect free and label every readiness transition and shutdown bound.

## Invariants

- The listener binds before the shard is advertised.
- Mutation admission closes before the registry stream is completed.
- Admitted mutations receive a bounded opportunity to finish before persistence flush and server termination.
- A stop callback is not reported complete while owned transport callbacks still require the application executor.
- Restart and partial-start behavior are explicit rather than inferred from an atomic flag.

## Portable Prompt Contract
```{.text .keep-together}
Task: Design or verify an explicit Spring SmartLifecycle sequence for an inventory shard and its registry heartbeat.

Invariants:
- The listener binds before registration is advertised.
- Mutation admission closes before the store flush and registry stream completion.
- Drain, graceful server, forced server, and container waits are accounted for separately; identify that current synchronous flush is not separately time-bounded.
- Partial startup releases every resource it acquired; stop is idempotent without claiming restart support.

Constraints:
- Java 21, constructor wiring, explicit lifecycle phases, no hidden constructor I/O.
- Do not infer accepted membership from a running heartbeat scheduler.
- Do not rely on an AtomicBoolean alone to serialize resource ownership.

Verification:
- Test startup failure, registry outage, drain timeout, flush failure, repeated stop, and interruption with bounded waits.
```

## Applied Exercise: Calculate the Shutdown Budget

Use the configured 5-second mutation drain and the transport's server and executor waits. Draw the sequential path when the server terminates gracefully, when it needs forced termination and the executor also needs a forced stop, and when the server remains unconfirmed and its executor is retained. Calculate the maximum timed-wait path (25 seconds), then mark the separate unbounded risk where a persistent store flush waits for the commit lock held by a slow file write. Choose a Kubernetes termination grace that exceeds the intended timed path with margin, and state why it cannot bound that storage stall today. Explain which endpoint is withdrawn at each stage; do not treat the health endpoint response as proof that all resolvers refreshed.

As a separate source-reading exercise, locate the executor and child socket option in `GrpcServerLifecycle.start()`. Explain who closes the executor, when it must remain available, and one reason a platform-thread pool or managed integration might be chosen instead. State what measurement would support a performance claim; the source configuration alone cannot establish one.

::: {.balanced-chapter-close}
## Prompt Clinic (Common Trap)

An `AtomicBoolean` makes duplicate entry into one stop path easier to guard; it does not make `start()` and `stop()` a serialized transaction. Avoid allocating a scheduler or server after the stop path has already inspected the fields it owns.

## Tiered Hints

1. Draw resource dependencies before assigning numeric phases; lower phases start first and stop last.
2. Close mutation admission and wait before completing the registry request stream; then stop the listener and only afterward close its executor.
3. Keep separate timers for mutation drain, gRPC graceful termination, forced termination, and container grace.

## Verification Gate

Run the focused command in “Worked Verification Route: Read Lifecycle Evidence” for the pinned workshop, or report a designed-but-not-executable lifecycle as a proposal rather than test evidence. When implementation changes, run the full `mvn -B -fae clean verify` gate as well.
:::
