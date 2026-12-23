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
| `common-grpc` | `RegistryNameResolver`, `EndpointAddressTranslator`, `ShardAwareLoadBalancer`, and per-SKU routing metadata |
| `registry` | Lightweight gRPC discovery service tracking active server pods via heartbeat streams |
| `inventory-server` | Explicit Netty server, registry heartbeat lifecycle, atomic inventory commands, Micrometer metrics, and Chaos Monkey |
| `inventory-client` | One shard-pinned bidi session per shard, `StreamFrameMultiplexer`, polling feed, and htmx + SSE dashboard |

## Quick Start (IntelliJ / Local Maven)

1. Open the repository root in IntelliJ IDEA or PowerShell and build/install the reactor (this also runs the test and quality gates):
   ```powershell
   mvn clean install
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

## Podman Desktop & Kubernetes Deployment

```bash
podman build --build-arg MODULE_NAME=registry -t localhost/grpc-inventory-registry:latest .
podman build --build-arg MODULE_NAME=inventory-server -t localhost/grpc-inventory-server:latest .
podman build --build-arg MODULE_NAME=inventory-client -t localhost/grpc-inventory-client:latest .

kubectl apply -f k8s/
```

The client dashboard is exposed by the `inventory-client-ui` NodePort (`30080`). The inventory StatefulSet enables Chaos Monkey watchers for Spring `@Service` and `@Component` beans; keep it disabled for normal runs and set `CHAOS_MONKEY_ENABLED=true` only for a controlled failure demonstration.

## Junior Engineer Learning Path

See `docs/JUNIOR_ENGINEER_GUIDE.md` for a guided walkthrough of the architecture, invariants, and testing patterns.
