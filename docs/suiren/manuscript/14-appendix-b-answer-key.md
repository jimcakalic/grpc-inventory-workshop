# Appendix B: Check Your Intuition — Answer Key & Reasoning

This appendix provides concise answers and reasoning notes for the foundations chapters and the *Check Your Intuition* questions across Chapters 1 through 12. Use it *after* working through each chapter's explanations and architecture seam sketch.

## Part I Foundations: The Network Is Not a Method Call
1. **What does a TCP acknowledgement establish?**
   It acknowledges transport-level receipt of bytes by the remote TCP stack. It does not establish that the gRPC handler ran, read inventory, or committed a mutation.
2. **Why can a deadline expire after a reservation was applied?**
   The server can finish the mutation while its reply is delayed or lost. The client timer only reports that the caller did not receive a completed response within its budget.
3. **What does the in-process starter test not verify?**
   It verifies adapter and service-contract outcomes using gRPC's in-process transport. It does not test DNS, TLS, kernel socket buffers, packet loss, or independent host failure.

## Chapter 1: Why `main()` Breaks at the Network Boundary
1. **Can you assume the server never received the request on `DEADLINE_EXCEEDED`?**  
   **No.** The status code alone does not identify its source or prove that a mutation did not occur. If the client's native RPC deadline expires, the observation is compatible with **Window A** (the request never arrived), **Window B** (the server is still working), or **Window C** (the server finished but the reply was delayed or lost). Application code can also return the same status code; in either case, the caller needs the operation's contract and other evidence before deciding whether a retry is safe.
2. **Why does a TCP ACK not guarantee RPC completion?**  
   A TCP ACK only confirms that bytes arrived at the remote OS kernel's receive buffer. It says nothing about whether application code ran, committed state, or returned a reply.
3. **Which principle is violated when business code catches `StatusRuntimeException` directly?**  
   **Separation of Concerns (SoC)**, **Single Responsibility Principle (SRP)**, and **Information Hiding**. Transport errors should be translated once at the boundary adapter seam.
4. **What does `LookupOutcome.Unavailable` preserve that `null` loses?**
   It names an unavailable result and can carry the gRPC status code for diagnostics or policy. A caller can still ignore the result or use a catch-all, so the type does not force every caller to handle it meaningfully; an exhaustive switch expression over a sealed hierarchy can provide a compile-time completeness check against the hierarchy available at compilation.
5. **How do the three starter cases map to observations and outcomes?**
   The seeded SKU produces a normal reply and `Found`; a missing SKU produces a normal reply and `NotFound`; an unreachable in-process server produces a gRPC status and `Unavailable`. The last test asserts the outcome type rather than a particular status code.

## Chapter 2: Designing the `.proto` Seam Without Leaking State
1. **Why is reusing tag `= 3` worse than renaming a local variable?**  
   Renaming a local variable is checked by the Java compiler at build time. Reassigning a retired `.proto` tag can make old bytes be interpreted as a different field or type because protobuf transmits field numbers, not names; reserve removed numbers and names.
2. **Which code smell appears when domain classes import `org.suiren.proto.v1.*` directly?**  
   **Shotgun Surgery** (and high efferent coupling / violated **DIP**). Wire schema edits scatter changes across domain logic and tests.
3. **Why validate `idempotency_key` at the adapter edge?**  
   **Fail-Fast** boundary validation rejects the empty default `idempotency_key` before it enters the domain command. Separately, a default quantity of `0` fails the positive-quantity requirement.
4. **Which adapter maps a command to a request, and which maps an inbound request to a command?**
   The client adapter maps its domain command to the outbound generated request and maps the reply back to a domain-facing result. A server adapter maps an inbound generated request to a domain command and maps the aggregate outcome to the reply. Each direction belongs at its own process boundary.

## Chapter 3: Objects, Not Bags of Data
1. **How does removing `setStock(int)` protect invariants when an AI agent edits a caller?**  
   Callers cannot force illegal states directly; every mutation must pass through `reserve(...)`, which owns and enforces the invariant.
2. **Which code smell appears when `ReservationService` reads `getStock()`, subtracts `qty`, and calls `setStock(...)`?**  
   **Feature Envy** (paired with an **Anemic Domain Model**). Logic that depends on `InventoryItem`'s state belongs inside `InventoryItem`.
3. **When does a sealed outcome give a compile-time completeness check?**
   An exhaustive switch expression is checked against the permitted variants known when it is compiled. Without a `default`, a newly added variant requires a case when the switch is recompiled against the revised hierarchy. A caller can ignore the result or use a catch-all `default`, so sealed types do not force every caller to make a meaningful decision; separately compiled code is not automatically rechecked.
