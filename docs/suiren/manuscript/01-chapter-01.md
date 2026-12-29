# Chapter 1: Why `main()` Breaks at the Network Boundary

*Part I: From Procedural Java to Wire Contracts*

::: lecture
## Learning Objectives

After this chapter, you should be able to trace a blocking lookup across the gRPC stack, explain what a deadline does and does not prove, and map each unchanged starter contract case to a domain outcome without allowing transport types to escape the adapter.

## Lecture Notes: Local Calls, Buffering, TCP/gRPC Mechanics, and Boundary Discipline

In your first Java course, you learned to break a program into methods. Calling `checkStock("SKU-42")` feels instant and reliable: Java pushes arguments onto the current thread's call stack, runs the code inside the same JVM process, and either hands back a return value or throws an exception. Both caller and callee share the same memory, the same clock, and the same fate.

A distributed system breaks every one of those assumptions. When a **client** calls a **server** across a network, it makes a **Remote Procedure Call (RPC)**. In **gRPC**, that call looks like a normal Java method in your editor, but underneath it crosses three distinct layers: your Java/Protobuf message, an **HTTP/2** stream, and a **TCP** network socket—with **operating-system buffers** sitting between every handoff.

### Foundations Primer: Buffering, TCP, HTTP/2, and gRPC

Before you can reason about gRPC timeouts or retries, you need to understand how **buffers** change delivery guarantees:

1. **Socket send and receive buffers (why writes return before the server runs):** When your client writes bytes to a TCP socket, the OS kernel copies them into a **client send buffer** (and on the other side, the remote OS kernel places arriving segments into a **server receive buffer**). A successful write or TCP ACK only proves buffering and transport transfer—it does **not** prove the server's Java thread dequeued the bytes, ran the handler, or committed state.
2. **Buffer pressure and head-of-line effects:** If a server is slow or paused, its receive buffer fills up, TCP flow control (`rwnd` / windowing) slows the sender, and in-flight requests sit queued in memory. Under HTTP/2, flow-control windows also exist per stream and per connection, so a stalled stream can delay neighboring work if you are not careful.
3. **TCP is a byte-stream transport, not an RPC guarantee:** TCP reorders and retransmits segments to deliver an ordered byte stream, then emits a **TCP ACK** at the kernel layer. Application-level completion only happens when the server sends the gRPC reply and trailers back.
4. **HTTP/2 multiplexes many RPCs over one TCP connection:** gRPC frames messages into independent HTTP/2 streams over a persistent connection pool owned by **`ManagedChannel`**. Reusing one channel avoids repeated handshakes and socket churn.
5. **gRPC deadlines are enforced by a local timer on the client:** `.withDeadlineAfter(2, TimeUnit.SECONDS)` starts a local countdown and propagates the remaining budget in HTTP/2 headers. If the timer expires before the reply finishes arriving, the client aborts waiting and throws **`StatusRuntimeException`** with **`DEADLINE_EXCEEDED`**.

![Figure 1.1: TCP byte-stream delivery vs. RPC application completion.](../figures/ch01-tcp-vs-rpc.svg)

![Figure 1.2: Three failure windows when DEADLINE_EXCEEDED fires on the client.](../figures/ch01-deadline-windows.svg)

![Figure 1.3: The gRPC-over-HTTP/2-over-TCP protocol stack owned by ManagedChannel.](../figures/ch01-http2-grpc-stack.svg)

![Figure 1.4: Life of a unary gRPC request across client/server buffers and layers.](../figures/ch01-request-sequence.svg)

### Worked Lookup Trace: `SKU-42`

Start with the call site and follow one concrete lookup. In the completed Chapter 1 implementation, `GrpcInventoryClient.lookupStock("SKU-42")` validates its input, builds a `LookupStockRequest`, and invokes a blocking stub. The blocking call does not mean the network is synchronous in the same way as a local Java method: the caller's thread waits while gRPC serializes the request and hands it to the channel. The channel owns connection management and can carry many HTTP/2 RPC streams over one TCP connection.

