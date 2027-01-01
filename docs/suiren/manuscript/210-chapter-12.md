# Chapter 12: Capstone: Integrating the Resilient Inventory Mesh

*Part IV: Observability, Quality Gates & Capstone Synthesis*

::: lecture
## Learning Objectives

After this chapter, you should be able to trace a real workshop frame through discovery, telemetry, domain mutation, persistence, and SSE; distinguish the current implementation from the stronger semantics proposed earlier; and plan a staged module migration that does not pretend the cleanroom starter already contains the reactor.

## Lecture Notes: Integrate Seams Without Hiding the Gaps

A capstone does not mean that every module belongs in every deployment or that one green build proves distributed correctness. It means each responsibility has one owner, dependencies point in a deliberate direction, and a request's success and failure can be traced through those boundaries. Begin with the code that exists, name each contract, and mark additional exercise work separately.

### The Two Repositories Have Different Coordinates

The public cleanroom starter is `org.suiren:suiren-starter:1.0.0-SNAPSHOT`, a single Maven module using `org.suiren.*`. Its `.proto` contract is a unary lookup and its `GrpcInventoryClient.lookupStock` is intentionally unimplemented at the starting line. The unchanged contract tests cover `Found`, `NotFound`, and `Unavailable`; they do not contain reservation, stream, discovery, persistence, Spring, or capstone tests.

A separately supplied, unpublished starter preview adds a local Spring runtime, fixed-data server, lookup page, and single-container scaffold; it does not add the workshop's registry, shards, persistence, or streaming dashboard. These preview files are not in the published starter revision pinned in Technical Requirements. Chapters 13–14 explain the preview and the separate workshop examples without making either a prerequisite for the original lookup exercise.

The reference workshop is `com.workshop.grpc:grpc-inventory-workshop`, uses `com.workshop.*`, and has a Maven aggregator plus six artifact modules. It is an architecture and implementation reference, not a package-for-package continuation of the starter. If you expand the standalone Suiren starter, retain `org.suiren` in package declarations and Maven coordinates. If you study the workshop's module boundaries, translate names and dependencies explicitly rather than copying its `com.workshop` classes into the cleanroom domain.

### Actual Workshop Module Responsibilities

The root POM lists `proto`, `grpc-transport`, `common-grpc`, `registry`, `inventory-server`, and `inventory-client` in reactor order. The root is an aggregator, not a seventh application artifact.

| Module | Responsibility | Dependency direction |
| :--- | :--- | :--- |
| `proto` | `.proto` contracts and generated messages/stubs | No application-domain dependency |
| `grpc-transport` | Generic channels, streaming multiplexing, retry pacing, server lifecycle, TLS, and telemetry | No `inventory.*`, `registry.*`, or `common-grpc` dependency |
| `common-grpc` | Workshop registry name resolution, shard-aware picking, routing metadata, and protobuf address translation | Depends on `proto` and `grpc-transport` |
| `registry` | Endpoint registration, heartbeat/watch service, and registry server lifecycle | Depends on workshop glue and reusable transport |
| `inventory-server` | Domain store, mutation mapping, shard registration, readiness, persistence, and server adapter | Depends on workshop glue and reusable transport |
| `inventory-client` | Registry/shard sessions, correlated frames, snapshot polling, dashboard, and SSE | Depends on workshop glue and reusable transport |

The graph has shared lower-level modules and no application-to-application dependency. `grpc-transport` is generic; inventory and registry assumptions are supplied by callers. `common-grpc` is intentionally not a generic transport library: its endpoint attributes and routing headers express this workshop's shard and registry contracts.

Figure 12.1 sketches a simplified **runtime** route: the client uses the resolver and picker for discovery and routing, and inventory requests reach the server. Its arrows do not depict Maven dependencies. Use the table above for module responsibilities and dependency direction; the diagram is not a complete POM graph.

![Figure 12.1: Simplified workshop runtime request and discovery paths, not Maven dependency edges.](../figures/ch12-capstone-mesh.svg)

### A Staged Route From the Starter

Use small migration checkpoints; at each checkpoint, run only the tests that actually exist and add new tests only when the exercise asks for them.

