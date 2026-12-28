# grpc-inventory-workshop

A hands-on training and demonstration project built with **Java 21**, **Spring Boot 4.2.1**, and **grpc-java** to teach gRPC communication models, custom service discovery (`NameResolver`), custom routing (`LoadBalancer`), unary-over-bidirectional-stream multiplexing, and resilience patterns.

## Architecture Diagrams

Presentation-ready **SVG** and **PNG** diagrams are located in `docs/diagrams/`:

- `docs/diagrams/system-architecture.svg` / `.png`
- `docs/diagrams/registry-discovery-flow.svg` / `.png`
- `docs/diagrams/bidi-stream-multiplexing.svg` / `.png`

## Module Structure

| Module | Responsibility |
| :--- | :--- |
| `proto` | Protobuf v3 contracts (`registry.proto`, `inventory.proto`) and generated Java stubs |
| `grpc-transport` | Domain-independent Netty channels, correlated-frame multiplexing, jittered retry policy, endpoint subchannel lifecycle, server draining, TLS 1.3/mTLS, and RPC telemetry |
| `common-grpc` | Workshop adapters for registry-backed `NameResolver` discovery, protobuf endpoint translation, shard-aware balancing, and inventory routing metadata |
| `registry` | Lightweight gRPC discovery service tracking active server pods via heartbeat streams |
| `inventory-server` | Explicit Netty server, registry heartbeat lifecycle, atomic inventory commands, Micrometer metrics, and Chaos Monkey |
| `inventory-client` | Inventory protobuf frame adapter, one shard-pinned bidi session per shard, polling feed, and htmx + SSE dashboard |

`grpc-transport` depends only on gRPC, Micrometer, SLF4J, and Spring lifecycle APIs. Its reusable code lives in `client`, `retry`, `routing`, `server`, `security`, and `telemetry` packages and has no dependency on this workshop's inventory, registry, or `common-grpc` code. `common-grpc` owns the registry-protobuf adapter and shard/SKU routing policy; application modules consume transport mechanics directly and retain their own protobuf and domain adapters.

### Transport telemetry

The shared client and server interceptors propagate the `correlation-id`, W3C `traceparent`, and valid W3C `tracestate` gRPC metadata headers for unary and streaming calls. Trace-parent versions newer than `00` are retained when their required identifiers and fields are valid; malformed values are replaced safely, and `tracestate` is retained only with the trace parent it arrived with. A valid value supplied in outbound call metadata takes precedence independently for correlation and trace headers; missing or malformed values inherit the active gRPC/MDC context, and safe generated values are used only when no valid inherited value exists. A caller-supplied trace parent uses only its accompanying valid `tracestate`, never vendor state inherited from a different trace. During inbound callbacks, SLF4J MDC exposes `correlationId` and `traceparent`; every callback restores the thread's prior MDC values, including when a handler throws. With `com.workshop.transport.telemetry` debug logging enabled, the server callback log includes the active MDC `correlationId` and `traceparent`. Client RPC measurements begin at `ClientCall.start()` and finish at the terminal `onClose` status; server measurements finish at `onComplete` or `onCancel`, using the status passed to `ServerCall.close()` when the call completes normally. An unstarted client call does not create an RPC measurement.

Micrometer transport series use bounded tags only: `grpc.transport.rpc.calls` (`side`, `method`), `grpc.transport.rpc.messages` (`side`, `method`, `direction`), `grpc.transport.rpc.outcomes` and `grpc.transport.rpc.duration` (`side`, `method`, `status`), `grpc.transport.rpc.active` and `grpc.transport.streams.active` (`side`, `method`), `grpc.transport.frames.active` (`side=client`), and `grpc.transport.frames.timeouts` (`side=client`). Each registry admits at most 100 distinct method labels; additional method names aggregate under `method=__overflow__`. `side` is `client` or `server`, `direction` is `request` or `response`, and `status` is a gRPC status code. Correlation IDs, trace values, SKUs, and other item identifiers are never metric tags. Inventory failure counters count a unary command outcome or a multiplexed frame outcome once; the nested reserve/allocate command still records its own timer without incrementing that same failure counter again. These meters are exported by each application's `/actuator/prometheus` endpoint.

