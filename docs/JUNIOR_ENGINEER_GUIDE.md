# Engineering Tutorial & Learning Guide: `grpc-inventory-workshop`

Welcome to `grpc-inventory-workshop`. This guide is a **hands-on tutorial** designed to take a junior engineer from basic Java services to building **resilient, distributed gRPC systems**. Rather than telling you to "study" a file, every section embeds the actual design concepts, code snippets from this repository, and the distributed-systems reasoning behind them.

---

## Table of Contents

1. [System Architecture & Module Boundaries](#1-system-architecture--module-boundaries)
2. [Why Explicit gRPC-Java Instead of Starters](#2-why-explicit-grpc-java-instead-of-starters)
3. [Service Discovery & Failure Detection (`registry` + `common-grpc`)](#3-service-discovery--failure-detection-registry--common-grpc)
4. [Object-Oriented Design & Java 21 Idioms in This Codebase](#4-object-oriented-design--java-21-idioms-in-this-codebase)
5. [Shard-Local Concurrency & Atomic State (`inventory-server`)](#5-shard-local-concurrency--atomic-state-inventory-server)
6. [Idempotency: Making Retries Safe Across Network Failures](#6-idempotency-making-retries-safe-across-network-failures)
7. [Correlated Unary-over-Bidirectional-Stream Multiplexing (`inventory-client`)](#7-correlated-unary-over-bidirectional-stream-multiplexing-inventory-client)
8. [Testing Distributed Code Deterministically (No Reflection)](#8-testing-distributed-code-deterministically-no-reflection)
9. [Observability, Chaos Engineering & Failure Terminology](#9-observability-chaos-engineering--failure-terminology)
10. [Hands-On Lab Exercises](#10-hands-on-lab-exercises)
11. [Container Smoke, Readiness & Failover Drills](#11-container-smoke-readiness--failover-drills)

---

## 1. System Architecture & Module Boundaries

Visual diagrams (both SVG and PNG) are located in `docs/diagrams/`:

* `docs/diagrams/system-architecture.svg` / `.png` — Full topology across UI, client gateway, registry, shards, and observability.
* `docs/diagrams/registry-discovery-flow.svg` / `.png` — Heartbeat registration, watch-stream pushes, and eviction on process failure.
* `docs/diagrams/bidi-stream-multiplexing.svg` / `.png` — How concurrent requests share one persistent HTTP/2 bidirectional stream.

The project is split into six Maven modules (plus the reactor parent) so that **wire contracts**, **reusable transport**, **discovery**, **stateful shards**, and **edge gateway logic** never leak into each other:

| Module | Role | Key Distributed Concept |
| :--- | :--- | :--- |
| `proto` | Protobuf v3 schemas (`registry.proto`, `inventory.proto`) | Contract-first schema evolution |
| `grpc-transport` | `client`, `retry`, `routing`, `server`, `security`, and `telemetry` building blocks | Reusable channel, frame, retry, lifecycle, TLS, correlation, MDC, and SLI mechanics |
| `common-grpc` | `RegistryNameResolver`, `EndpointAddressTranslator`, `ShardAwareLoadBalancer`, `RoutingHeaders` | Workshop protobuf discovery adapter and inventory shard/SKU routing policy |
| `registry` | `EndpointCatalog`, `GrpcRegistryService`, lifecycle server | Lease/heartbeat-based membership tracking |
| `inventory-server` | `InventoryGrpcService`, product/stock mutators, registry and Netty lifecycles | Atomic product commands, idempotency, and observable server streams |
| `inventory-client` | `InventoryClientTransportLifecycle`, per-shard sessions, snapshot feed, dashboard | Shard-pinned multiplexing and live SSE presentation |

`grpc-transport` depends only on gRPC, Micrometer, SLF4J, and Spring lifecycle APIs; it has no dependency on `common-grpc`, `registry`, or any `inventory` package. Its generic correlated-frame contract, jittered retry policy, endpoint-subchannel state wrapper, server lifecycle/draining, TLS validation, and telemetry interceptors are reusable in another Java 21 gRPC service. The inventory protobuf `CorrelatedFrame` adapter stays in `inventory-client`; registry protobuf translation, service-name discovery, shard attributes, and SKU affinity stay in `common-grpc`. The applications consume `grpc-transport` directly rather than forwarding through duplicate wrappers in `common-grpc`.

---

## 2. Why Explicit gRPC-Java Instead of Starters

Many Spring Boot projects pull in third-party gRPC starters that hide `io.grpc.Server`, `ManagedChannel`, `NameResolver`, and `LoadBalancer` behind auto-configuration annotations. In this workshop, we wire them **explicitly** via Spring `@Configuration` and `SmartLifecycle` beans.

Why? Because in distributed systems, the hardest bugs live in the transport layer:
* **Channel lifecycle:** When does a channel open, reconnect, or shut down gracefully?
* **Name resolution:** How does a client learn that Shard 1 disappeared?
* **Load balancing:** How do you route a request for `SKU-100` to Shard 0 instead of blindly round-robining?
* **Backpressure and stream termination:** What happens to 200 in-flight requests if a TCP connection drops?

By wiring gRPC-Java explicitly and pairing it with **Java 21 virtual threads** and `TCP_NODELAY`, you can trace every frame from an HTTP/SSE request down to the HTTP/2 stream and back.

---

## 3. Service Discovery & Failure Detection (`registry` + `common-grpc`)

In a static monolith, a caller reads a fixed URL from a config file. In a dynamic distributed system, pods start, stop, relocate, and experience process failures.

### How the Registry Works
1. **Registration via Heartbeat Stream:** Each `inventory-server` shard holds an immutable `ShardIdentity`:
   ```java
   public record ShardIdentity(
           String instanceId, String serviceName, int shardId, int totalShards, String host, int port) {
       public ShardIdentity {
           if (instanceId == null || instanceId.isBlank()) {
               throw new IllegalArgumentException("instanceId must not be blank");
           }
           if (serviceName == null || serviceName.isBlank()) {
               throw new IllegalArgumentException("serviceName must not be blank");
           }
           if (shardId < 0 || totalShards <= 0 || shardId >= totalShards) {
               throw new IllegalArgumentException("shardId must be in [0, totalShards)");
           }
           if (host == null || host.isBlank()) {
               throw new IllegalArgumentException("host must not be blank");
           }
           if (port <= 0 || port > 65_535) {
               throw new IllegalArgumentException("port must be between 1 and 65535");
           }
       }
   }
   ```
   `RegistryRegistrationLifecycle` opens the client-streaming heartbeat to `registry` (`:9090`), sends an immediate registration, and reconnects after stream interruption. `InventoryGrpcServerLifecycle` starts the shard's Netty listener first, with a Java 21 virtual-thread executor and `TCP_NODELAY`.
2. **Immediate Eviction on Stream Interruption:** When a shard shuts down cleanly or suffers a process failure, its gRPC stream closes or errors. `registry` detects that stream interruption and immediately evicts the endpoint from its `EndpointCatalog`—and also expires stale heartbeats if a network partition silently halts frames.
3. **Push-Based Watch Streams:** `inventory-client` opens a watch stream to `registry`. Whenever `EndpointCatalog` changes, `registry` pushes a fresh endpoint snapshot to all watchers. `RegistryNameResolver` hands those updated addresses to `ShardAwareLoadBalancer`.

**Takeaway:** Push-based streaming discovery reacts in milliseconds to shard failure without hammering the registry with high-frequency HTTP polling.

---

## 4. Object-Oriented Design & Java 21 Idioms in This Codebase

Good distributed systems require clear local code. This repository enforces strict Object-Oriented Design rules:

### Rule A: "Ask, Don't Tell"
In traditional JavaBean code, callers pull fields out of a store (`store.getStock("SKU-100")`), subtract in the caller, and call `store.setStock("SKU-100", next)`. In a concurrent server, that **check-then-act** pattern causes race conditions (two threads read `10`, both subtract `6`, and inventory goes negative).

Instead, `InventoryStore` exposes **domain commands** (`replenish`, `reserve`, `inspect`). Callers ask the store to perform an atomic reservation; the store encapsulates both the state and the concurrency guard.

### Rule B: Immutable `record`s as Mementos
When data crosses a boundary (Protobuf ↔ Domain ↔ UI), we use immutable Java `record`s with **compact constructors** that enforce invariants immediately on creation:
```java
public record InventorySnapshot(
        String sku,
        String name,
        int availableQuantity,
        int reservedQuantity,
        int allocatedQuantity,
        long version,
        Instant updatedAt) {
    public InventorySnapshot {
        if (sku == null || sku.isBlank()) {
            throw new IllegalArgumentException("sku must not be blank");
        }
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("name must not be blank");
        }
        if (availableQuantity < 0) {
            throw new IllegalArgumentException("availableQuantity must not be negative");
        }
        if (reservedQuantity < 0) {
            throw new IllegalArgumentException("reservedQuantity must not be negative");
        }
        if (allocatedQuantity < 0) {
            throw new IllegalArgumentException("allocatedQuantity must not be negative");
        }
        if (version < 0) {
            throw new IllegalArgumentException("version must not be negative");
        }
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
    }
}
```
Because `InventorySnapshot` is immutable, it can be safely shared across threads, logged, serialized, and cached with zero defensive copying.

### Rule C: Sealed Interfaces for Exhaustive Outcomes
Instead of returning `null`, magic integers, or throwing exceptions for normal business outcomes like "out of stock," RPC mutations return `InventoryMutationOutcome`:
```java
public sealed interface InventoryMutationOutcome
        permits InventoryMutationOutcome.Applied,
                InventoryMutationOutcome.Duplicate,
                InventoryMutationOutcome.InsufficientStock,
                InventoryMutationOutcome.InsufficientReservation,
                InventoryMutationOutcome.VersionConflict,
                InventoryMutationOutcome.ProductAlreadyExists,
                InventoryMutationOutcome.ProductNotFound {
    ...
}
```
The legacy three-argument `reserve` method still demonstrates `ReservationOutcome`; the gRPC adapters use the broader mutation result for create, replenish, reserve, release, and allocate. Callers can use Java 21 pattern matching and handle failures without examining mutable store state.

### Rule D: Zero Lombok, Zero `*Utils`, Zero Technical Prefixes
* **No Lombok:** Explicit constructors and compact validation keep invariants visible in code review and static analysis.
* **No `*Utils` / `*Helper` classes:** Static grab-bag classes hide missing domain collaborators.
* **No `I` / `C` prefixes:** Use `InventoryStore` and `InMemoryInventoryStore`, not `IInventoryStore`.

---

## 5. Shard-Local Concurrency & Atomic State (`inventory-server`)

Look at `InMemoryInventoryStore.java`, `InventoryProductMutator.java`, and `InventoryStockMutator.java`. A shard-local concurrent map stores each immutable product snapshot, including available, reserved, and allocated balances.

`InventoryStockMutator` performs the check and update inside `ConcurrentMap.compute`: reserve moves units from available to reserved, release moves them back, and allocate moves them from available to allocated. A positive `expectedVersion` is checked in that same per-SKU critical section; a mismatch becomes a `VersionConflict` mapped to gRPC `ABORTED`.

### Why `ConcurrentHashMap.compute` Matters
1. **Per-key atomicity:** Two threads reserving `SKU-100` simultaneously are serialized only on the bin lock for `SKU-100`. Requests for `SKU-200` proceed in parallel without blocking.
2. **No lost updates:** The read of `existing`, the check `available < quantity`, the increment of `version`, and the write of `updated` happen as a single atomic transition.
3. **Why `AtomicReference<InventoryMutationOutcome>`?** A lambda passed to `compute` returns the new map value (`InventorySnapshot`), not the business outcome. The reference captures the exact domain result produced inside that critical section.

---

## 6. Idempotency: Making Retries Safe Across Network Failures

In distributed systems, there is a fundamental ambiguity called the **Two Generals Problem**: if a client sends `reserve("SKU-100", 4)` and the TCP stream drops before the response arrives, the client *cannot know* whether the server:
* Never received the request, OR
* Committed the reservation and lost the reply packet.

If the client retries blindly, it might deduct `4` units **twice** (`8` units total).

### How `IdempotencyTracker` Solves This
Every mutation carries a client-generated `idempotencyKey`. `IdempotencyTracker.executeOnce(...)` serializes equal command fingerprints with bounded striped locks before the store changes `ledger`.
* If the operation, SKU, quantity/version, and key match an unexpired recorded command, the store returns a `Duplicate` result **without applying the mutation again**.
* If the entry's `recordedAt + retentionWindow` is before `clock.instant()`, it is lazily evicted so memory stays bounded.
* Different operation payloads produce different fingerprints, so accidentally reusing a key for another SKU or quantity cannot replay an unrelated snapshot.

**Design Tip:** Inject `java.time.Clock` rather than calling `Instant.now()` directly. That lets unit tests use `Clock.fixed(...)` to test TTL expiration deterministically with zero `Thread.sleep(...)` calls.

---

## 7. Correlated Unary-over-Bidirectional-Stream Multiplexing (`inventory-client`)

A standard gRPC unary call creates one RPC per logical request. When you want to push many concurrent operations over a **single persistent bidirectional stream** (`StreamFrame`), responses can arrive out of order.

`InventoryClientTransportLifecycle` registers the custom resolver and load balancer, then creates one `InventoryClientShardSession` per shard. Each session attaches `workshop-target-instance-id` metadata so the initial stream is pinned to `inventory-<shardId>`; each frame is routed to the session chosen by the same `floorMod(sku.hashCode(), totalShards)` rule used by `ShardAwareLoadBalancer`.

`StreamFrameMultiplexer` bridges concurrent callers to those shard sessions. `CorrelatedFrame` contains the real protobuf `StreamFrame`, and each pending entry retains both the request and its future:

```java
public CompletableFuture<CorrelatedFrame> send(final CorrelatedFrame frame) {
    Objects.requireNonNull(frame, "frame must not be null");
    final CompletableFuture<CorrelatedFrame> future = new CompletableFuture<>();
    final PendingRequest pending = new PendingRequest(frame, future);
    final PendingRequest existing = inFlight.putIfAbsent(frame.correlationId(), pending);
    if (existing != null) {
        throw new IllegalArgumentException("Duplicate in-flight correlationId: " + frame.correlationId());
    }
    try {
        outboundWriter.accept(frame);
    } catch (RuntimeException ex) {
        inFlight.remove(frame.correlationId(), pending);
        future.completeExceptionally(ex);
    }
    return future;
}
```

### Key Distributed Mechanics
1. **Correlation Map (`ConcurrentHashMap<String, PendingRequest>`):** Before writing the frame to the wire, the multiplexer registers its request and `CompletableFuture` under `correlationId`. Putting it in the map *before* writing prevents a race condition where a fast server reply arrives before registration.
2. **Duplicate Correlation Guard:** `putIfAbsent` rejects accidental reuse of an active `correlationId`.
3. **Unmatched Inbound Handling:** `completeInbound(...)` removes the future and completes it; if a late frame arrives after a timeout or stream reset, it logs a warning and returns `false` instead of throwing.
4. **Fail-Fast on Stream Interruption:** `failMatchingInFlight(...)` fails requests routed through an interrupted shard session without disturbing other shards; application shutdown uses `failAllInFlight(cause)`.

### Dashboard snapshot path

`InventorySnapshotPollingLifecycle` periodically calls server-streaming `ListProducts` through the same discovered channel. `InventorySnapshotFeed` keeps the newest version per pod/SKU and fans changes out to `InventoryDashboardController`, which renders escaped HTML as the named `snapshot` SSE event consumed by `dashboard.html`.

---

## 8. Testing Distributed Code Deterministically (No Reflection)

This repository enforces:
* **PMD (`maven-pmd-plugin`):** Fails the build on high cyclomatic/cognitive complexity or style violations.
* **JaCoCo:** 100% class coverage and >= 95% instruction and branch coverage on hand-written classes.
* **No Java reflection (`setAccessible(true)`):** Tests must exercise public or package-private behavior, never bypass encapsulation.

Look at how `InMemoryInventoryStoreTest` and `StreamFrameMultiplexerTest` achieve deterministic speed:
* **Injected `Clock.fixed(...)`:** Zero flaky timing tests.
* **Callback injection (`Consumer<CorrelatedFrame>`):** `StreamFrameMultiplexer` accepts an outbound writer function, so unit tests can assert frame ordering, duplicate IDs, and stream interruption without booting Netty.
* **`InProcessServerBuilder` / `InProcessChannelBuilder`:** For full gRPC `StreamObserver` tests (as in `common-grpc` and `registry`), `grpc-testing` runs real HTTP/2-semantic gRPC calls in memory with zero TCP port conflicts.

---

## 9. Observability, Chaos Engineering & Failure Terminology

* **Logging:** Always declare `private static final Logger LOG = LoggerFactory.getLogger(ClassName.class);` using SLF4J 2 backed by Log4j2. Include structured key-value fields (`sku=...`, `version=...`, `correlationId=...`) so logs can be correlated across `inventory-client` and `inventory-server`.
* **Transport correlation:** `GrpcClientTelemetryInterceptor` and `GrpcServerTelemetryInterceptor` propagate `correlation-id`, W3C `traceparent`, and validated `tracestate` metadata for unary and streaming RPCs. Valid future `traceparent` versions are retained; malformed external values receive safe fallbacks without failing the RPC. A valid caller-provided outbound correlation or trace parent wins independently; caller `tracestate` is accepted only with its own valid trace parent, otherwise the active gRPC context is inherited as a pair. During each inbound callback, MDC exposes `correlationId` and `traceparent`; the prior thread context is restored in a `finally`-safe scope even when callback code throws. When the transport telemetry logger is set to `DEBUG`, the server callback entry includes the active MDC values.
* **Metrics:** Micrometer exposes `/actuator/prometheus` on the inventory server and client. The server records per-pod RPC latency/request counts, active streams, retries, and `ABORTED` / `UNAVAILABLE` rates.
* **Transport SLIs:** `grpc.transport.rpc.calls` uses `side,method`; `grpc.transport.rpc.messages` uses `side,method,direction`; `grpc.transport.rpc.outcomes` and `grpc.transport.rpc.duration` use `side,method,status`; `grpc.transport.rpc.active` and `grpc.transport.streams.active` use `side,method`; and `grpc.transport.frames.active` / `grpc.transport.frames.timeouts` use only `side=client`. Each meter registry admits no more than 100 distinct method labels, with excess names grouped as `__overflow__`. Client measurements begin at `ClientCall.start()` and finish at `onClose`; server measurements finish at `onComplete` or `onCancel`, using the `ServerCall.close()` status for successful terminal completion. An allocated but unstarted client call is not counted. The only side values are `client` and `server`, directions are `request` and `response`, and statuses are gRPC codes. Never attach `correlationId`, `traceparent`, SKU, or other item identifiers to metric tags. Inventory failure counters represent one unary command outcome or one multiplexed frame outcome; nested command timers remain available without double-incrementing a frame's failure count.
* **Chaos Monkey (`de.codecentric:chaos-monkey-spring-boot` 4.0.0):** The server enables `@Component` and `@Service` watchers and exposes `/actuator/chaosmonkey`. It is disabled by default; set `CHAOS_MONKEY_ENABLED=true` only during a controlled demo to observe how gRPC statuses and client retries behave when a watched bean is interrupted.
* **Precise Failure Terminology:** Describe `"application termination"`, `"process failure"`, or `"stream interruption"` instead of vague failure labels.

Kubernetes startup/liveness probes use Spring's liveness health group, while readiness includes both `readinessState` and the app's `grpcLifecycle` health contributor. The registry checks its explicit `GrpcServerLifecycle`; a shard requires its gRPC listener and registration lifecycle to remain active, and the client requires its discovered channel/session lifecycle and snapshot poller. `RegistryRegistrationLifecycle` marks itself not-ready before it closes mutation admission, waits for accepted work, flushes persistence, and completes the heartbeat stream.

---

## 10. Hands-On Lab Exercises

1. **Lab 1 — Verify Idempotency Under Retry:**
   Write a test or trigger a reservation twice with the same `idempotencyKey` and confirm that `availableQuantity` drops only once while the second call returns `InventoryMutationOutcome.Duplicate`.
2. **Lab 2 — Add TTL Expiration Test:**
   Create a mutable test `Clock` that advances past `Duration.ofMinutes(5)` and verify `IdempotencyTracker.executeOnce(...)` allows the expired command fingerprint to run again.
3. **Lab 3 — Trigger Stream Interruption:**
   Simulate an error on the bidirectional stream and observe `StreamFrameMultiplexer.failAllInFlight(...)` immediately releasing all waiting `CompletableFuture`s.
4. **Lab 4 — Kill a Shard & Watch Recovery:**
   Run `registry`, three `inventory-server` shards (`GRPC_INVENTORY_SHARD_ID=0`, `1`, `2`), and `inventory-client`. Stop shard `1` and watch `registry` evict it, the instance-pinned session reconnect, and newer product snapshots appear on the client dashboard via SSE.
5. **Lab 5 — Enforce the Quality Gate:**
   Use Java 21 and Maven 3.9.16; run `mvn -B -fae clean verify` and inspect PMD and JaCoCo reports. The reactor enforces 100% class coverage and at least 95% instruction and branch coverage on hand-written code.
6. **Lab 6 — Containerized Replay and Drain:**
   With Docker or Podman, PowerShell 7, and `grpcurl` installed, run `pwsh -NoLogo -NoProfile -File .\scripts\container-smoke.ps1 -Engine podman` (or `-Engine docker`). Verify it sees three registered shards, performs `CreateProduct`, `Replenish`, and `ListProducts`, observes shard-0 deregistration on graceful stop, then confirms journal replay and an idempotent repeated replenishment after restart.
7. **Lab 7 — TLS and Callback Context:**
   Follow the TLS profile and environment-variable table in the README, activate `tls` on the registry, shards, and client, and verify a registry RPC with the CA (plus client certificate/key when mutual TLS is required). Send a test request with explicit `correlation-id`, `traceparent`, and paired `tracestate`; check the callback log's MDC values and scrape the bounded RPC counters and timers before beginning the drain drill.

---

## 11. Container Smoke, Readiness & Failover Drills

### Container build and runtime boundaries

`Containerfile` uses the pinned Maven 3.9.16 / Java 21 build image, copies the reactor PMD ruleset, packages the selected executable JAR, and runs it as the unprivileged `workshop` account. `scripts/container-smoke.ps1` builds registry, server, and client images, uses unique network/container/volume names, publishes only loopback smoke ports, and removes only the containers, network, volume, and uniquely tagged images created by that invocation. Its `-ValidateOnly` mode checks PowerShell syntax, probe contracts, and container build prerequisites without starting a container engine; CI also parses the three Kubernetes manifests.

The Kubernetes manifests expose Actuator health only for probe checks and keep application services on their documented ports. Startup probes allow up to five minutes for a JVM to initialize; readiness is tied to the relevant Spring `SmartLifecycle` state and liveness remains independent. Inventory termination has a 45-second grace window so registration drain, persistence flush, and bounded gRPC shutdown can finish.

### Deterministic recovery sequence

The smoke script is the repeatable end-to-end recipe: it writes a product and a client-streaming replenish operation to a persistent shard, stops that container with a bounded graceful timeout, confirms the registry removes it, starts a new container using the same volume, and resends the exact request key. It checks the resulting product remains at the pre-restart quantity. This proves local snapshot/idempotency replay and clean registration lifecycle behavior; it does not claim shared storage or automatic replicated failover.

For callback telemetry, send explicit valid `correlation-id` and W3C `traceparent` metadata (and only pair a valid `tracestate` with that trace parent). Enable the telemetry package's debug level to see the server callback log while the MDC scope is bound; the interceptor writes the `correlationId` and `traceparent` values from MDC into that debug entry. Compare `/actuator/prometheus` before termination with the transport call/outcome counters, duration histogram, and active RPC/stream gauges. External IDs stay in logs, not metric labels. During a drain, readiness flips down at registration stop before waiting for admitted writes; the registry watch stream then reports endpoint removal, and a restarted instance advertises the same shard identity after journal recovery.

The TLS exercise remains opt-in: configure certificates/trust per role and start every participating process with `--spring.profiles.active=tls`. Use `grpcurl` with the CA and, for an mTLS listener, the client certificate and key. Missing/invalid paths must fail application startup rather than silently switching transport security off.