4. **What if a valid command names a different SKU?**
   `InventoryItem` rejects the ownership mismatch before changing stock. The command was routed to the wrong item's aggregate; treating it as insufficient stock would hide a boundary defect.

## Part II Foundations: State Changes, Retries, and Recovery
1. **What can an at-most-once application-call policy guarantee?**
   It avoids an application-level retry, but does not ensure the server receives or processes the command. If the request is lost, the operation makes no progress; gRPC transparent attempts may still occur before application handling unless the retry subsystem is disabled.
2. **Why store both a fingerprint and an original outcome?**
   The fingerprint distinguishes an exact duplicate from reuse of the same scoped key with a different command. The outcome lets the owner return the defined original decision without applying the mutation again.
3. **Why is a per-key lock insufficient for independent reservations on one SKU?**
   Independent commands have different keys and may hold different retry stripes. Their check-and-update operations still need a shared atomic boundary for the SKU state, such as the workshop's per-key `ConcurrentMap.compute`.
4. **How does an atomic file-name replacement differ from durable survival?**
   An atomic move concerns visibility of a namespace operation when the provider supports it. It does not establish that every file, directory entry, controller, or remote volume survives arbitrary power loss.

## Chapter 4: Timeouts, Retries, and the Idempotency Discipline
1. **What can an at-most-once attempt policy guarantee, and what progress can it fail to make?**
   It can avoid the caller issuing another application-level call, but cannot ensure the server received or completed the first attempt. gRPC may make transparent attempts before handler execution unless its retry subsystem is disabled. If the request is lost, the operation makes no progress; the timeout does not reveal whether it ran.
2. **What should the server return if `idempotency_key="K1"` is reused with `qty=5` after `qty=2`?**  
   Under the proposed contract, a **conflict outcome**—the payload is not an exact retry. The current workshop does not detect this reuse: changed fields produce a different composite internal key and may execute as another command.
3. **Under the proposed contract, why retain a server-side retry record for an ambiguous reservation retry, and how does that differ from retrying a naturally idempotent operation?**
   The proposed contract promises that a repeated reservation does not deduct stock again and returns its defined recorded outcome within its scope and retention window. After a lost reply, the client cannot know whether the non-idempotent subtraction already occurred; the state owner must atomically coordinate the mutation and matching retry record for this design. A read-only lookup or another naturally idempotent effect does not inherently require such a record, although a later read or other side effects may differ. Other contracts can use conditional updates or reconciliation with their own limits.
4. **Does the workshop's five-minute lazy expiry guarantee a bounded retry map?**
   No. An expired key is removed when that key is looked up, so many unique keys that are never revisited can remain in memory. A hard bound needs cleanup or a bounded-store policy, and early eviction shortens the documented retry window.

## Chapter 5: Concurrency Without Shared-Mutable Chaos
1. **What does an immutable Java `record` protect?**
   Its component references are final, so the record's own fields cannot be reassigned after construction. A mutable `List` or other mutable component can still change; a snapshot is deeply immutable only when its reachable component values are immutable or defensively copied.
2. **What happens if you put `synchronized` on a method that makes a slow network call?**  
   Other threads block waiting for the lock while the socket waits (**lock convoy**), collapsing throughput and increasing deadlock risk.
3. **Why does a single-threaded test rarely catch a race condition?**  
   Without concurrent threads interleaving between read and write steps, check-then-act defects never overlap.
4. **Why use distinct keys for independent concurrent reservations?**
   Each distinct key represents an independent command; a shared key intentionally asks whether identical retries are deduplicated. The oversell test should establish that exactly `K` distinct one-unit commands succeed against stock `K`, while a separate shared-key test checks one state transition and duplicate responses.

## Chapter 6: Durability Through Snapshots and Mementos
1. **Why save the idempotency ledger alongside stock counts?**  
   If updated product stock is saved without its retry record, a retry can apply the deduction again. If a retry record is saved without its updated product snapshot, the retry may be suppressed even though the stock change was lost. Persist product state, versions, successful retry records, and original record timestamps as one coherent memento.
2. **How does the Memento pattern persist an aggregate without public setters?**  
   A state owner exports an immutable snapshot for the persistence boundary; a controlled restore path reconstructs valid internal state without exposing setters to ordinary callers.
3. **What does `ATOMIC_MOVE` say, and what does it not prove?**
   It requests an atomic namespace move when the provider supports it; Java may throw `AtomicMoveNotSupportedException`, and replacement behavior is provider-specific. The current journal writes through a stream, closes it, and then forces a separately opened channel; Java SE 21's guarantee for changes since that channel was created does not establish that the earlier stream writes were forced. This is a limitation of the guarantee, not evidence that data loss was observed. Nor does the move prove that directory metadata or every storage layer survives arbitrary power loss. A local restart test is evidence for the tested filesystem and scenario, not a universal durability guarantee.
