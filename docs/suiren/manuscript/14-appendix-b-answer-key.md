# Appendix B: Check Your Intuition — Answer Key & Reasoning

This appendix provides concise answers and reasoning notes for the *Check Your Intuition* questions across Chapters 1 through 12. Use it *after* working through each chapter's lecture notes and architecture seam sketch.

## Chapter 1: Why `main()` Breaks at the Network Boundary
1. **Can you assume the server never received the request on `DEADLINE_EXCEEDED`?**  
   **No.** `DEADLINE_EXCEEDED` fires from a local client timer. From the client alone, you cannot tell **Window A** (never arrived) from **Window B** (server is still running) or **Window C** (server finished and the reply was dropped).
2. **Why does a TCP ACK not guarantee RPC completion?**  
   A TCP ACK only confirms that bytes arrived at the remote OS kernel's receive buffer. It says nothing about whether application code ran, committed state, or returned a reply.
3. **Which principle is violated when business code catches `StatusRuntimeException` directly?**  
   **Separation of Concerns (SoC)**, **Single Responsibility Principle (SRP)**, and **Information Hiding**. Transport errors should be translated once at the boundary adapter seam.
4. **Why is `LookupOutcome.Unavailable` safer than returning `null`?**  
   `null` erases the reason for failure and invites downstream `NullPointerException`. A sealed outcome forces every caller to handle failure explicitly at compile time.

## Chapter 2: Designing the `.proto` Seam Without Leaking State
1. **Why is reusing tag `= 3` worse than renaming a local variable?**  
   Renaming a local variable is checked by the Java compiler at build time. Reusing a `.proto` tag corrupts wire decoding for older clients and servers because protobuf transmits field numbers, not names.
2. **Which code smell appears when domain classes import `org.suiren.proto.v1.*` directly?**  
   **Shotgun Surgery** (and high efferent coupling / violated **DIP**). Wire schema edits scatter changes across domain logic and tests.
3. **Why validate `idempotency_key` at the adapter edge?**  
   **Fail-Fast** boundary validation rejects malformed wire defaults (`""` or `0`) before they can pollute domain commands or aggregates.

## Chapter 3: Objects, Not Bags of Data
1. **How does removing `setStock(int)` protect invariants when an AI agent edits a caller?**  
   Callers cannot force illegal states directly; every mutation must pass through `reserve(...)`, which owns and enforces the invariant.
2. **Which code smell appears when `ReservationService` reads `getStock()`, subtracts `qty`, and calls `setStock(...)`?**  
   **Feature Envy** (paired with an **Anemic Domain Model**). Logic that depends on `InventoryItem`'s state belongs inside `InventoryItem`.
3. **What compile-time advantage does a `sealed interface` give over `boolean` or `String`?**  
   Exhaustive `switch` checking: the Java 21 compiler flags any caller that forgets to handle a permitted outcome subtype.

## Chapter 4: Timeouts, Retries, and the Idempotency Discipline
1. **Why is "at-most-once" delivery impossible over an unreliable network?**  
   Because replies can be lost (Window C from Chapter 1), a sender cannot distinguish a lost request from a lost response without coordination.
2. **What should the server return if `idempotency_key="K1"` is reused with `qty=5` after `qty=2`?**  
   A **conflict outcome**—reusing a key with a different payload is a caller bug, not a valid replay.
3. **Why must deduplication live on the server?**  
   Multiple clients, load balancers, or crash-and-retry loops can resend the same command; only the server owns the authoritative state transition.

## Chapter 5: Concurrency Without Shared-Mutable Chaos
1. **Why is an immutable Java `record` thread-safe without `synchronized`?**  
   Because its fields are `final` and cannot change after construction, multiple threads can read it concurrently with zero risk of partial updates.
2. **What happens if you put `synchronized` on a method that makes a slow network call?**  
   Other threads block waiting for the lock while the socket waits (**lock convoy**), collapsing throughput and increasing deadlock risk.
3. **Why does a single-threaded test rarely catch a race condition?**  
   Without concurrent threads interleaving between read and write steps, check-then-act defects never overlap.