The exact tested repository revisions, clone commands, and prerequisites appear in **Technical Requirements & Environment Setup**; the three ways to work are summarized in **How to Use This Book**. The steps below describe a possible *new* migration in your own starter working copy, not a script that converts the pinned reference reactor or a claim that the intermediate modules already exist.

1. **Record the baseline.** Clone the public starter, run `mvn -B -fae clean verify`, and observe the three expected `UnsupportedOperationException` failures. Do not edit `UnaryLookupContractTest`; a fresh baseline is red, not a passing gate.
2. **Complete the single-module lessons.** Implement the lookup adapter against those unchanged tests, add behavioral tests, and establish the measured coverage floor in Chapter 1. Keep that gate active as Chapters 2–3 introduce reservation schema and domain exercises; those behaviors are not silently present in the published starter or its grading tests.
3. **Create a reactor only when module boundaries are understood.** Turn the starter POM into an aggregator, move the schema and generated-code plugin into a `proto` artifact, and give each new module an explicit parent and dependency list. Preserve the package root if continuing the cleanroom book; a workshop-compatible port may choose different coordinates but must label that choice.
4. **Separate generic transport from workshop glue.** Extract channel, lifecycle, TLS, backoff, streaming, and telemetry mechanisms into a module that has no domain or registry imports. Keep shard attributes, registry protobuf conversion, and `TARGET_SKU` / `TARGET_INSTANCE` in workshop-specific glue.
5. **Add services in dependency order.** Build the registry endpoint catalog and watch service; add the inventory domain and gRPC adapters; then add the client resolver, pinned shard sessions, and dashboard. Add Spring Boot, persistence, and browser behavior as explicit exercises rather than claiming they were present in the starter.
6. **Extend evidence and operations.** Move tests with their code and apply PMD and JaCoCo checks to each handwritten module as it is introduced; do not wait until migration is complete to restore the single-module coverage protection. Choose and document module-appropriate floors. Treat TLS profiles, durable snapshots, Prometheus, container probes, and local Kubernetes drills as capabilities with their own configuration and test scope.

At each extraction, move production code and its tests together, repair imports, compile the single affected module, and then run the dependent module's tests. Do not copy `InventoryGrpcServiceTest`, load-balancer tests, or lifecycle tests into the starter's grading suite and describe them as preexisting. The cleanroom starter's grading contract is still the three unary lookup tests until the instructor explicitly adds a new contract in a later edition.

| Checkpoint | Gate that is meaningful there |
| :--- | :--- |
| Add a `proto` module | Generate and compile its stubs; check package options and reserved field tags |
| Add `grpc-transport` | Run generic channel, deadline, flow-control, lifecycle, TLS, and telemetry tests without importing workshop domain packages |
| Add `common-grpc` | Run resolver and picker tests against registry protobuf adapters and shard attributes |
| Add `registry` | Run in-process registration/watch tests and lifecycle termination tests |
| Add `inventory-server` | Run domain, in-process gRPC adapter, drain, persistence, and recovery tests |
| Add `inventory-client` | Run frame correlation, timeout, readiness, dashboard polling, and SSE tests |

The test categories in this table are **tests to write or move as you create those modules**, not names of tests already supplied by the single-module starter. At any unfinished checkpoint, a design checklist is evidence of a plan only. In the separate pinned workshop clone, `mvn -B -fae clean verify` at its root runs the existing reactor tests and configured gates; it does not verify your proposed `org.suiren` migration. In your starter root, the same command verifies only the code, tests, and gates actually present in your working copy.

This sequencing keeps a failing test close to the module that introduced it. A root reactor build later verifies integration and shared gates, but it does not replace focused behavioral assertions or staged operational drills.

#### Proposed Shared Storage Contract

If your migration introduces an `org.suiren` storage interface and both in-memory and persistent implementations, write one behavioral contract suite and run it independently against a fresh instance of each. This is a **proposed exercise**, not a shared suite supplied by the starter or a claim that the workshop's two stores have identical operational guarantees. A fixture factory can create each store with the same controlled clock and clean initial state; the persistent fixture additionally uses a fresh temporary journal. Assert through the public contract, never by editing the original lookup grading tests.