The request passes through several queues. A successful write into a client-side buffer only means the next layer accepted bytes. TCP acknowledges byte ranges; it does not acknowledge the inventory method's business result. The server runtime later reads a complete HTTP/2 message, decodes the protobuf request, and schedules the generated service method. The handler then reads inventory and returns a protobuf reply. The client adapter can construct a `LookupOutcome` only after that reply is delivered and decoded.

The three starter tests make this path concrete. The first server is seeded with `SKU-42 -> 7` and the test expects `Found("SKU-42", 7)`. The second server is reachable but has no matching SKU, so it returns a normal reply that maps to `NotFound`. The third test creates a channel for a name with no server; it expects an `Unavailable` outcome. The tests deliberately do not require a TCP socket, and the third only asserts the outcome type rather than a particular status string. They validate mapping behavior, not real-network buffering or a particular two-second deadline.

Because **buffers decouple sending from executing**, all three failure windows in Figure 1.2 look identical from the client's deadline timer:
* **Window A (before arrival):** DNS failure, refused connection, or dropped packets never filled the server receive buffer.
* **Window B (during execution):** Bytes entered the server buffer, and the handler is still queued or running when the client's timer fires.
* **Window C (reply lost):** The server already executed and committed, and the response frames were lost or delayed in transit.

For a **read-only** lookup like `LookupStock`, retrying after `DEADLINE_EXCEEDED` is safe. For a **state-changing write** like `ReserveStock` (Chapter 2 and Chapter 4), buffer/reply ambiguity is why blind retries require an **idempotency key**.

### Trade-Offs and Limits

A blocking stub is appropriate for the starter because it makes the three adapter outcomes easy to see. In a server, each blocked call consumes a thread while it waits, so the surrounding concurrency policy must bound work; a deadline limits the wait but does not tell the application whether remote work completed. The two-second deadline in the walkthrough is an explicit design choice, not a value asserted by the contract tests. Similarly, rejecting `null` or blank SKU values is useful boundary validation, but those three tests do not establish that policy. Keep the distinction between a test contract and an additional design decision visible.

### The Object-Oriented Core: Patterns, Principles, and Consequences

* **Separation of Concerns (SoC):** Keep network transport mechanics separate from business decisions so each can be tested and changed independently.
* **Facade & Adapter Patterns (Gamma et al., 1994):** Wrap the generated gRPC stub inside `org.suiren.client.GrpcInventoryClient`, translating wire replies and `StatusRuntimeException` into `org.suiren.domain.LookupOutcome`.
* **Single Responsibility Principle (SRP) (Martin, 2003):** Callers change when business workflows change; `GrpcInventoryClient` changes when gRPC transport or deadline configuration changes.
* **Information Hiding (Parnas, 1972):** Callers depend only on `InventoryClient` and `LookupOutcome`. Zero `io.grpc.*` or `com.google.protobuf.*` imports leak into `org.suiren.domain`.
* **Fail-Fast & Explicit Failure Modeling:** Returning `null` from a `catch` block hides *why* a call failed and invites `NullPointerException`. Returning a Java 21 `sealed interface` forces every caller to handle `Found`, `NotFound`, and `Unavailable`.

### Architecture Seam Sketch

![Figure 1.5: Crossing the network boundary through an InventoryClient adapter seam.](../figures/ch01-rpc-boundary.svg)

### Step-by-Step Implementation Guide

Open `src/main/java/org/suiren/client/GrpcInventoryClient.java` and complete these exact steps:

1. **Validate the input SKU:** Reject `null` or blank SKUs early with `IllegalArgumentException`.
2. **Build the blocking stub with a deadline:** Construct `InventoryServiceGrpc.newBlockingStub(channel)` and attach `.withDeadlineAfter(2, TimeUnit.SECONDS)` on each call.
3. **Construct the protobuf request:** Build `LookupStockRequest.newBuilder().setSku(sku).build()`.
4. **Invoke the RPC and map the reply:**
   * If `reply.getFound()` is `true`, return `new LookupOutcome.Found(reply.getSku(), reply.getAvailableQuantity())`.
   * Otherwise, return `new LookupOutcome.NotFound(reply.getSku())`.
