# Appendix B: Check Your Intuition — Answer Key & Reasoning

This appendix provides concise answers and reasoning notes for the foundations chapters and the *Check Your Intuition* questions across Chapters 1 through 15, with additional guidance for selected applied exercises. Use it *after* working through each chapter's explanations and architecture seam sketch.

## Part I Foundations: The Network Is Not a Method Call
1. **What does a TCP acknowledgement establish?**
   It acknowledges transport-level receipt of bytes by the remote TCP stack. It does not establish that the gRPC handler ran, read inventory, or committed a mutation.
2. **Why can a deadline expire after a reservation was applied?**
   The server can finish the mutation while its reply is delayed or lost. The client timer only reports that the caller did not receive a completed response within its budget.
3. **What does the in-process starter test not verify?**
   It verifies adapter and service-contract outcomes using gRPC's in-process transport. It does not test DNS, TLS, kernel socket buffers, packet loss, or independent host failure.

## Chapter 1: Why `main()` Breaks at the Network Boundary
1. **Can you assume the server never received the request on `DEADLINE_EXCEEDED`?**  
   **No.** The status code alone does not identify its source or prove that a mutation did not occur. If the client's native RPC deadline expires, the observation is compatible with **Window A** (the request never arrived), **Window B** (the server is still working), or **Window C** (the server finished but the reply was delayed or lost). Requests or replies can wait in application, transport, or operating-system buffers; a delay there does not reveal whether the server executed the operation. Application code can also return the same status code; in either case, the caller needs the operation's contract and other evidence before deciding whether a retry is safe.
2. **Why does a TCP ACK not guarantee RPC completion?**  
   A TCP ACK only confirms that bytes arrived at the remote OS kernel's receive buffer. It says nothing about whether application code ran, committed state, or returned a reply.
3. **Which principle is violated when business code catches `StatusRuntimeException` directly?**  
   **Separation of Concerns (SoC)**, **Single Responsibility Principle (SRP)**, and **Information Hiding**. Transport errors should be translated once at the boundary adapter seam.
4. **What does `LookupOutcome.Unavailable` preserve that `null` loses?**
   It names an unavailable result and can carry the gRPC status code for diagnostics or policy. A caller can still ignore the result or use a catch-all, so the type does not force every caller to handle it meaningfully; an exhaustive switch expression over a sealed hierarchy can provide a compile-time completeness check against the hierarchy available at compilation.
5. **How do the three starter cases map to observations and outcomes?**
   The seeded SKU produces a normal reply and `Found`; a missing SKU produces a normal reply and `NotFound`; an unreachable in-process server produces a gRPC status and `Unavailable`. The last test asserts the outcome type rather than a particular status code.
6. **Which interface fits a public browser catalog and an internal bidirectional exchange?**
   A resource-oriented HTTP/JSON interface can be convenient for the public lookup; gRPC is a reasonable candidate for the internal streaming interaction. These are choices to validate with actual consumers and infrastructure, not universal rules. Either needs authentication, timeouts, compatibility and observability policies; mutations also need an explicitly safe retry contract. Offering both adds adapter, testing, and maintenance costs.

## Chapter 2: Designing the `.proto` Seam Without Leaking State
1. **Why is reusing tag `= 3` worse than renaming a local variable?**  
   Renaming a local variable is checked by the Java compiler at build time. Reassigning a retired `.proto` tag can make old bytes be interpreted as a different field or type because protobuf transmits field numbers, not names; reserve removed numbers and names.
2. **Which code smell appears when domain classes import `org.suiren.proto.v1.*` directly?**  
   **Shotgun Surgery** (and high efferent coupling / violated **DIP**). Wire schema edits scatter changes across domain logic and tests.
3. **Why validate `idempotency_key` at the adapter edge?**  
   **Fail-Fast** validation keeps the empty default `idempotency_key` from becoming a valid domain command. In the illustrated mapping, `commandFor` passes the value to the `ReserveCommand` constructor, which rejects it during construction; a server adapter should translate that validation failure into an appropriate gRPC status. Separately, a default quantity of `0` fails the positive-quantity requirement.
4. **Which adapter maps a command to a request, and which maps an inbound request to a command?**
   The client adapter maps its domain command to the outbound generated request and maps the reply back to a domain-facing result. A server adapter maps an inbound generated request to a domain command and maps the aggregate outcome to the reply. Each direction belongs at its own process boundary.