| Shared scenario | Observable contract for each implementation |
| :--- | :--- |
| Seed eight, reserve three | A successful outcome reports five available; a subsequent inspection agrees. |
| Seed five, request six | The defined insufficient-stock outcome leaves all balances and version unchanged. |
| Seed eight, reserve three, then repeat that command and key | Within the retention window, the documented duplicate outcome occurs with five available and no further version increment. |
| From five units, submit two distinct keys reserving four each | Coordinate worker starts; assert one success, one insufficient-stock outcome, and one unit remaining. Do not prescribe which worker wins. |
| Invalid input and stale version, if the interface supports them | Assert the specified rejection and unchanged state; do not infer identical exception or status behavior unless the contract requires it. |

Run each row as an independent test against each fresh fixture. For the concurrent row, use distinct keys, disable an optional expected-version check if the contract permits, and use synchronization primitives rather than sleeps. A coordinated start does not by itself force a particular interleaving; add controlled hooks when a specific race must be observed. Specify the key scope, retained outcome, retention duration, and expected-version semantics before writing assertions. The workshop's composite key does not promise changed-payload conflict; add such an assertion only to an implementation and contract that actually introduce it. Compare observable outcomes and invariants, not private layout or incidental timestamps. Passing both sets of tests would provide evidence for those cases; it would not establish substitutability for untested behavior.

For example, the following **shared test method fragment** uses the workshop's `InventoryStore` and `InventoryMutationOutcome` types. Place it in a JUnit 5 contract test with an abstract `freshStore()` fixture method, import JUnit's `assertInstanceOf` and `assertEquals`, and run the inherited test through separate concrete fixtures for the in-memory and persistent stores. Each fixture supplies a fresh tracker and fixed clock; the persistent fixture also supplies a new temporary journal. These fixture subclasses and this shared suite are not supplied by the starter.

```java
@Test
void retainedRetryDoesNotDeductAgain() {
    InventoryStore store = freshStore();
    assertInstanceOf(InventoryMutationOutcome.Applied.class,
            store.createProduct("create", "SKU-42", "Widget", 8));

    var applied = assertInstanceOf(InventoryMutationOutcome.Applied.class,
            store.reserve("SKU-42", 3, "reserve-1", 0L));
    var duplicate = assertInstanceOf(InventoryMutationOutcome.Duplicate.class,
            store.reserve("SKU-42", 3, "reserve-1", 0L));

    assertEquals(applied.snapshot(), duplicate.snapshot());
    var current = store.inspect("SKU-42").orElseThrow();
    assertEquals(5, current.availableQuantity());
    assertEquals(applied.snapshot().version(), current.version());
}
```

Here `0L` disables the workshop's optional expected-version check; it is not a universal convention. Implement the other rows as shared tests too, and adapt both fixtures and imports if your own `org.suiren` contract uses different names or outcomes. A fixed clock keeps this retry inside the retention window; separate expiry tests must advance a controllable clock.

Run additional persistence-specific tests for restart, original retry expiry, journal format compatibility, and the declared write-failure/read policy. An in-memory implementation cannot promise restart durability, and the current persistent wrapper can expose uncommitted in-memory state after a failed journal write. Either state those differences as separate capabilities or design a stronger common contract and change implementations to meet it; do not pretend storage choices are interchangeable for requirements they do not share. A controlled concurrent test is evidence for its interleaving, not proof of all schedules or cross-process ownership.

### Distilled Mechanics: Three Identities on One Request

Do not conflate an RPC's metadata `correlation-id`, the `StreamFrame.correlation_id` used to complete one client future, and the nested `ReserveRequest.idempotency_key` used by the shard's business deduplication. The first is a searchable request context, the second is a transport-session correlation, and the third is an inventory command identity. A fourth value, the frame's `deadline_epoch_ms`, is an application-supplied absolute timestamp that can trigger a one-time server precheck; it does not limit how long the client waits. That wait is governed by a separate local `Duration` in `InventoryClientSessions`. A single user intent can therefore carry values with different lifetimes, clocks, and owners.