5. **Catch `StatusRuntimeException` explicitly:** Map it to `new LookupOutcome.Unavailable(ex.getStatus().getCode().name())` (never return `null`).

The mapping is directional. A reply with `found=true` becomes `Found`; a reply with `found=false` becomes `NotFound`; a gRPC status becomes `Unavailable`. Do not put `StatusRuntimeException` into `LookupOutcome` or make a domain object inspect a generated protobuf message. The adapter is the one place that understands both vocabularies.

```java
// Illustrative Chapter 1 pattern (org.suiren.client)
LookupStockRequest request = LookupStockRequest.newBuilder()
        .setSku(sku)
        .build();
try {
    LookupStockReply reply = stub
            .withDeadlineAfter(2, TimeUnit.SECONDS)
            .lookupStock(request);
    if (reply.getFound()) {
        return new LookupOutcome.Found(reply.getSku(), reply.getAvailableQuantity());
    }
    return new LookupOutcome.NotFound(reply.getSku());
} catch (StatusRuntimeException ex) {
    return new LookupOutcome.Unavailable(ex.getStatus().getCode().name());
}
```

### Recap

- Buffer acceptance and TCP acknowledgement do not establish that business code ran.
- A deadline describes the caller's wait budget, not the server's final state.
- The three starter tests distinguish two successful replies from an unreachable-server status.
- Translate transport and protobuf observations once, at the client adapter boundary.

### Check Your Intuition
*(Answers and reasoning appear in Appendix B.)*
1. If a client hits `DEADLINE_EXCEEDED`, can you assume the server never received the request? Explain using buffers and the three failure windows.
2. Why does a TCP ACK not guarantee that a gRPC call completed?
3. Which principle is violated when business code catches `StatusRuntimeException` directly?
4. Which failure information does `LookupOutcome.Unavailable` preserve that `null` loses, and what must a caller still do with it?
5. For each starter contract test, state whether the adapter receives a reply or a gRPC status and which `LookupOutcome` it must return. Which test does not assert an exact status code?

### Further Reading & References
* Gamma, E., Helm, R., Johnson, R., & Vlissides, J. (1994). *Design Patterns: Elements of Reusable Object-Oriented Software*. Addison-Wesley.
* gRPC Authors. (n.d.). *Core concepts, architecture and lifecycle*. <https://grpc.io/docs/what-is-grpc/core-concepts/>
* gRPC Authors. (n.d.). *Deadlines*. <https://grpc.io/docs/guides/deadlines/>
* Martin, R. C. (2003). *Agile Software Development, Principles, Patterns, and Practices*. Pearson.
* Parnas, D. L. (1972). On the criteria to be used in decomposing systems into modules. *Communications of the ACM*, 15(12), 1053-1058.
:::

## Cleanroom Brief
Implement `lookupStock(String sku)` in `org.suiren.client.GrpcInventoryClient` so all three contract tests in `UnaryLookupContractTest` pass.

Before changing the method, write down the input, transport observation, and expected outcome for each existing test. Keep the test file unchanged. Treat the two-second deadline and blank-SKU rejection as implementation policies to reason about; do not claim that the three contract tests assert either one.

## Invariants
- A remote call may time out, return a status error, or fail to connect without throwing a domain exception.
- Generated protobuf stubs stay inside `org.suiren.client` and never leak into `org.suiren.domain`.

## Applied Exercise: Build a Failure Trace Table

Compare a reachable server returning `found=false`, an unreachable server, and a server that has a reply ready only after the client deadline. For each case, write the client-visible event, the adapter's outcome, and what remains unknown about server execution. Identify which two cases may both appear as a status to the client and why a status must not be rewritten as `NotFound`.

## Verification Gate
On a fresh checkout, the test phase is expected to fail because `lookupStock` throws `UnsupportedOperationException`. After implementing the adapter, run `mvn -B -fae clean verify`: confirm all three unchanged tests pass and PMD reports zero violations. The starter generates a JaCoCo report but does not enforce a numeric coverage threshold.