5. **Why test the field rename in binary Protobuf and JSON?**
   Binary Protobuf identifies fields by number, whereas JSON uses names, so retaining a tag can preserve binary readability while breaking a name-based consumer. ProtoJSON has specific default and unknown-field rules; ordinary JSON contracts can differ. Test the actual serializer settings, old and new consumers, and semantic meaning rather than assuming a successful binary parse covers the JSON path.

## Chapter 3: Objects, Not Bags of Data
1. **How does removing `setStock(int)` protect invariants when an AI agent edits a caller?**  
   Callers cannot force illegal states directly through a public setter; the illustrated mutation passes through `reserve(...)`, which owns the stock decision and checks the invariant. That encapsulation alone does not make concurrent calls safe: shared access still needs an appropriate coordination policy.
2. **Which code smell appears when `ReservationService` reads `getStock()`, subtracts `qty`, and calls `setStock(...)`?**  
   **Feature Envy** (paired with an **Anemic Domain Model**). Logic that depends on `InventoryItem`'s state belongs inside `InventoryItem`.
3. **When does a sealed outcome give a compile-time completeness check?**
   An exhaustive switch expression is checked against the permitted variants known when it is compiled. Without a `default`, a newly added variant requires a case when the switch is recompiled against the revised hierarchy. A caller can ignore the result or use a catch-all `default`, so sealed types do not force every caller to make a meaningful decision; separately compiled code is not automatically rechecked.
4. **What if a valid command names a different SKU?**
   `InventoryItem` rejects the ownership mismatch before changing stock. The command was routed to the wrong item's aggregate; treating it as insufficient stock would hide a boundary defect.
5. **How should the proposed `InventoryHelper` responsibilities be assigned?**
   An adapter translates wire requests and domain outcomes; `InventoryItem.reserve` owns the stock decision. Give any further collaborator a real, cohesive responsibility rather than renaming the grab bag. Inspect domain imports and run tests for successful and rejected reservations, including unchanged stock after rejection. Explicit constructors and descriptive names support review but do not prove the rule or thread safety.

## Part II Foundations: State Changes, Retries, and Recovery
1. **What can an at-most-once application-call policy guarantee?**
   It avoids an application-level retry, but does not ensure the server receives or processes the command. gRPC transparent attempts may still occur before application handling unless the retry subsystem is disabled. If no transport attempt reaches the handler before the call ends, the handler makes no progress on that operation.
2. **Why store both a fingerprint and an original outcome?**
   The fingerprint distinguishes an exact duplicate from reuse of the same scoped key with a different command. The outcome lets the owner return the defined original decision without applying the mutation again.
3. **Why is a per-key lock insufficient for independent reservations on one SKU?**
   Independent commands have different keys and may hold different retry stripes. Their check-and-update operations still need a shared atomic boundary for the SKU state, such as the workshop's per-key `ConcurrentMap.compute`.
4. **How does an atomic file-name replacement differ from durable survival?**
   An atomic move concerns visibility of a namespace operation when the provider supports it. It does not establish that every file, directory entry, controller, or remote volume survives arbitrary power loss.

## Chapter 4: Timeouts, Retries, and the Idempotency Discipline
1. **What can an at-most-once attempt policy guarantee, and what progress can it fail to make?**
   It can avoid the caller issuing another application-level call, but cannot ensure the server received or completed the first attempt. gRPC may make transparent attempts before handler execution unless its retry subsystem is disabled. If no attempt reaches the handler before the call ends, the handler makes no progress; a timeout alone does not reveal whether it ran.
2. **What should the server return if `idempotency_key="K1"` is reused with `qty=5` after `qty=2`?**  
   Under the proposed contract, a **conflict outcome**—the payload is not an exact retry. The current workshop does not detect this reuse: changed fields produce a different composite internal key and may execute as another command.
3. **Under the proposed contract, why retain a server-side retry record for an ambiguous reservation retry, and how does that differ from retrying a naturally idempotent operation?**
   The proposed contract promises that a repeated reservation does not deduct stock again and returns its defined recorded outcome within its scope and retention window. After a lost reply, the client cannot know whether the non-idempotent subtraction already occurred; the state owner must atomically coordinate the mutation and matching retry record for this design. A read-only lookup or another naturally idempotent effect does not inherently require such a record, although a later read or other side effects may differ. Other contracts can use conditional updates or reconciliation with their own limits.