## Quick Start (IntelliJ / Local Maven)

Stop any processes from an earlier workshop run before rebuilding; Windows can lock an executing JAR and prevent Maven's clean phase from replacing it.

1. Use Java 21 and Maven 3.9.16, then run this from the repository root. It builds the executable JARs and runs the unit tests, PMD, and JaCoCo gates:
   ```powershell
   mvn -B -fae clean verify
   ```
2. From the repository root, start the registry in **PowerShell Terminal 1**. Leave it running:
   ```powershell
   java -jar .\registry\target\registry-1.0.0-SNAPSHOT.jar
   ```
   The registry listens on gRPC `9090` (its default web port is `8080`).
3. Start three inventory servers in **three separate PowerShell terminals**. The gRPC and web ports must be unique; use matching shard IDs and the same total shard count:

   **Terminal 2 — shard 0:**
   ```powershell
   java -jar .\inventory-server\target\inventory-server-1.0.0-SNAPSHOT.jar --server.port=8081 --grpc.server.port=19091 --grpc.inventory.shard-id=0 --grpc.inventory.total-shards=3 --grpc.inventory.host=localhost --grpc.registry.host=localhost --grpc.registry.port=9090
   ```

   **Terminal 3 — shard 1:**
   ```powershell
   java -jar .\inventory-server\target\inventory-server-1.0.0-SNAPSHOT.jar --server.port=8082 --grpc.server.port=19092 --grpc.inventory.shard-id=1 --grpc.inventory.total-shards=3 --grpc.inventory.host=localhost --grpc.registry.host=localhost --grpc.registry.port=9090
   ```

   **Terminal 4 — shard 2:**
   ```powershell
   java -jar .\inventory-server\target\inventory-server-1.0.0-SNAPSHOT.jar --server.port=8083 --grpc.server.port=19093 --grpc.inventory.shard-id=2 --grpc.inventory.total-shards=3 --grpc.inventory.host=localhost --grpc.registry.host=localhost --grpc.registry.port=9090
   ```

4. Wait until Terminal 1 logs registrations for `inventory-0`, `inventory-1`, and `inventory-2`, then start two clients in **two separate PowerShell terminals**. Each client opens sessions to all three shards; use a different web port per client:

   **Terminal 5 — client 1:**
   ```powershell
   java -jar .\inventory-client\target\inventory-client-1.0.0-SNAPSHOT.jar --server.port=8085 --grpc.registry.host=localhost --grpc.registry.port=9090 --grpc.client.total-shards=3
   ```

   **Terminal 6 — client 2:**
   ```powershell
   java -jar .\inventory-client\target\inventory-client-1.0.0-SNAPSHOT.jar --server.port=8086 --grpc.registry.host=localhost --grpc.registry.port=9090 --grpc.client.total-shards=3
   ```

