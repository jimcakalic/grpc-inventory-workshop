# Chapter 8: Service Discovery and Shard Routing

*Part III: Distributed Coordination, Streaming & Backpressure*

::: lecture
## Learning Objectives

After this chapter, you should be able to trace a SKU through the workshop's actual picker, name resolver, registry snapshot, and channel; state the topology assumptions behind `floorMod`; and explain why stale endpoint removal is not the same as transferring ownership or fencing an old writer.

## Lecture Notes: Which Shard, Which Address, Which Owner?

“Where should this request go?” hides two independent decisions. **Ownership** maps a stable key to a logical shard. **Discovery** resolves that logical shard to a current `instanceId`, host, and port. The gRPC channel transports the call after both decisions. A registry can tell a client which endpoints recently renewed; it cannot tell the domain that a key's data was moved or that a previous owner has stopped writing.

### Distilled Mechanics: The Workshop's Actual Route

The client uses the SKU as the shard key. `ShardSubchannelPicker` reads `TARGET_SKU`, obtains `totalShards` from the ready endpoint attributes, computes `Math.floorMod(sku.hashCode(), totalShards)`, and chooses a ready subchannel whose advertised `shardId` matches. A session request carrying `TARGET_INSTANCE` follows a different branch: it selects that exact ready logical instance or returns `UNAVAILABLE`. Calls without either routing header use round-robin among ready subchannels; they are not SKU-pinned.

The picker takes the first non-null `totalShards` attribute among the ready subchannels; it does not reject a ready set whose endpoints advertise inconsistent shard counts. The registry catalog permits endpoints to register different topology values, so the deployment must keep that metadata consistent. If the set is mixed, the first available attribute can change as subchannels become ready or unavailable, and the same SKU can be routed under different divisors. Treat a mixed topology as a deployment error, not as a supported migration strategy.

The registry owns endpoint facts, not the hash function. An inventory process registers service name, instance ID, host, port, shard ID, and total shard count. `RegistryNameResolver` watches the registry stream and translates endpoint snapshots into gRPC address groups with shard attributes. `ShardAwareLoadBalancer` creates subchannels from those groups and returns a picker for ready endpoints. If the required shard or pinned instance is not ready, the picker returns `UNAVAILABLE`; it does not fall back to another shard and risk writing the wrong owner.

This is a sequence of state transformations. The registry watch first yields a protobuf endpoint snapshot. The resolver translates its address and shard metadata into an `EquivalentAddressGroup`; the load balancer creates or updates the associated subchannel; the subchannel reports a connectivity state; and a newly built picker considers only endpoints currently marked ready. The picker is a snapshot of the load balancer's view at that instant. An update arriving a moment later can change the next pick, while an RPC already selected for the old subchannel may still be in flight.

The route also depends on the header. With `TARGET_SKU`, the picker chooses the shard indicated by the ready set's topology attribute. With `TARGET_INSTANCE`, it chooses that exact logical instance for a pinned session. With neither, it can round-robin across ready subchannels, which is appropriate only for calls that are not tied to shard state. This is why a long-lived session is not interchangeable with a stateless unary pick: after its pinned endpoint disappears, the session must reconnect and establish a new selected instance.

That strict branch provides affinity, not ownership fencing: if a replacement registers the same stable `instanceId`, the name identifies the new endpoint but does not prove which process owns the persisted state.