4. **Does the workshop's five-minute lazy expiry guarantee a bounded retry map?**
   No. An expired key is removed when that key is looked up, so many unique keys that are never revisited can remain in memory. A hard bound needs cleanup or a bounded-store policy, and early eviction shortens the documented retry window.
5. **How many attempts fit the 800 ms example, and is that enough to make a retry safe?**
   Three planned attempts cost at most 740 ms; four require 1,020 ms under the stated assumptions. Timing alone does not establish safety after a lost reply. An appropriate atomic replay contract, stable key and payload, retained record, correct ownership, and recovery assumptions are also necessary; otherwise reconcile the uncertain command. Three attempts can increase offered load up to threefold, and jitter spreads that load rather than eliminating it.
6. **What happens at the retention boundary and just after it, and why preserve the original timestamp?**
   At exactly five minutes the workshop still recognizes the recorded key; one nanosecond later it is expired, so the next lookup removes it and the supplier can run again. Export and restore also exclude records after that boundary. Preserving the original timestamp prevents a restart or replay from silently renewing the retention period. The controlled-clock test counts supplier calls; it does not establish a stock deduction or durable recovery.

## Chapter 5: Concurrency Without Shared-Mutable Chaos
1. **What does an immutable Java `record` protect?**
   Its component references are final, so the record's own fields cannot be reassigned after construction. A mutable `List` or other mutable component can still change; a snapshot is deeply immutable only when its reachable component values are immutable or defensively copied.
2. **What happens if you put `synchronized` on a method that makes a slow network call?**  
   Other threads needing that lock wait while the slow operation holds it, serializing unrelated work and potentially reducing throughput. A deadlock requires an additional cyclic dependency, not merely a slow operation.
3. **Why does a single-threaded test rarely catch a race condition?**  
   Without concurrent threads interleaving between read and write steps, check-then-act defects never overlap.
4. **Why use distinct keys for independent concurrent reservations?**
   Each distinct key represents an independent command; a shared key intentionally asks whether identical retries are deduplicated. The oversell test should establish that exactly `K` distinct one-unit commands succeed against stock `K`, while a separate shared-key test checks one state transition and duplicate responses.
5. **Which coordination boundary fits independent reservations or an atomic two-SKU bundle?**
   Per-SKU updates suit independent decisions; fixed SKU stripes offer bounded lock count when occasional collisions are acceptable, while one global lock can be a simple choice for low-contention local coordination but serializes unrelated work. A bundle needs a wider protocol: ordered distinct locks used by all relevant readers and writers, or an appropriately isolated transaction, with partial-failure handling. A reader requiring a coherent two-SKU view must hold the applicable locks throughout that observation. A saga permits intermediate states and changes the all-or-nothing visibility contract.
6. **What happens when a new command expects version 2 but the product is at version 3?**
   The computation returns the existing snapshot to retain it in the map and places `VersionConflict` in the local outcome holder. The mapper translates it to `ABORTED`: the unary path reports an RPC error, whereas the multiplexed path sends a correlated error frame without necessarily terminating the stream. The holder is not the atomicity boundary; `compute` is the per-SKU transition boundary. A previously recorded successful duplicate may be replayed before the version check.

## Chapter 6: Durability Through Snapshots and Mementos
1. **Why save the idempotency ledger alongside stock counts?**  
   If updated product stock is saved without its retry record, a retry can apply the deduction again. If a retry record is saved without its updated product snapshot, the retry may be suppressed even though the stock change was lost. Persist product state, versions, successful retry records, and original record timestamps as one coherent memento.
2. **How does the Memento pattern persist an aggregate without public setters?**  
   A state owner exports an immutable snapshot for the persistence boundary; a controlled restore path reconstructs valid internal state without exposing setters to ordinary callers.
3. **What does `ATOMIC_MOVE` say, and what does it not prove?**
   It requests an atomic namespace move when the provider supports it; Java may throw `AtomicMoveNotSupportedException`, and replacement behavior is provider-specific. The current journal writes through a stream, closes it, and then forces a separately opened channel; Java SE 21's guarantee for changes since that channel was created does not establish that the earlier stream writes were forced. This is a limitation of the guarantee, not evidence that data loss was observed. Nor does the move prove that directory metadata or every storage layer survives arbitrary power loss. A local restart test is evidence for the tested filesystem and scenario, not a universal durability guarantee.