5. Open both dashboards: [http://localhost:8085/](http://localhost:8085/) and [http://localhost:8086/](http://localhost:8086/). They poll `ListProducts` and publish snapshot updates through `/events/inventory`. The inventory stores are in-memory and start empty. To populate them, install [grpcurl](https://github.com/fullstorydev/grpcurl) and run these from the repository root. Each PowerShell here-string pipes its JSON to `grpcurl` via `-d @`, avoiding native-command argument quote loss. The sample SKU values map to the indicated shard with the workshop's `floorMod(SKU.hashCode(), 3)` routing rule:

   ```powershell
   @'
   {"idempotency_key":"seed-demo-0","sku":"demo-0","name":"Demo item 0","initial_quantity":20}
   '@ | grpcurl '-plaintext' '-import-path' '.\proto\src\main\proto' '-proto' 'inventory.proto' '-d' '@' 'localhost:19092' 'com.workshop.grpc.inventory.InventoryService/CreateProduct'

   @'
   {"idempotency_key":"seed-demo-1","sku":"demo-1","name":"Demo item 1","initial_quantity":20}
   '@ | grpcurl '-plaintext' '-import-path' '.\proto\src\main\proto' '-proto' 'inventory.proto' '-d' '@' 'localhost:19093' 'com.workshop.grpc.inventory.InventoryService/CreateProduct'

   @'
   {"idempotency_key":"seed-demo-2","sku":"demo-2","name":"Demo item 2","initial_quantity":20}
   '@ | grpcurl '-plaintext' '-import-path' '.\proto\src\main\proto' '-proto' 'inventory.proto' '-d' '@' 'localhost:19091' 'com.workshop.grpc.inventory.InventoryService/CreateProduct'
   ```

   The sample commands call each owning shard directly: `demo-0` → shard 1, `demo-1` → shard 2, and `demo-2` → shard 0. Changes appear in the dashboards on their next snapshot poll (up to three seconds). Check server metrics at `http://localhost:8081/actuator/prometheus` (or ports `8082`/`8083`) and client metrics at `http://localhost:8085/actuator/prometheus` (or port `8086`). The server Chaos Monkey endpoint is `/actuator/chaosmonkey`; enable it for a controlled demo with `--chaos.monkey.enabled=true` on a server command.

For IntelliJ, create one Spring Boot run configuration per process using the `RegistryApplication`, `InventoryServerApplication`, or `InventoryClientApplication` main class. For server and client configurations, copy only the `--...` options after the JAR filename into **Program arguments**; give each instance its own configuration and port values. Stop each process with `Ctrl+C` in its terminal, stopping clients first, then inventory servers, then the registry. For Kubernetes, the manifests use the pod IP and StatefulSet pod-index label so each shard registers as `inventory-0`, `inventory-1`, or `inventory-2` (Kubernetes 1.32 or newer).

## Durable Shard Snapshot Demo

The workshop uses `InMemoryInventoryStore` by default. To preserve one shard's stock, versions, and unexpired idempotency results across an orderly restart, add `--grpc.inventory.persistence.enabled=true` to that server's command. The default journal path is unique to the configured shard ID under the local `data` directory; it can be overridden with `--grpc.inventory.persistence.path=<unique-file>`. The snapshot is synchronously written to a temporary file and atomically replaced before a successful mutation response is returned; the configured file must be writable and owned by only one process.

For example, restart shard 0 with the same persistence path and then retry the same mutation key to see the stored result replayed without a second stock deduction. Shutdown first stops new mutations, waits up to `grpc.server.shutdown-wait-ms` for admitted mutations, flushes the store, and completes the registry heartbeat stream so the endpoint is removed before gRPC transport termination. This is local single-owner recovery only: it is not replicated storage, shared failover, or protection against loss of the host's data directory.

## TLS 1.3 / mTLS Profile

Local and CI runs remain plaintext unless the `tls` Spring profile is explicitly activated. With `--spring.profiles.active=tls`, each process loads its role-specific settings from `application-tls.yml`, validates certificate/key/trust files before creating gRPC channels or binding the server port, and negotiates **TLS 1.3 only**. TLS startup fails closed if material is missing, unreadable, malformed, or incomplete; there is no plaintext fallback within the `tls` profile.

Use PEM-encoded certificate chains and matching private keys; certificates must be signed by the configured trust CA. For the local Quick Start, the registry server certificate must identify `localhost`; inventory shard certificates must include the logical service authority `inventory` in their subject alternative names because the custom resolver uses that name for TLS peer verification. Keep each server's private key local to that process. Set these environment variables in the corresponding PowerShell terminal before starting it:

| Process | Required environment variables |
| :--- | :--- |
| Registry | `GRPC_TLS_SERVER_CERTIFICATE_CHAIN`, `GRPC_TLS_SERVER_PRIVATE_KEY`, `GRPC_TLS_TRUST_CERTIFICATE` |
| Inventory server | `GRPC_TLS_SERVER_CERTIFICATE_CHAIN`, `GRPC_TLS_SERVER_PRIVATE_KEY`, `GRPC_TLS_TRUST_CERTIFICATE`, `GRPC_REGISTRY_TLS_TRUST_CERTIFICATE` |
| Inventory client | `GRPC_TLS_TRUST_CERTIFICATE` |

Then add `--spring.profiles.active=tls` to the process command. For example, after setting the registry's three variables:

```powershell
java -jar .\registry\target\registry-1.0.0-SNAPSHOT.jar --spring.profiles.active=tls
```

mTLS is independently opt-in at each listener/channel boundary. Set `GRPC_TLS_SERVER_MUTUAL_TLS=true` on a server to require peer certificates; the server trusts the CA in `GRPC_TLS_TRUST_CERTIFICATE`. A client connecting to that listener must set its matching `...MUTUAL_TLS=true` property and provide `GRPC_TLS_CLIENT_CERTIFICATE_CHAIN` plus `GRPC_TLS_CLIENT_PRIVATE_KEY`. For an inventory server connecting to an mTLS-enabled registry, use `GRPC_REGISTRY_TLS_MUTUAL_TLS=true` with `GRPC_TLS_REGISTRY_CLIENT_CERTIFICATE_CHAIN` and `GRPC_TLS_REGISTRY_CLIENT_PRIVATE_KEY`. The client and server certificate chains must be signed by the trust CA configured at the receiving side. These profile settings do not alter the plaintext commands in the Quick Start.

To reproduce the live secure drill with temporary certificates, Docker or Podman, `grpcurl`, OpenSSL, PowerShell 7, and host ports `18080`, `18081`, `18085`, `19090`, and `19091` available, run this from the repository root:

```powershell
pwsh -NoLogo -NoProfile -File .\scripts\tls-container-smoke.ps1 -Engine podman
```

Use `-Engine docker` for Docker. The script runs both TLS and mTLS profiles in sequence: it builds the three application images, creates a short-lived CA and role-specific certificates with the required SANs, verifies TLS 1.3 negotiation and TLS 1.2 rejection, checks registry registration and the client dashboard, exercises unary `CreateProduct`, client-streaming `Replenish`, and server-streaming `ListProducts`, then verifies untrusted-CA rejection. In mTLS mode it also verifies that both the registry and inventory listeners reject callers without client certificates. For each profile it gracefully stops and restarts the persistent shard, retries the same replenishment key, and confirms the stock remains unchanged. The script removes only its uniquely named containers, network, volume, image tags, and temporary certificate directory; these disposable certificates are for local testing only. CI parses this script without requiring a container engine. This single-host drill does not demonstrate cross-host failover.

Dependency versions remain centrally managed in the root POM: gRPC `1.75.0`, Guava `33.8.0-android`, Jackson BOM `3.1.10`, Objenesis `3.6` in test scope, and test-only `org.json:json:20250517` replacing Android JSON. See [the dependency triage](docs/DEPENDENCY_SECURITY_TRIAGE.md) for advisory evidence and scope details. The PMD ruleset at `config/pmd-ruleset.xml` retains the other design rules while excluding only `LoosePackageCoupling`, whose package/class lists are not configured.

## Podman Desktop & Kubernetes Deployment

```bash
podman build --build-arg MODULE_NAME=registry -t localhost/grpc-inventory-registry:latest .
podman build --build-arg MODULE_NAME=inventory-server -t localhost/grpc-inventory-server:latest .
podman build --build-arg MODULE_NAME=inventory-client -t localhost/grpc-inventory-client:latest .

kubectl apply -f k8s/
```

The client dashboard is exposed by the `inventory-client-ui` NodePort (`30080`). The inventory StatefulSet keeps Chaos Monkey disabled by default while retaining its Spring `@Service` and `@Component` watchers; set `CHAOS_MONKEY_ENABLED=true` only for a controlled failure demonstration.

## Container Smoke Verification & Readiness

The shared `Containerfile` builds the selected application with Maven `3.9.16` on Java 21 and runs the JAR as an unprivileged user. The Kubernetes Deployments/StatefulSet use Spring Actuator startup and liveness probes plus `/actuator/health/readiness`; the registry indicator follows its gRPC listener, each shard requires both its gRPC listener and active registration lifecycle, and the dashboard requires its discovered gRPC sessions and snapshot poller. Shard registration becomes not-ready before the admission gate drains and flushes state, so readiness is not inferred from the HTTP listener alone.

With Docker or Podman, `grpcurl`, PowerShell 7, and host ports `18080`–`18085` and `19090`–`19093` available, run the complete local container drill without editing manifests or application settings:

```powershell
pwsh -NoLogo -NoProfile -File .\scripts\container-smoke.ps1 -Engine podman
```

Use `-Engine docker` for Docker. The script builds all three images, starts an isolated bridge network and a unique journal volume, waits for readiness and all three registry registrations, performs unary `CreateProduct`, client-streaming `Replenish`, and server-streaming `ListProducts` calls, then gracefully stops shard 0. It verifies registry deregistration, restarts that shard on the same volume, retries the same replenishment key, and confirms the stock remains unchanged. It also checks the custom correlation/trace MDC output and Prometheus RPC meter. Cleanup removes only the uniquely named containers, network, volume, and image tags it created; a successful run leaves no smoke-test resources behind. CI runs its no-engine validation mode and parses all checked-in Kubernetes YAML.

The same probe endpoints are available locally at each app's HTTP port. To inspect Kubernetes readiness and the workshop dashboard:

```powershell
kubectl get pods
kubectl get endpoints inventory-server grpc-registry
curl.exe -sS http://localhost:30080/actuator/health/readiness
```

## Failover, Drain, TLS & Telemetry Drill

1. **Replay a journal and retry a mutation:** the container smoke script enables the shard-0 journal, creates a product, replenishes it with `phase5-replenish`, stops the shard cleanly, and restarts it with the same named volume and path. It resends the exact idempotency key and confirms `ListProducts` still reports `available: 14`, not 18. For a local process drill, start the shard with `--grpc.inventory.persistence.enabled=true` and a stable `--grpc.inventory.persistence.path`; resend the same client-streaming replenishment request after restarting with that same path. This is single-owner local recovery, not replicated storage.
2. **Exercise graceful drain:** run the shard's readiness endpoint before shutdown and observe it turn down when `RegistryRegistrationLifecycle` begins deregistration; the lifecycle rejects new mutations, waits for admitted mutations within the configured bound, flushes the journal, completes the heartbeat stream, and then lets the gRPC server finish bounded transport shutdown. Check registry `WatchEndpoints` for the shard's removal and verify it reappears after restart. The deterministic unit coverage for admitted-work draining remains in `InventoryShardDrainTest` and `RegistryRegistrationLifecycleTest`; the container drill validates clean process termination, deregistration, and persisted retry state.
3. **Activate TLS 1.3/mTLS:** follow [TLS 1.3 / mTLS Profile](#tls-13--mtls-profile), set the role-specific PEM variables, and launch each app with `--spring.profiles.active=tls`. From PowerShell, use the checked-in registry contract to make a short-lived registration probe (the client-stream closes immediately, so the endpoint is removed after the response):

   ```powershell
   $tlsProbe = @(
       '-cacert', $env:GRPC_TLS_TRUST_CERTIFICATE,
       '-import-path', '.\proto\src\main\proto',
       '-proto', 'registry.proto',
       '-d', '{"instance_id":"tls-profile-check","service_name":"tls-profile-check","host":"127.0.0.1","port":19999,"shard_id":0,"total_shards":1}'
   )
   if ($env:GRPC_TLS_CLIENT_CERTIFICATE_CHAIN) {
       $tlsProbe += @('-cert', $env:GRPC_TLS_CLIENT_CERTIFICATE_CHAIN, '-key', $env:GRPC_TLS_CLIENT_PRIVATE_KEY)
   }
   $tlsProbe += @('localhost:19090', 'com.workshop.grpc.registry.RegistryService/RegisterAndHeartbeat')
   grpcurl @tlsProbe
   ```

   Invalid or missing material must prevent startup; the TLS profile never falls back to plaintext.
4. **Follow correlation through callbacks and metrics:** send an inventory request with `-H 'correlation-id: phase5-drill'`, a valid W3C `traceparent`, and optionally its paired `tracestate`. On the server, enable `--logging.level.com.workshop.transport.telemetry=DEBUG` and inspect the callback line; it includes the active MDC `correlationId` and `traceparent`, and the scope restores the worker's prior MDC after each callback. Scrape `/actuator/prometheus` for `grpc_transport_rpc_calls_total`, `grpc_transport_rpc_outcomes_total`, `grpc_transport_rpc_duration_seconds`, `grpc_transport_rpc_active`, and `grpc_transport_streams_active`; labels remain bounded and never include correlation, trace, SKU, or item identifiers. During shutdown, use a second terminal for the readiness check while the first initiates termination, then confirm registry removal and the final pre-termination SLI sample.

## Chaos Monkey Demo Recipes

These commands target **only shard 1** (`localhost:8082`), so the other local shards remain available as healthy comparison instances. Start the local stack from the Quick Start, then watch the dashboard at [http://localhost:8085/](http://localhost:8085/) and the shard status at [http://localhost:8082/actuator/chaosmonkey/status](http://localhost:8082/actuator/chaosmonkey/status). The actuator is intentionally unauthenticated for this local exercise; keep it on a trusted network and never expose it publicly. PowerShell here-strings pipe the JSON through stdin to preserve quoting.

Enable Chaos Monkey on that shard and inject latency. A level of `1` attacks every eligible request; the configured delay is 1–2 seconds:

```powershell
curl.exe '-sS' '-X' 'POST' 'http://localhost:8082/actuator/chaosmonkey/enable'
@'
{"level":1,"latencyRangeStart":1000,"latencyRangeEnd":2000,"latencyActive":true,"exceptionsActive":false,"killApplicationActive":false}
'@ | curl.exe '-sS' '-X' 'POST' '-H' 'Content-Type: application/json' '--data-binary' '@-' 'http://localhost:8082/actuator/chaosmonkey/assaults'
```

To switch to exception injection, replace the latency configuration with:

```powershell
@'
{"level":1,"latencyActive":false,"exceptionsActive":true,"killApplicationActive":false}
'@ | curl.exe '-sS' '-X' 'POST' '-H' 'Content-Type: application/json' '--data-binary' '@-' 'http://localhost:8082/actuator/chaosmonkey/assaults'
```

Observe delayed or failed inventory polling on the dashboard while the assault is active. Restore normal behavior by disabling the assaults and Chaos Monkey; the dashboard resumes its regular snapshot updates on subsequent polls:

```powershell
@'
{"latencyActive":false,"exceptionsActive":false,"killApplicationActive":false}
'@ | curl.exe '-sS' '-X' 'POST' '-H' 'Content-Type: application/json' '--data-binary' '@-' 'http://localhost:8082/actuator/chaosmonkey/assaults'
curl.exe '-sS' '-X' 'POST' 'http://localhost:8082/actuator/chaosmonkey/disable'
curl.exe '-sS' 'http://localhost:8082/actuator/chaosmonkey/status'
```

## Workshop Lab Exercises

- [System architecture and module boundaries](docs/JUNIOR_ENGINEER_GUIDE.md#1-system-architecture--module-boundaries)
- [Shard-local concurrency and atomic state](docs/JUNIOR_ENGINEER_GUIDE.md#5-shard-local-concurrency--atomic-state-inventory-server)
- [Idempotency and retry safety](docs/JUNIOR_ENGINEER_GUIDE.md#6-idempotency-making-retries-safe-across-network-failures)
- [Correlated stream multiplexing and the dashboard path](docs/JUNIOR_ENGINEER_GUIDE.md#7-correlated-unary-over-bidirectional-stream-multiplexing-inventory-client)
- [Deterministic testing and quality gates](docs/JUNIOR_ENGINEER_GUIDE.md#8-testing-distributed-code-deterministically-no-reflection)
- [Observability and Chaos Monkey](docs/JUNIOR_ENGINEER_GUIDE.md#9-observability-chaos-engineering--failure-terminology)
- [All hands-on lab exercises](docs/JUNIOR_ENGINEER_GUIDE.md#10-hands-on-lab-exercises)
- [Container smoke and readiness drills](docs/JUNIOR_ENGINEER_GUIDE.md#11-container-smoke-readiness--failover-drills)

## Junior Engineer Learning Path

See `docs/JUNIOR_ENGINEER_GUIDE.md` for a guided walkthrough of the architecture, invariants, and testing patterns.