![Figure 8.1: The workshop's load balancer selects by shard attributes while the name resolver supplies changing addresses.](../figures/ch08-shard-routing.svg)

### Worked Example: Fixed Topology Versus Resharding

With `totalShards = 3`, every client using the same Java `String.hashCode` rule maps `SKU-42` to one logical shard. A new endpoint address for that same shard can be published by the registry without changing the owner. But changing the shard count from three to four changes the modulo divisor; many SKUs map to different shard IDs. The new calculation does not copy their product snapshots, retry records, or versions to the new owner.

If one client routes a mutation under the three-shard view and another routes it under the four-shard view, both can reach a live process and each process can enforce its own local lock correctly. The application-level invariant still fails because the two writes target separate state owners. A safe topology transition needs a membership protocol, a data movement plan, and a fence or epoch checked by the mutating owner. An endpoint revision helps a client detect a changed snapshot; it is not an ownership lease or fencing token.

For a concrete Java example, `"SKU-42".hashCode()` is `-1846906546`: `Math.floorMod(hash, 3)` and `Math.floorMod(hash, 4)` both select shard 2. `"SKU-43".hashCode()` is `-1846906545`: it maps to shard 0 with three shards and shard 3 with four. The unchanged value is not evidence that the whole keyspace stays put; the moved value shows the state-transfer problem directly. A negative Java hash is legal, and `floorMod` normalizes the index. The `%` operator would return a negative remainder for some values, which is not a valid array or shard index.

Figure 8.2 follows the moved `SKU-43`: a three-shard view selects shard 0, while a four-shard view selects shard 3. Each owner's local lock can work as designed while the overall single-owner invariant fails.

![Figure 8.2: Different shard counts route SKU-43 to separate owners; local locks do not coordinate them.](../figures/ch08-topology-mismatch.svg)

### Staleness, Heartbeats, and Stable IDs

The inventory server sends heartbeats every two seconds; the registry expires entries after six seconds and sweeps on a shorter period. If the client stream completes, the registry removes the endpoint immediately. If a heartbeat disappears without completion, the TTL eventually removes it. Neither event instantly changes every client's view: the watch update must arrive, a reconnect must succeed, and the load balancer must apply the new address set. A currently ready subchannel or an in-flight call can still be using an older view during that interval.

TTL is failure detection by absence of renewal. A slow scheduler, network partition, or registry overload can make a live owner appear stale; a partitioned old process may still accept writes from clients that can reach it. Deleting its registry record does not revoke its write authority. To claim safe failover, the old owner must be stopped or fenced, and the new owner must receive the state and a higher epoch that the storage boundary enforces.

The workshop uses `inventory-<shardId>` as a stable logical `instanceId`, and the catalog is keyed by that string. This is convenient for replacing a single owner and keeping shard sessions pinned by name. It assumes there is not a second live process with the same shard ID. If overlapping replicas register the same ID, the new catalog value replaces the old endpoint; the registry does not keep two independent owners or issue a fencing token.

Heartbeat traffic by itself does not necessarily send a new watch snapshot. The catalog updates its last-heartbeat time but only broadcasts when endpoint membership or routing fields change. If a heartbeat stream completes, the endpoint is removed and a new snapshot is sent. If the stream is interrupted, the client resolver must reconnect to the registry; the registry's TTL reaper eventually removes an entry that no longer renews. These are control-plane updates. A client with a stale snapshot can still have a ready old subchannel until it processes the update, and an in-flight call is not recalled by a new resolver result.

### Failure Modes and Design Responses

| Mistake | Result | More precise discipline |
| :--- | :--- | :--- |
| Hard-code an address in the client | Replacing a shard requires a client rebuild | Resolve current endpoint snapshots by service name |
| Assume modulo routing migrates data | New topology sends writes to empty or stale state | Treat shard-count change as a data migration with fencing |
| Treat TTL expiry as proof the old process stopped | A partitioned writer can continue to accept writes | Enforce an owner epoch or externally fence the old writer |
| Select any ready endpoint for a SKU | A healthy but wrong shard can receive the mutation | Match both logical shard and ready endpoint metadata |
| Give each replica the same stable ID without single-owner control | Registry replacement hides an overlapping process | Use unique process identities plus explicit ownership, or prevent overlap |

### Trade-Offs and Limits

Modulo hashing is easy to calculate and reason about for a fixed shard count, but adding or removing a shard can remap many keys. Consistent or rendezvous hashing can reduce remapping, but neither algorithm moves the data or fences an old writer. A registry reduces hard-coded addresses and supports discovery updates, but adds a control-plane dependency and stale-view behavior. A pinned long-lived stream improves per-instance affinity while that instance is ready; after replacement it must reconnect and establish a new session before sending more frames.

### Recap

- The load balancer chooses a ready endpoint for the shard; the name resolver supplies changing addresses.
- SKU routing is deterministic only for a common shard count and hash rule.
- A resolver revision and heartbeat TTL describe discovery state, not data migration or fencing.
- A stable logical instance ID is safe only under the current one-owner-per-shard assumption.
- Safe resharding requires both state movement and an ownership protocol enforced by writers.

### Further Reading & References
* gRPC-Java. (n.d.). *NameResolver Javadoc*. <https://grpc.github.io/grpc-java/javadoc/io/grpc/NameResolver.html>
* gRPC-Java. (n.d.). *LoadBalancer Javadoc*. <https://grpc.github.io/grpc-java/javadoc/io/grpc/LoadBalancer.html>
* Kleppmann, M. (2017). *Designing Data-Intensive Applications*. O'Reilly Media.
:::

## Check Your Intuition
*(Answers and reasoning appear in Appendix B.)*

1. Why must clients with the same topology route a SKU to the same logical shard?
2. What can a registry infer from an expired heartbeat, and what cannot it infer about the old process?
3. Why does changing `totalShards` require a data migration even though `floorMod` is deterministic?
4. What is the limit of reusing `inventory-<shardId>` as an instance ID when two processes overlap?

## Cleanroom Brief

Trace an inventory request through the workshop's `TARGET_SKU` and `TARGET_INSTANCE` paths. State the single-owner topology assumptions and identify which behaviors would require a resharding or fencing protocol not present in the current repository.

## Invariants

- Identical SKUs map to the same shard only when hash rules and `totalShards` agree.
- With consistent endpoint topology, the picker selects a ready endpoint matching the selected logical shard or pinned instance; it does not silently route to a different owner.
- A registry revision or expired heartbeat alone never proves that an old writer is fenced.
- Changing the shard count requires an explicit data movement and ownership transition.

## Portable Prompt Contract
```text
Task: Verify deterministic shard selection and registry-backed address resolution without claiming that discovery migrates or fences data.

Invariants:
- The same SKU and fixed topology select the same logical shard.
- A mutation only reaches a ready endpoint advertising the selected shard or pinned instance.
- TTL expiry removes stale discovery state but does not by itself fence an old writer.

Constraints:
- Keep logical routing, endpoint discovery, and transport connection responsibilities separate.
- Java 21, immutable endpoint mementos, explicit gRPC resolver/load-balancer wiring.
- Do not assume a changed shard count preserves data placement or that one stable instance ID supports overlapping owners.

Verification:
- Test negative and positive hashes, missing endpoints, topology mismatch, watch updates, TTL expiry, and pinned-instance unavailability.
```

## Applied Exercise: Audit the Ownership Change

Take three sample SKUs under `N = 3` and calculate their logical shards with `Math.floorMod`. Recalculate them under `N = 4` and list the keys that moved. For one moved SKU, specify how its product snapshot, version, and retry records reach the new owner; how clients learn the new topology; and what prevents the old owner from accepting a concurrent write. Identify the steps the current workshop does not implement.

## Prompt Clinic (Common Trap)

Using `hash % shardCount` can produce a negative result for a negative Java hash. `Math.floorMod` normalizes the index, but it does not solve topology agreement, data movement, or owner fencing.

## Tiered Hints

1. The picker reads `TARGET_SKU` or `TARGET_INSTANCE` from call metadata and only considers ready subchannels.
2. Compare the shard count in the endpoint attributes before assuming two clients derive the same owner.
3. Separate discovery removal from the act that prevents an old process from writing the same state.

## Verification Gate

Run the resolver and load-balancer tests for routing, absent endpoints, and updates. If proposing resharding, add isolated tests for state transfer and fencing; a fixed-topology picker test cannot establish those guarantees.