4. **What may the live process expose after a journal write failure?**
   The delegate mutation ran before the write, so `inspect` and `list` can still expose uncommitted in-memory state. The wrapper records the failure and later mutations and `flush()` fail closed; it does not roll back the delegate.

### Applied Exercise: Choose a Commit Boundary

The target commits the stock, version, original retry outcome, and timestamp coherently; an unexpired retry returns the prior outcome. The current snapshot wrapper has unfenced reads after a write failure, no delegate rollback, and the separately opened force channel does not establish power-loss durability. A definite abort leaves the prior committed state; a lost reply or uncertain commit needs recovery or reconciliation before exposing uncertain state or accepting conflicting mutations. An old backup can discard acknowledged changes and retry records.

A transactional database is one defensible choice when its configured isolation and durability satisfy the stated failure scope, at the cost of infrastructure and contention. Test both abort visibility and an ambiguous-reply retry after recovery; a local restart test alone does not establish those guarantees. An ordered journal is another choice if its framing, commit, replay, and storage assumptions are explicitly implemented and tested.

## Part III Foundations: Liveness, Ownership, and Flow
1. **Why close mutation admission and flush before completing the registry stream?**
   A client may still hold a stale endpoint view while the listener remains bound. Closing the gate rejects new writes, and the shard attempts a flush before completing its registry stream and stopping transport. The registry may remove the endpoint earlier after a stream failure or TTL expiry; the shard does not control that timing. The current flush can still wait on the persistent commit lock beyond the drain bound.
2. **What does TTL expiry say about the old process?**
   Only that a heartbeat was not observed within the lease period. A pause or partition can leave the old writer active, so safe ownership transfer requires fencing enforced at the state boundary or an external mechanism that prevents simultaneous writers.
3. **Why can changing `totalShards` move a SKU?**
   The divisor in `Math.floorMod(sku.hashCode(), totalShards)` changes, so some remainders can change while other SKUs remain on the same shard. Deterministic calculation does not copy a moved SKU's snapshot, versions, or retry records to the new shard.
4. **What does `request(n)` control?**
   It grants inbound message credits to the receiving side. Outbound production is separately guided by `isReady()` and its ready callback; both directions still need application queue limits.

## Chapter 7: Explicit Lifecycle and Graceful Shutdown
1. **Why close mutation admission and flush before the registry stream completes?**
   Clients can keep a stale endpoint while the gRPC listener remains bound. The local gate rejects new mutations during that interval, and persistence gets its cleanup attempt before the shard completes its registry stream. The registry may remove the endpoint earlier because of stream failure or TTL expiry; discovery removal alone does not protect the state owner.
2. **What does `RegistryRegistrationLifecycle.isRunning()` tell the readiness contributor?**
   It reports the lifecycle's running flag, which is set before scheduler creation. It does not confirm that the heartbeat scheduler has started, the registry accepted a registration, or every client applied the latest watch snapshot.
3. **What nominal wait budget results from the drain and individual transport and executor waits?**
   With the default five-second value, the drain plus graceful and forced server waits total 15 seconds. If the server then terminates and the executor requires its graceful and forced waits, the path can include up to 25 seconds of configured waits. If the server remains unconfirmed, the executor is retained after the 15-second server path. Neither is a hard total because `flush()` can block on the persistent commit lock, with callback and process-exit time added.
4. **What race is not prevented by `AtomicBoolean.compareAndSet` alone?**
   A start can publish its flag before assigning a scheduler or server while stop concurrently inspects the resource fields. A serialized lifecycle state machine or lock must coordinate acquisition and cleanup; an atomic stop guard only helps suppress duplicate stop entry.
5. **What do the workshop's virtual-thread executor and `TCP_NODELAY` setting each control, and which limits remain?**
   The executor runs application tasks supplied by gRPC; `TCP_NODELAY` disables Nagle's algorithm on the accepted sockets when enabled. Neither guarantees latency, thread-safe state, unlimited capacity, or removal of network buffering and HTTP/2 flow control. The lifecycle waits for server termination before closing its application executor.

## Chapter 8: Service Discovery and Shard Routing
1. **Why must two clients with the same topology route a SKU to the same shard?**
   The per-SKU lock and retry ledger are local to the owner. If clients route the same logical command to different shard states, both local checks can succeed and the global invariant is lost.
2. **What can a registry infer from an expired heartbeat?**
   Only that renewal was not observed before TTL. A paused or partitioned process may still accept writes; eviction is not fencing.