4. **What may the live process expose after a journal write failure?**
   The delegate mutation ran before the write, so `inspect` and `list` can still expose uncommitted in-memory state. The wrapper records the failure and later mutations and `flush()` fail closed; it does not roll back the delegate.

## Part III Foundations: Liveness, Ownership, and Flow
1. **Why close mutation admission and flush before completing the registry stream?**
   A client may still hold a stale endpoint view while the listener remains bound. Closing the gate rejects new writes, and the flush attempts to finish the local persistence boundary before the registry removes the endpoint and transport stops. The current flush can still wait on the persistent commit lock beyond the drain bound.
2. **What does TTL expiry say about the old process?**
   Only that a heartbeat was not observed within the lease period. A pause or partition can leave the old writer active, so safe ownership transfer requires fencing enforced at the state boundary or an external mechanism that prevents simultaneous writers.
3. **Why does changing `totalShards` move a SKU?**
   The divisor in `Math.floorMod(sku.hashCode(), totalShards)` changes. Deterministic calculation does not copy the SKU's snapshot, versions, or retry records to the new shard.
4. **What does `request(n)` control?**
   It grants inbound message credits to the receiving side. Outbound production is separately guided by `isReady()` and its ready callback; both directions still need application queue limits.

## Chapter 7: Explicit Lifecycle and Graceful Shutdown
1. **Why close mutation admission and flush before the registry stream completes?**
   Clients can keep a stale endpoint while the gRPC listener remains bound. The local gate rejects new mutations during that interval, and persistence gets its cleanup attempt before the registry removes the endpoint. Discovery removal alone does not protect the state owner.
2. **What does `RegistryRegistrationLifecycle.isRunning()` tell the readiness contributor?**
   It reports that the lifecycle's heartbeat scheduler is active. It does not confirm that the registry accepted a registration or that every client applied the latest watch snapshot.
3. **What nominal wait budget results from a full drain and two transport waits?**
   With the default five-second value, the drain plus graceful and forced server waits total 15 seconds. If the server then terminates and the executor requires its graceful and forced waits, the path can include up to 25 seconds of configured waits. If the server remains unconfirmed, the executor is retained after the 15-second server path. Neither is a hard total because `flush()` can block on the persistent commit lock, with callback and process-exit time added.
4. **What race is not prevented by `AtomicBoolean.compareAndSet` alone?**
   A start can publish its flag before assigning a scheduler or server while stop concurrently inspects the resource fields. A serialized lifecycle state machine or lock must coordinate acquisition and cleanup; an atomic stop guard only helps suppress duplicate stop entry.

## Chapter 8: Service Discovery and Shard Routing
1. **Why must two clients with the same topology route a SKU to the same shard?**
   The per-SKU lock and retry ledger are local to the owner. If clients route the same logical command to different shard states, both local checks can succeed and the global invariant is lost.
2. **What can a registry infer from an expired heartbeat?**
   Only that renewal was not observed before TTL. A paused or partitioned process may still accept writes; eviction is not fencing.
3. **Why does changing the shard count require data movement?**
   `floorMod` uses a different divisor, so keys may map to new owners. The function does not move product snapshots, versions, or retry records.
4. **What is the limit of reusing `inventory-<shardId>` as an instance ID?**
   It identifies one logical owner in the workshop. If two processes register the same value, the catalog replaces one endpoint with the other and provides no independent identity or fencing token.

## Chapter 9: Bidirectional Streaming and Backpressure
1. **Why is `StreamObserver.onNext` not safe for concurrent application writers?**
   The observer is not generally thread-safe; concurrent writes can violate message and terminal ordering. Serialize writes and ensure completion or error follows the final message.
2. **Which direction does `request(n)` control?**
   It grants inbound credits to the receiving side. `isReady()` is a separate signal for outbound production; neither one bounds every application queue or message size.
3. **Why does `ProductListStream` need a result-size policy despite using `isReady()`?**
   It copies the complete product list before draining. Readiness controls when responses are emitted, not the memory already used to materialize the result.
4. **What does `maxInFlight` bound, and what can outlive a frame timeout?**
   It bounds pending correlation entries by count, not bytes. The local per-frame `Duration` can expire the future and free a slot, but the frame already written to the shared stream may still be buffered or executing on the server. This local timeout is not the frame's `deadline_epoch_ms` precheck and does not terminate the enclosing bidi RPC.
