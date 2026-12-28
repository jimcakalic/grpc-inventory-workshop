# Chapter 8: Service Discovery and Shard Routing

*Part III: Distributed Coordination, Streaming & Backpressure*

::: lecture
## Lecture Notes: Splitting Load Across Shards and Finding Them Dynamically

One server node has limits on CPU, memory, and disk. When inventory grows beyond one machine, you split the data into **shards**—for example, SKUs starting with `A-M` live on shard 1, and `N-Z` live on shard 2 (or mapped deterministically via consistent hashing). Now clients need two things: a **router** that decides which shard owns a SKU, and a **registry** that maps a shard ID to its live network address.

### Distilled Flint: Sharding and Discovery

1. **Shard key:** The field used to route a request (here, `sku`). Every request for the same SKU must go to the same shard so local concurrency rules still hold.
2. **Service registry:** A small directory service where shards register their `(shardId, host, port)` on startup and send periodic heartbeats.
3. **Heartbeats and TTL (Time-To-Live):** If a shard crashes without deregistering, its lease expires after a TTL so clients stop routing traffic to a dead address.
4. **Routing strategy:** A pure, deterministic function `shardFor(sku)` that runs quickly with zero network hops.

### The Object-Oriented Core: Patterns, Principles, and Consequences

* **Strategy Pattern (Gamma et al., 1994):** Encapsulate shard selection behind a `ShardRouter` interface so you can swap modulo hashing for rendezvous or consistent hashing without touching callers.
* **Single Responsibility Principle (SRP):** Routing chooses *which shard*; discovery resolves *where that shard lives*; transport sends *the RPC*. Keeping these three roles separate prevents **Big Ball of Mud** entanglement.
* **Law of Demeter (Principle of Least Knowledge):** Clients ask the router for an outcome on a SKU; they do not reach into registry maps, socket lists, or hash rings directly.

### Design Heuristic to Remember

> Separate *which shard owns the key* (pure deterministic logic) from *which address hosts that shard right now* (dynamic discovery).

### Failure Modes in the Wild

| Mistake | Named Principle or Smell Violated | What Happens in Production | Better Discipline |
| :--- | :--- | :--- | :--- |
| Hard-coding `host:port` inside client code | Coupling / **DIP** | Moving or restarting a shard breaks every client | Resolve live endpoints through the registry |
| Routing without heartbeats/TTL | Failure detection | Dead shards stay in the directory forever | Expire stale leases automatically |
| Mixing hash math inside gRPC stub calls | **SRP** violation | Hard to unit-test routing without real sockets | Extract a pure `ShardRouter` **Strategy** |

### Architecture Seam Sketch


![Figure 8.1: Deterministic ShardRouter strategy paired with TTL-based Registry discovery.](../figures/ch08-shard-routing.svg)
```text
sku ---> [ ShardRouter (Strategy) ] ---> shardId ---> [ Registry Lookup ] ---> host:port ---> [ Channel ]
```

### Distilled Mechanics: Split-Brain Routing Under Mismatched Topologies

Local per-SKU locks and idempotency ledgers only protect invariants when **every request for a given SKU lands on the same shard**. If Client A and Client B disagree on which shard owns `SKU-42`, each shard holds its own separate lock and ledger—allowing both writes to succeed and oversell stock.

![Figure 8.2: Why clients must agree on shard ownership.](../figures/ch08-topology-mismatch.svg)

Pairing a **deterministic `ShardRouter` strategy** with **TTL-based registry heartbeats** keeps clients aligned on live shard ownership and automatically evicts crashed nodes.

### Check Your Intuition
*(Answers and reasoning appear in Appendix B.)*
1. Why must two clients routing the same SKU agree on the same `shardId`?
2. What happens if a shard stops abruptly and the registry has no heartbeat TTL?
3. Why is the **Strategy pattern** a good fit for shard assignment?

### Further Reading & References
* Gamma, E., Helm, R., Johnson, R., & Vlissides, J. (1994). *Design Patterns: Elements of Reusable Object-Oriented Software*. Addison-Wesley. (Strategy.)
* Kleppmann, M. (2017). *Designing Data-Intensive Applications*. O'Reilly Media. (Partitioning / Sharding.)
:::

## Cleanroom Brief
Route inventory commands deterministically across multiple shard servers using a dynamic service registry.

## Invariants
- Identical SKUs always route to the same logical shard under a fixed topology.
- Expired or deregistered shards are never selected for new requests.

## Portable Prompt Contract
```text
Task: Implement deterministic shard routing and TTL-based registry resolution in `inventory-client` and `registry`.

Invariants:
- Identical SKUs always route to the same logical shard under a fixed topology.
- Expired or deregistered shards are never selected for new requests.

Constraints:
- Java 21, Spring Boot 4.2.1, explicit @Configuration / SmartLifecycle wiring.
- Immutable record mementos, sealed outcomes, "Ask, Don't Tell".
- Zero Lombok, zero reflection, zero *Utils/*Helper/*Common classes.
- Do not modify grading tests to make them pass.

Verification:
- Run `mvn -B -fae clean verify` and report test, PMD, and JaCoCo status.
```

## Prompt Clinic (Common Trap)
LLMs often use `String.hashCode()` directly with `% shardCount` without masking the sign bit, causing negative array indices.

## Tiered Hints
1. Normalize negative hashes safely (`Math.floorMod` or bitmasking).
2. Keep registry records immutable and time-stamped with an injected `Clock` for deterministic tests.
3. Cache active shard channels and close removed ones when a shard deregisters.

## Verification Gate
Run `mvn -B -fae clean verify` and confirm all tests pass, PMD reports zero violations, and JaCoCo meets the repository thresholds.