3. **Why does changing the shard count require data movement?**
   `floorMod` uses a different divisor, so keys may map to new owners. The function does not move product snapshots, versions, or retry records.
4. **What is the limit of reusing `inventory-<shardId>` as an instance ID?**
   It identifies one logical owner in the workshop. If two processes register the same value, the catalog replaces one endpoint with the other and provides no independent identity or fencing token.

### Applied Exercise: Compare Placement Decisions

For `SKU-42`, modulo stays at shard 2 while the supplied rendezvous ranking moves from 2 to 3. For `SKU-43`, modulo moves from 0 to 3 while rendezvous stays at 0. These two examples do not establish the workload's remapping rate or bytes moved. For a moved key, transfer coherent product state, version, and retained retry records with original times; quiescence or enforced fencing must prevent old or stale writers from racing the transition. The workshop supplies discovery and routing, not that migration or fencing protocol.

Rendezvous can be a defensible choice when membership changes matter, provided clients agree on membership, stable scores, and ties. It trades a placement property for candidate-scoring and coordination costs. Measure key and byte movement, skew, routing cost, and transition behavior before adopting it; fewer remapped keys do not alone guarantee safe or cheaper migration.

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
6. **Which RPC shape fits each conversation, and what remains to design?**
   Unary calls are a reasonable starting point for occasional lookups with independent deadlines, at the cost of per-call overhead. Bound concurrent calls, reject or defer work at saturation, and retry a failed lookup only under a bounded policy. A bidi session may suit independently answered commands over time, but correlation and cleanup add complexity. Bound pending work and queues, reject or pause at capacity, serialize writes, and reconnect under a bounded policy. Unanswered mutations remain uncertain after interruption; retry them only under a safe idempotency contract. Neither shape automatically bounds memory or proves better performance.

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
5. **How do you observe reservation attempts separately from session outcomes?**
   Define an operation-level indicator with a consistent attempt denominator, result and timeout categories, and window; it requires additional instrumentation. Use the existing terminal RPC outcomes for a separate session-level view. Protected correlation-aware logs can help investigate individual failures without identifier labels; spans, sampling, and export need a separately designed tracing integration. A frame timeout does not establish whether the server committed the mutation.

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
   The caller creates the frame; the multiplexer admits its `correlation_id` and schedules a local timeout. The client chooses a shard from the SKU, and the per-shard session pins the stream to a ready `TARGET_INSTANCE`. Interceptors propagate metadata and scope callback MDC; `InventoryMultiplexedStream` checks the correlation, an optional positive frame deadline, and any supplied `target_sku` against the request SKU. Validation failures produce correlated error payloads rather than necessarily terminating the RPC. `InventoryMutationDispatcher` dispatches the mutation; the store and retry tracker own stock and duplicate behavior, using the nested command's idempotency key rather than the frame correlation. The matching response completes the waiting future if it remains pending. Separately, the polling lifecycle calls `ListProducts` and publishes snapshots through the SSE controller to the browser; it is not the frame response path.
2. **What changes if local snapshots are replaced with a relational database?**
   Replace the persistence adapter behind `InventoryStore` and define the desired coherent product-plus-retry commit boundary, ordering, and acknowledgement semantics. For a changed mutation, the current wrapper writes product and retry state together before returning success; it does not roll back its delegate on a failed write, and reads can expose the changed in-memory state. The domain contract can remain stable only if it expresses the required behavior; the database implementation needs an explicit transaction, failure-visibility policy, and migration tests. Do not assume a `SnapshotStore` interface already exists.
3. **What is conceptual integrity?**  
   A codebase that feels governed by one coherent set of principles and boundaries rather than a patchwork of conflicting shortcuts.
4. **Which modules and behaviors are absent from the fresh starter?**
   It has one `org.suiren` Maven module, a unary lookup contract, and an intentionally unimplemented client adapter. The reactor, registry, shards, stream sessions, persistence, TLS profile, observability interceptors, dashboard SSE, and corresponding workshop tests are not already present there.

## Chapter 13: Server-Rendered Lookup and Live Inventory Snapshots
1. **What happens without htmx?**
   The browser submits an ordinary GET, and `GET /lookup` renders the complete page.
   With the enhancement, the separate POST route returns a fragment for the existing target; both routes are read-only lookups, not evidence that POST is generally idempotent.