5. **How do a whole-RPC deadline, the local per-frame `Duration`, and `deadline_epoch_ms` differ?**
   A native gRPC deadline limits the whole RPC; if attached to `MultiplexedSession`, it ends the long-lived call. The local `Duration` expires one client future, removes its correlation, and can leave remote work running. A positive `deadline_epoch_ms` is a caller-supplied absolute timestamp checked once against the server's wall clock before dispatch; zero (including the proto3 default when absent) and negative values skip that check. Clock skew can change its timing, and no timeout observation rolls back work that has started. In the workshop, a server precheck rejection is an `ErrorDetail` inside a correlated response frame, not a terminal status for the bidi RPC; the client code does not derive or set this timestamp from its `Duration`.

## Part IV Foundations: Evidence, Operations, and Limits
1. **What is the difference between correlation context and distributed tracing?**
   A correlation ID is a searchable request value, and `traceparent`/`tracestate` carry W3C context. Propagating those headers does not create spans, sampling decisions, exporters, or a trace backend.
2. **Which inventory tag can look like a pod identity but is actually a logical shard identity?**
   The `pod` tag is populated from `ShardIdentity.instanceId`, defaulting to `inventory-<shardId>`. It is not unique per pod when replicas overlap.
3. **What does 100% JaCoCo class coverage guarantee?**
   It means every counted class had some instrumented code execute. It does not mean every method, branch, invariant, or assertion was tested.
4. **Why is the starter's red test phase not evidence that PMD and JaCoCo passed?**
   The failing Chapter 1 test phase stops the fresh starter build before `verify` goals run. The published starter has no numeric JaCoCo check; after implementing the adapter, the reader adds a measured check to their own copy in Chapter 1.

## Chapter 10: Observability: Logs, Metrics, and Trace Context
1. **Why use a `ServerInterceptor` for timing instead of `System.nanoTime()` in every method?**  
   It applies timing, logging, and metadata propagation uniformly at one seam (**Decorator pattern**), preserving **SRP**.
2. **Difference between a metric and a structured log line?**  
   Metrics aggregate trends across many calls (rate, error count, p95 latency); structured logs capture details of one specific call (`correlationId`, `sku`, `outcome`).
3. **Why keep unique UUIDs out of metric labels?**  
   Every distinct label value creates a new time series in memory (**cardinality explosion**).
4. **Does forwarding `traceparent` create a distributed trace, and what are the MDC keys?**
   No; it propagates trace context but creates no spans or exporter. The MDC keys are `correlationId` and `traceparent`.

## Chapter 11: Automated Architecture Gates (PMD, JaCoCo, and Tests)
1. **Why can 95% line coverage still miss a critical bug?**  
   Coverage proves lines executed, not that assertions verified the right invariants or edge-case behavior.
2. **How does low cyclomatic complexity help humans and AI agents?**  
   Fewer branches make code easier to read, reason about, test, and refactor safely.
3. **How should you respond to a real PMD violation versus a documented false positive, and what safeguards apply if suppression is justified?**
   Investigate and fix or refactor a real violation rather than hiding it. For a confirmed false positive or reviewed, justified exception, document the reason and use the narrowest applicable suppression; rerun the configured check and ensure other findings remain visible. Do not use suppression merely to manufacture a green build.
4. **What does 100% class coverage guarantee about methods and assertions?**
   Only that some instrumented code in each counted class executed. It does not guarantee every method ran or that assertions checked the intended behavior.

## Chapter 12: Capstone: Integrating the Resilient Inventory Mesh
1. **Where does each invariant live in the reserve-frame path?**
   The caller creates the frame; the multiplexer admits its `correlation_id` and schedules a local timeout. The client chooses a shard from the SKU, and the per-shard session pins the stream to a ready `TARGET_INSTANCE`. Interceptors propagate metadata and scope callback MDC; `InventoryMultiplexedStream` validates the frame; `InventoryMutationDispatcher` dispatches the mutation; and the store and retry tracker own stock and duplicate behavior. The matching response completes the waiting future if it remains pending. Separately, the polling lifecycle calls `ListProducts` and publishes snapshots through the SSE controller to the browser; it is not the frame response path.
2. **What changes if local snapshots are replaced with a relational database?**
   Replace the persistence adapter behind `InventoryStore` and preserve the coherent product-plus-retry commit boundary, ordering, and acknowledgement semantics. The current domain contract can remain stable, but the database implementation must provide transactional behavior and migration tests; do not assume a `SnapshotStore` interface already exists.
3. **What is conceptual integrity?**  
   A codebase that feels governed by one coherent set of principles and boundaries rather than a patchwork of conflicting shortcuts.
4. **Which modules and behaviors are absent from the fresh starter?**
   It has one `org.suiren` Maven module, a unary lookup contract, and an intentionally unimplemented client adapter. The reactor, registry, shards, stream sessions, persistence, TLS profile, observability interceptors, dashboard SSE, and corresponding workshop tests are not already present there.