### Worked Request: One Multiplexed Reservation Frame

The workshop does not define a standalone unary `ReserveStock` RPC. A programmatic caller creates a `StreamFrame` whose payload is `reserve_request`, with a frame `correlation_id`, the `deadline_epoch_ms` `int64` field (zero when omitted), `target_sku`, and a nested `ReserveRequest` containing the business `idempotency_key`, SKU, quantity, and expected version. This proto3 scalar has no explicit presence bit here. The frame correlation ID matches a waiting future on the client stream; the nested idempotency key identifies the inventory command. They serve different contracts. No checked-in Java client code sets this epoch field.

`InventoryClientTransportLifecycle.send` delegates to `InventoryClientSessions.send`. The multiplexer first admits the frame correlation and schedules its local response timeout; it does not rewrite `deadline_epoch_ms`. Its writer callback then validates that the frame contains a reserve or allocate request, computes `Math.floorMod(sku.hashCode(), totalShards)`, selects the configured per-shard session, and sends the supplied frame unchanged. `InventoryClientShardSession` pins the bidirectional `MultiplexedSession` to `TARGET_INSTANCE`; the shard-aware picker requires that exact ready logical instance. The shared client interceptor adds valid correlation and W3C trace metadata. The local per-frame default timeout is 10 seconds, and the multiplexer admits up to 1,024 pending correlations. The client does not attach a whole-call gRPC deadline to this long-lived session.

On the server, the telemetry interceptor validates or creates context and scopes MDC around the stream callback. `InventoryMultiplexedStream` validates the frame correlation, applies a one-time deadline precheck only when `deadline_epoch_ms > 0`, and checks optional `target_sku` agreement. Its strict `System.currentTimeMillis() > deadline_epoch_ms` comparison accepts equality; absent (zero) and negative values bypass it. A positive epoch value is compared with the server's wall clock, so skew can cause premature acceptance or rejection. A rejected precheck is encoded as `ErrorDetail` on a correlated response frame—it is not a terminal `DEADLINE_EXCEEDED` status for `MultiplexedSession`. If validation passes, the adapter calls `InventoryMutationDispatcher`, which checks mutation admission, dispatches the domain command, and records application-operation metrics. The stream adapter maps the result to `ReserveResponse` or `ErrorDetail`. `InMemoryInventoryStore` or the opt-in `PersistentInventoryStore` owns stock changes and retry tracking. The product mapper adds the shard's stable logical identity to `served_by_pod`; the response carries the same frame correlation ID so the client can complete the matching future.

When a matching successful command is replayed, the workshop can return a `Duplicate` snapshot response and count the idempotency replay. Its internal key combines operation and payload fields with the caller key, so reusing the caller key with a changed payload is not detected as a conflict. The API returns `deduplicated=true` for a duplicate response, but this is not a universal exact replay of all possible outcomes. Chapter 4's stronger `(scope, caller key) -> (fingerprint, outcome)` contract remains a proposed exercise.