2. **Why is the preview initially pending despite the example data?**
   The example server has fixed data, but the learner's client adapter is still unfinished and does not issue the lookup.
3. **Does a snapshot acknowledge a mutation or guarantee freshness?**
   No. The workshop independently polls for snapshots; a result may be delayed or stale, and is not the command's response.
4. **What can reconnect and `beforeend` cause?**
   Replayed snapshots can duplicate articles, and appended history can grow without a bound.
5. **How might the lookup and an offline editor lead to different UI choices?**
   Server-rendered HTML with optional htmx fits a small lookup with a server-owned result and a normal-form fallback, at the cost of maintaining server-rendered routes and fragment contracts; enhancement also depends on the script being available. A state-heavy offline editor might justify React or Angular and additional client tooling, but the team must build and test offline persistence, synchronization, conflict handling, security, and accessibility. Other choices can be defensible given different team and deployment constraints.
   In either design, validate mutations and retry behavior on the server, keep target IDs unique, and configure caching for the response representation and its sensitivity.

### Applied Exercise: Trace and Improve the Display

For the evidence ledger, the feed test asserts that a new subscriber receives the latest recorded snapshot and that advancing versions reach the subscribers. The polling test invokes a controlled callback twice and verifies only one `listProducts` call while the earlier poll is active. The additional working-tree MockMvc test requests the controller's SSE route and asserts the `snapshot` event, escaped SKU/name/pod text, and selected numeric fields; it is not present at the pinned workshop revision. It does not verify htmx insertion or browser reconnect behavior, which need a browser test or a reported live observation. Each check establishes only the boundary and cases it actually exercises.

### Applied Exercise: Design a Shard-Recovery Evidence Ledger

Record the initial product state and process identity, registry removal and replacement, session failure and reconnection, and the replacement's directly observed state separately. The registry/watch, shard-session, and feed tests in Chapters 8–9 and 13 cover selected components; they are not one end-to-end recovery test. A failed future does not establish that the original mutation did not run, and a reconnect does not replay it. Verify single ownership, safe retry assumptions, a bounded observation window, control behavior, and cleanup before any authorized live run.

For `inventory-0` and `SKU-43`, compare actual version and stock at the replacement with the poll result, `snapshot` event, and browser insertion. The feed retains its prior entry when the same key arrives with an equal or lower version; a reconnect can replay that retained entry, and `beforeend` can append it again. A directly observed version 3 after version 2, followed through each separate boundary, supports a stronger claim than a repeated article but does not prove fencing, power-loss durability, or cross-host recovery. If no live investigation occurred, record those observations as **not run**.

## Chapter 14: From a Local Process to a Container
1. **Why can't the pinned starter run the container walkthrough?**
   That published revision lacks the application runtime and `Containerfile`; the walkthrough requires the separately supplied preview.
2. **Does an image build with `-DskipTests` establish test success?**
   No. Test sources compile, but tests do not execute; run and report normal Maven verification separately.
3. **Why does the web port work but not host gRPC on port 9091?**
   Only web port `8080` is published. The gRPC server listens on loopback within the container's network context.
   For a Kubernetes Service, also check listener binding, selector labels, ready EndpointSlices, and the Service and target ports; a caller's `localhost` is not another Pod.
4. **Why does a StatefulSet or single-host drill not prove durable multi-host failover?**
   Stable identity alone does not provide replication, fencing, or durable shared storage, and a single-host observation does not test independent host failure.
5. **What does a client verify, and what does mTLS add?**
   It validates the server's certificate chain against trusted authority material and checks the intended peer name. With mTLS, the server additionally verifies a client certificate; that authentication alone does not authorize an operation.
6. **Why might Kubernetes fail to use a successfully built Podman image?**
   Cluster nodes may use a different image store, VM, architecture, or registry. The exact image must be available to each eligible node; a cached mutable tag can also refer to an older build.
   A digest identifies the intended content more precisely than a mutable tag; verify its provenance and node availability separately.
7. **Which deployment fits one local demonstration?**
   A supervised process is often sufficient; a single container can help demonstrate packaging. Coordinated multi-workload deployment or rollout needs may justify Kubernetes, but its networking, security, upgrades, storage, and application recovery still need ownership. Podman and Kubernetes are different layers, not mutually exclusive choices.
   Diagnose resource limits, signal forwarding, mount permissions, and probe behavior at their respective boundaries; a passing image build establishes none of them.