## Chapter 6: Durability Through Snapshots and Mementos
1. **Why save the idempotency ledger alongside stock counts?**  
   If keys are lost on restart, a client retrying a pre-restart command will double-deduct stock.
2. **How does the Memento pattern persist an aggregate without public setters?**  
   The aggregate exports an immutable `record` snapshot for saving and provides a constructor/factory to rebuild state from that snapshot on load.
3. **What happens if the JVM crashes halfway through writing directly to `inventory.snap`?**  
   The file is left truncated or corrupted. Writing to a temporary file and performing an atomic rename preserves the last good snapshot.

## Chapter 7: Explicit Lifecycle and Graceful Shutdown
1. **Why deregister from the registry before closing the gRPC socket?**  
   To stop new client traffic from routing to a port that is about to refuse connections.
2. **What makes a constructor that starts background threads hard to test?**  
   Creating the object immediately triggers side effects, port binds, or thread leaks before the test can configure or isolate it.
3. **Why must `stop()` be safe to call twice?**  
   Shutdown hooks, test teardown, and container error paths can invoke cleanup more than once; idempotent shutdown prevents double-close failures.

## Chapter 8: Service Discovery and Shard Routing
1. **Why must two clients agree on the same `shardId` for the same SKU?**  
   If they disagree, concurrent requests for the same SKU hit different shards and bypass per-SKU concurrency and idempotency guarantees.
2. **What happens if a shard crashes without heartbeat TTL?**  
   Dead endpoints stay registered indefinitely, causing clients to route traffic to unreachable ports.
3. **Why is Strategy a good fit for shard assignment?**  
   It lets you swap routing algorithms (modulo, consistent hashing) behind `ShardRouter` without changing callers.

## Chapter 9: Bidirectional Streaming and Backpressure
1. **Why is `StreamObserver.onNext` not thread-safe?**  
   gRPC requires sequential, non-concurrent calls on a single observer to preserve HTTP/2 stream frame ordering.
2. **What happens when a fast producer ignores a slow consumer?**  
   Unprocessed messages accumulate in memory until the JVM runs out of heap (`OutOfMemoryError`).
3. **How does `request(n)` reverse control?**  
   Instead of pushing blindly, the producer only sends up to `n` messages that the consumer has explicitly signaled capacity to handle.

## Chapter 10: Observability: Logs, Metrics, and Trace Context
1. **Why use a `ServerInterceptor` for timing instead of `System.nanoTime()` in every method?**  
   It applies timing, logging, and metadata propagation uniformly at one seam (**Decorator pattern**), preserving **SRP**.
2. **Difference between a metric and a structured log line?**  
   Metrics aggregate trends across many calls (rate, error count, p95 latency); structured logs capture details of one specific call (`correlationId`, `sku`, `outcome`).
3. **Why keep unique UUIDs out of metric labels?**  
   Every distinct label value creates a new time series in memory (**cardinality explosion**).

## Chapter 11: Automated Architecture Gates (PMD, JaCoCo, and Tests)
1. **Why can 95% line coverage still miss a critical bug?**  
   Coverage proves lines executed, not that assertions verified the right invariants or edge-case behavior.
2. **How does low cyclomatic complexity help humans and AI agents?**  
   Fewer branches make code easier to read, reason about, test, and refactor safely.
3. **Why is refactoring better than `@SuppressWarnings("PMD")`?**  
   Suppressions hide structural drift (**Broken Windows**); refactoring removes the underlying complexity.

## Chapter 12: Capstone: Integrating the Resilient Inventory Mesh
1. **Where does each invariant live?**  
   Routing in `ShardRouter`/`registry`, correlation IDs in interceptors, wire validation in the ACL adapter, stock/idempotency rules in `InventoryItem`, locking in the Monitor Object, and durability in `SnapshotStore`.
2. **What changes if file snapshots are replaced with a relational database?**  
   Only the `SnapshotStore` adapter implementation—the domain aggregate stays untouched (**DIP** / **OCP**).
3. **What is conceptual integrity?**  
   A codebase that feels governed by one coherent set of principles and boundaries rather than a patchwork of conflicting shortcuts.