![Figure 12.2: One frame correlation is completed separately from the shard's idempotency decision and stored state.](../figures/ch12-end-to-end-trace.svg)

### Failure and Recovery Walkthrough

For a reproducible starting point, the pinned workshop revision `19ad164f0c0abd20fa2ef8ae2f99d3d083a97120` has a local journal test. From that repository's root, run:

```bash
mvn -B -fae -pl inventory-server -am -Dtest=PersistentInventoryStoreTest -Dsurefire.failIfNoSpecifiedTests=false test
```

Read `PersistentInventoryStoreTest.restoresBalancesVersionsAndRetryKeysWithoutDeductingTwice`: it uses a temporary journal and fixed clock, constructs a second store over the same file, and checks the saved snapshot, `Duplicate` result, available/reserved quantities, and version. It demonstrates local restart and retry behavior for that test fixture, not a live RPC, registry rediscovery, client reconnection, dashboard update, power-loss durability, or cross-host failover. The failure matrix below is broader than this one test; label each untested row as a prediction or add a test/drill that observes it.

If the response does not return before the client's local `Duration`, the multiplexer removes the correlation, completes the future exceptionally with a timeout, and increments `grpc.transport.frames.timeouts`. It does not retract the frame from the shared stream or cancel server work for that frame. The client cannot infer from this timeout whether the server mutated stock. A separate positive `deadline_epoch_ms` can cause the server to reject before dispatch, but the current client neither derives it from the local `Duration` nor sets it; if a caller supplies it, the one-time check is subject to clock skew and cannot cancel work after dispatch. A correlated `ErrorDetail` carrying `DEADLINE_EXCEEDED` is a response payload, not the terminal status of the long-lived RPC, and the future may complete normally with that frame. A native gRPC deadline would instead apply to the whole session. A later request for the same business command must retain the same nested idempotency key and effect-bearing fields; a new frame correlation and local wait duration can be used for the new wait. If the original command already succeeded, the same shard's tracker can return its stored successful snapshot as a duplicate within the five-minute retention window.

If persistence is disabled, an application termination loses the in-memory ledger and retry record. With `grpc.inventory.persistence.enabled=true` and a shard-specific local path, the persistent wrapper writes product and retry state together before acknowledging a changed mutation. On restart, the store restores the saved version and eligible retry record from that journal. This is local single-owner restart recovery, not replicated or cross-host recovery. If journal writing fails, the delegate may already have changed in memory and the wrapper then rejects later mutations; reads can still expose uncommitted delegate state. A clean restart test does not prove rollback, power-loss durability, or safe ownership transfer.

After startup, the shard's registration lifecycle sends heartbeats and the registry pushes a new endpoint snapshot on membership changes. A client with a stale snapshot may still have a ready old subchannel. A new endpoint reusing the stable `inventory-<shardId>` identifier does not fence an overlapping old process. Operationally safe replacement requires one owner and access to the intended journal, or a stronger fencing/replication protocol.

The browser follows a separate display path. `InventoryDashboardController` exposes `GET /events/inventory` as an SSE stream; `InventorySnapshotPollingLifecycle` periodically invokes `ListProducts` and publishes product snapshots to subscribers. The default interval is three seconds. The browser receives refreshed snapshot fragments asynchronously; it does not receive the `MultiplexedSession` response through a mutation endpoint in this controller. Do not claim that a dashboard update is synchronous with the gRPC command response.

### End-to-End Integration Checklist

| Boundary | Check | Evidence limit |
| :--- | :--- | :--- |
| Wire/domain | Generated messages stop at adapters; commands and snapshots remain domain values | A package scan does not prove correct mapping |
| Ownership | Every SKU request uses one fixed topology and a ready matching shard | Fixed-topology tests do not verify migration or fencing |
| Retry | Same command identity is reused across ambiguous attempts | Current composite key does not detect changed-payload caller-key reuse |
| Recovery | Stock, version, and retry record restore together from the same local path | Local restart does not prove replication or hardware durability |
| Lifecycle | Readiness drops, admission closes, flush/deregister/transport order is observed | A drain wait does not strictly bound a blocked journal flush |
| Telemetry | Metadata and MDC values propagate; metric tags remain bounded | Context propagation alone does not create spans |
| Quality gates | Tests, PMD, and JaCoCo match the repository configuration | Passing gates only establish configured checks and asserted cases |

### Trade-Offs and Limits

Every added boundary costs build configuration, mappings, tests, and operational work. Reuse should extract stable mechanics, not force domain-specific types into a generic module. A successful replay test improves confidence only for the tested retention and storage path. A passing reactor and a live demo are useful evidence, but they do not demonstrate cross-host fencing, arbitrary power-loss durability, uniform network conditions, or production-ready capacity planning.

After establishing a disposable deployment and its normal behavior, a team can test one explicitly scoped resilience hypothesis rather than declaring the mesh resilient from its architecture diagram. For example, compare observed request outcomes and telemetry before, during, and after one shard's controlled delay, while watching a separate shard. The comparison does not imply a particular retry, status, or recovery time, and it does not demonstrate process failure, network partition, fencing, or durable failover. [Chapter 15](240-chapter-15.md) describes the safeguards and the full optional experiment; it does not replace the recovery test above.

### Recap

- The starter is one `org.suiren` module; the workshop is a separate `com.workshop.grpc` reactor reference.
- The actual dependency graph separates `proto`, generic `grpc-transport`, workshop `common-grpc`, and three service modules.
- A reservation frame has transport correlation and business idempotency as separate identities; its local wait duration and optional server-precheck timestamp are separate mechanisms.
- Persistent local recovery and SSE snapshots have explicit limits; no automatic distributed failover is implied.
- Integrate one boundary at a time and report exactly which tests and gates ran.
:::

## Check Your Intuition
*(Answers and reasoning appear in Appendix B.)*

1. Trace one `MultiplexedSession` reserve frame through routing, interceptors, validation, mutation, response correlation, and the SSE display path. Where does each invariant live?
2. What changes if file snapshots are replaced with a relational database, and what should remain unchanged?
3. What does conceptual integrity mean when reviewing a pull request built by multiple people or AI agents?
4. Which modules and behaviors are not present in the fresh `suiren-starter` baseline?

## Cleanroom Brief

Map the existing starter to the reference reactor in small dependency-ordered stages, then trace one reserve frame and one timeout/recovery path. Label every proposed exercise feature and preserve the grading tests.

## Invariants

- The standalone book path retains `org.suiren` package and Maven coordinates; the workshop's `com.workshop.grpc` names are labeled as a separate reference.
- Module dependencies remain acyclic and generic transport has no inventory or registry domain dependency.
- One shard owns a SKU for each accepted mutation; local snapshots do not imply replication or fencing.
- A frame timeout, retry record, RPC status, and SSE snapshot are distinct events and identities.
- Verification claims name the actual repository, test phase, PMD rules, and JaCoCo thresholds.

## Portable Prompt Contract
```text
Task: Produce an honest integration plan and trace for one inventory reserve frame using the actual workshop modules and current implementation limits.

Invariants:
- Do not claim the starter already contains reactor modules, persistence, registry, or stream tests.
- Preserve the starter's grading tests and `org.suiren` domain independence.
- Keep `grpc-transport` generic and the module graph acyclic.
- Separate frame correlation, business idempotency, RPC status, and dashboard snapshots.

Constraints:
- Use explicit Maven module dependencies and `@Configuration` / `SmartLifecycle` wiring.
- Label proposed stronger conflict, fencing, rollback, and durability behavior clearly.
- Do not broaden local restart evidence into cross-host failover proof.

Verification:
- Run the unchanged starter contract tests only after Chapter 1 implementation; run the workshop reactor gates only in the workshop repository.
```

## Applied Exercise: Stage the Module Migration

Write a migration checklist from the one-module starter through the six artifact modules. For each stage list the files moved or introduced, the package and Maven coordinate decision, the dependency direction, and a test or build gate that exists at that stage. Mark which tests must be newly written rather than implying they already exist in `suiren-starter`.

## Applied Exercise: Build a Failure Matrix

For the reserve frame, compare: server rejects a stale expected version; client times out before a response; persistence write fails after the in-memory mutation; and the shard restarts from a valid journal before a same-key retry. Record client status, in-memory state, journal state, retry result, metric counter, and what the dashboard may display. State which cases the current code handles and which require a stronger proposed contract.

## Prompt Clinic (Common Trap)

Do not treat a migration diagram as proof that the starter already has the modules, grading tests, or runtime features shown in the workshop. Do not use the stable shard ID as evidence of unique process ownership or the word “deduplicated” as proof of conflict detection for changed payloads.

## Tiered Hints

1. Start with the actual starter POM and three unchanged contract tests; keep the baseline and completed exercise states separate.
2. Draw the reactor from `proto` and `grpc-transport` to workshop glue and service modules; mark every edge.
3. Trace frame correlation, idempotency key, timeout, snapshot write, and SSE polling as distinct steps.

## Verification Gate

For the starter, record the expected red baseline until Chapter 1 is complete. For the workshop, run `mvn -B -fae clean verify` and inspect per-module PMD/JaCoCo results, then run only the live drills whose environment and prerequisites are present. Report local persistence, TLS, Kubernetes, and cross-host evidence at their actual scope.