8. **How do server TLS, mTLS, and proxy termination differ?**
   Server TLS lets a client verify the intended server; mTLS additionally authenticates a client certificate when the listener requires it. Choose based on the threat model and identity needs, including issuance and rotation costs. If a proxy terminates TLS, decide explicitly how the next hop is protected, which identity the application trusts, and how authorization is enforced.

### Applied Exercise: Read the Container Replay and Drain Drill

Shard 0 alone receives the named volume and persistence path. The direct create and replenishment calls target `127.0.0.1:19091`; the first summary checks one item and four units added. After the requested stop, registry absence, restart on the same volume, readiness, and registry presence, the same `phase5-replenish` key and quantity 4 are sent again. The checked retry summary reports one item and zero units added; the later list text contains `"available": 14`. This is a different summary from the first call, not an assertion that the same response is replayed.

Add an explicit parsed list and version check for the specific product **before** retrying if you need separate evidence of the state recovered at startup; then associate the post-retry values with that product. Independently observe any admitted in-flight operations and graceful lifecycle completion: a 30-second engine stop can force termination, and registry removal alone does not establish drain, flush, or fencing. Neither this run nor `-ValidateOnly` establishes power-loss durability, client-session routing, TLS, or cross-host recovery. Validation checks syntax and selected asset text only. Record live results as **not run** if unavailable and inspect the uniquely named resources after attempted cleanup; its failure-tolerant calls do not guarantee removal.

### Applied Exercise: Design a Secure Drain Evidence Ledger

For the chosen hop, record the expected server name and trust anchor, plus the required client identity for mTLS. A successful authenticated request and a specific rejected handshake are separate observations; a network failure is inconclusive about certificate enforcement. Record a protected callback log with the selected correlation and trace-parent values, but inspect propagated metadata or a focused test for `tracestate` and use the callback-restoration tests for selected MDC cleanup cases. Header propagation does not create a span, and IDs do not belong in metric tags.

Record the process identity, scrape times, bounded meter tags, and actual call/outcome counter deltas and duration samples; background traffic affects them, and process replacement may reset counters. Observe readiness and registry watch separately before and during the owned shard's stop. Neither an unavailable scrape nor a stale dashboard entry establishes the final gauge or successful recovery. The registration lifecycle closes admission, waits within a limit, attempts a flush, and completes its heartbeat stream; a flush can fail or stall, and the observations do not prove power-loss durability or fencing. Restrict the environment and endpoints, set stop conditions, protect credentials and logs, and remove only owned resources. If no live run occurred, label each live result **not run** rather than filling it with expected values.

## Chapter 15: Controlled Experiments With Chaos
1. **Why is an in-process test not equivalent to observing a running system under a disturbance?**
   An in-process test controls particular inputs and callbacks, while the local experiment observes selected real process wiring, timing, and interactions. Neither alone proves every failure case.
2. **Does an old dashboard record establish healthy polling or shard unavailability?**
   No. Unchanged versions may not be republished, and a stalled or disconnected feed can retain old content. Compare timed shard probes, logs, metrics, and stream state.
3. **What if both direct shard probes become slow?**
   The comparison reveals a possible shared slowdown or other confounder, not its cause. Both shards share a host and measuring tools, so investigate before attributing the result.
4. **Why inspect all assault settings before latency injection?**
   Endpoint updates are partial: omitted settings can remain enabled, unintentionally expanding the intervention. Confirm the full configuration and disable unrelated assaults.
   `level: 1` selects eligible watched invocations for the configured request assault; it does not create a network partition. Keep injection disabled by default and use only the verified isolated local environment.
5. **What evidence supports a claim about a status, retry, or failover?**
   Record actual client statuses and server logs; establish a retry from correlated attempts and failover from ownership and data-continuity observations. An injected exception alone establishes none of them.
   Proxy advice may throw outside normal application status mapping. `grpcurl` wall time also includes process and network overhead, and a quiet dashboard alone does not establish health; correlate direct probes, timestamps, stream state, and metrics.
6. **Which evidence route fits each uncertainty?**
   Start with a deterministic test of the status mapping, a real-network positive and negative handshake for the TLS name, and a bounded runtime experiment with correlated attempts for the suspected retry. Complement these with integration tests, logs, metrics, or focused regression tests as appropriate. Do not run injection without the chapter's isolated environment, stop conditions, and restoration; each observation remains limited to the tested setup.
