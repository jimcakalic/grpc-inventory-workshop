# Chapter 1: Why `main()` Breaks at the Network Boundary

*Part I: From Procedural Java to Wire Contracts*

::: lecture
## Learning Objectives

After this chapter, you should be able to trace a blocking lookup across the gRPC stack, explain what a deadline does and does not prove, map each unchanged starter contract case to a domain outcome, and establish an evidence-based coverage gate for the code you develop.

## Lecture Notes: Local Calls, Buffering, TCP/gRPC Mechanics, and Boundary Discipline

In your first Java course, you learned to break a program into methods. Calling `checkStock("SKU-42")` feels instant and reliable: Java pushes arguments onto the current thread's call stack, runs the code inside the same JVM process, and either hands back a return value or throws an exception. Both caller and callee share the same memory, the same clock, and the same fate.

A remote call crosses process and network boundaries that a local call does not. When a **client** calls a **server** across a network, it makes a **Remote Procedure Call (RPC)**. In **gRPC**, that call looks like a normal Java method in your editor, but its message is serialized, carried on an **HTTP/2** stream, and transported as bytes over **TCP**. Application, transport, and operating-system buffers can separate these stages; not every handoff is an OS socket buffer.

### Foundations Primer: Buffering, TCP, HTTP/2, and gRPC

Before you can reason about gRPC timeouts or retries, you need to understand how **buffers** change delivery guarantees:

1. **Local writes and peer acknowledgement are different events:** A successful socket write means the local operating system accepted the reported bytes for sending; it does not establish that the peer received them. A TCP acknowledgement reports receipt of a range of byte sequence space by the peer TCP stack, not that the server application read it, ran its handler, or committed state. A gRPC API accepting a message is not itself a socket-write or peer-delivery acknowledgement.
2. **Buffer pressure and head-of-line effects:** If a server reads slowly, receive buffers can fill and TCP receive-window flow control can slow the sender. HTTP/2 also has stream-level and connection-level flow-control windows. Streams have separate logical messages, but shared connection limits and TCP packet loss can still delay neighboring work; none of these mechanisms is an application-wide memory bound.
3. **TCP is a byte stream, not an RPC result:** TCP delivers bytes in order to the receiving application, retransmitting as needed while the connection remains viable. Acknowledgements describe transport progress, not the business result. Separately, a server can finish its work and send a reply and final status; the client knows the RPC's result only if it receives and processes an appropriate response and status.
4. **HTTP/2 multiplexes RPCs on connections:** gRPC encodes messages with its own length prefix, carries them in HTTP/2 DATA frames, and writes the resulting bytes to the transport. One HTTP/2 connection can carry multiple RPC streams. A `ManagedChannel` can manage zero or more connections, select among endpoints, and reconnect; reuse is encouraged but does not promise a single permanent socket or a pool. DATA-frame and gRPC-message boundaries need not coincide.
5. **A client deadline bounds the whole RPC:** `.withDeadlineAfter(2, TimeUnit.SECONDS)` creates a deadline on the derived stub before the call. gRPC transmits the remaining budget as timeout metadata when the request is sent. If the client's deadline expires first, the blocking call reports `DEADLINE_EXCEEDED`; server work may continue unless it cooperates with cancellation. Application code can also return that status, so the status alone does not identify its source.

![Figure 1.1: TCP byte-stream delivery vs. RPC application completion.](../figures/ch01-tcp-vs-rpc.svg)

![Figure 1.2: Three failure windows when DEADLINE_EXCEEDED fires on the client.](../figures/ch01-deadline-windows.svg)

![Figure 1.3: The gRPC-over-HTTP/2-over-TCP protocol stack on an example connection.](../figures/ch01-http2-grpc-stack.svg)

![Figure 1.4: An illustrative unary request moves from the stub through client framing and the two TCP endpoints to server execution; a TCP acknowledgement is separate from the reply and final status.](../figures/ch01-request-sequence.svg)

### Worked Lookup Trace: `SKU-42`

Start with the call site and follow one concrete lookup. In the completed Chapter 1 implementation, `GrpcInventoryClient.lookupStock("SKU-42")` validates its input, builds a `LookupStockRequest`, and invokes a blocking stub. The caller's thread waits while gRPC serializes the request and manages transport work independently. For this illustration, assume the channel selects one established HTTP/2-over-TCP connection; multiple RPC streams can share it. A channel can instead have no ready connection, manage more than one, or reconnect.

The request passes through several queues. The runtime first serializes and length-prefixes the gRPC message, then packages request headers and message bytes into HTTP/2 frames before the transport writes bytes to the socket. A successful local write reports acceptance by the local OS; a later TCP acknowledgement indicates peer TCP receipt of the acknowledged bytes, not execution. Neither event guarantees that the full request reached the server application. The server runtime reads the byte stream, processes HTTP/2 frames, reconstructs the gRPC message, decodes the protobuf, and dispatches the service method. The handler reads inventory and returns a reply; its runtime sends the response and final status. On successful completion the blocking stub returns the decoded reply, which the adapter maps to a `LookupOutcome`. Figure 1.4 depicts one possible ordering, not a promise that an acknowledgement precedes handler execution; a client deadline can expire at any point in this path.

The three starter tests make this path concrete. The first server is seeded with `SKU-42 -> 7` and the test expects `Found("SKU-42", 7)`. The second server is reachable but has no matching SKU, so it returns a normal reply that maps to `NotFound`. The third test creates a channel for a name with no server; it expects an `Unavailable` outcome. The tests deliberately do not require a TCP socket, and the third only asserts the outcome type rather than a particular status string. They validate mapping behavior, not real-network buffering or a particular two-second deadline.

### Optional Preview: A Visible Local Lookup

The published starter pinned in Technical Requirements contains the contract tests, not a running application. A separately supplied **unpublished preview** adds a small Spring application and a fixed-data example server. If your instructor has given you that preview, its `org.suiren.runtime` package wires a local server, channel, and `InventoryClient`; `org.suiren.server.ExampleInventoryService` answers `SKU-42` with seven units. This is demonstration data, not a stock store, registry, or production deployment. The ordinary Chapter 1 tests and instructions work with the pinned starter whether or not you have the preview.

In the preview, the browser lookup is an additional observer of your work, not a replacement for the tests. Before you complete the adapter, the page reports that the exercise is pending, even though a direct call to the example server can succeed. After implementing and testing `lookupStock`, run `mvn spring-boot:run` from the preview starter root, open `http://localhost:8080/`, and search for `SKU-42`; the result should report seven units. Stop the process with Ctrl+C. This run command does not run the contract tests; use `mvn -B -fae clean verify` separately. The preview listens on local plaintext gRPC port `9091` and web port `8080`; resolve a port conflict before starting it. Chapter 7 revisits lifecycle ownership, and Chapters 13–14 explain the page and container when those topics are useful.

The foundations scenario identified what a caller can know; here the task is to implement the translation and identify its evidence. Follow the three observations into the adapter:

| Observation at the blocking stub | Adapter decision | What the unchanged starter test establishes |
| :--- | :--- | :--- |
| A reply says `found=true` with `SKU-42` and quantity `7` | Return `Found("SKU-42", 7)` using the reply fields | The in-process found case maps the returned SKU and quantity |
| A reply says `found=false` | Return `NotFound` using the reply SKU | A normal reply for an absent item is not a transport failure |
| The call throws `StatusRuntimeException` | Return `Unavailable` with the status code name | The unavailable-server case checks the outcome type, not a specific code name |

This table is a decision aid for the implementation below, not an instruction to catch every exception. Input validation happens before the RPC; do not turn an invalid SKU or an unexpected programming error into a claim that the remote service is unavailable. A real-network deadline scenario needs a separate test or drill; the three contract cases alone cannot establish its timing or which remote event occurred.

Because **buffers decouple sending from executing**, all three failure windows in Figure 1.2 look identical from the client's deadline timer:
* **Window A (before arrival):** The request is delayed or lost before the server receives it; the handler has not run. A refused connection can instead produce an earlier `UNAVAILABLE` status rather than a deadline.
* **Window B (processing):** The server received the request, but the handler is queued or still running when the client's timer fires. It may subsequently finish.
* **Window C (reply delayed or lost):** The server already completed the operation, but the reply has not reached the client in time. For a mutation, completion may have included a state change.

For a **read-only** lookup like `LookupStock`, a retry does not repeat a stock mutation, though it may observe a newer value and still needs a bounded policy. For an ambiguous **state-changing** reservation, a retry can repeat an effect; a suitably scoped idempotency key and server-side outcome record can make retries safe under the contract and retention assumptions developed in Chapter 4. A key alone is not a guarantee.

### Trade-Offs and Limits

A blocking stub is appropriate for the starter because it makes the three adapter outcomes easy to see. In a server, each blocked call consumes a thread while it waits, so the surrounding concurrency policy must bound work; a deadline limits the wait but does not tell the application whether remote work completed. The two-second deadline in the walkthrough is an explicit design choice, not a value asserted by the contract tests. Similarly, rejecting `null` or blank SKU values is useful boundary validation, but those three tests do not establish that policy. Keep the distinction between a test contract and an additional design decision visible.

### Why Choose gRPC? Compare an HTTP Resource API

This book chooses gRPC because the inventory exercise needs a named service contract, generated Java client and server types, and later, an opportunity to study unary and streaming calls through one RPC framework. It is a teaching choice, not a claim that every inventory application should use gRPC. Before selecting a technology for a real system, identify its consumers, deployment environment, interaction patterns, and operational constraints.

Imagine a different team building a browser-accessible inventory catalog. A possible resource-oriented HTTP API could accept `GET /inventory/SKU-42` and return a JSON representation such as `{"sku":"SKU-42","availableQuantity":7}` with a `200` response. A documented `404` might mean that the resource was not found. These are **illustrative design choices**, not endpoints supplied by the starter. An HTTP response is an observation at a point in time, not a promise that seven units will still be available when someone places an order. In this alternative, the team must define error responses, authentication, caching and freshness, timeouts, versioning, and mutation semantics just as deliberately as for gRPC.

REST is an **architectural style** with constraints on interactions, including resource identification, representations, stateless requests, and a uniform interface; it is not another name for JSON or every API that uses HTTP. Our brief example is a resource-oriented HTTP/JSON sketch, not evidence that an entire system satisfies all REST constraints. A resource can have other representation formats, and JSON can also be used in non-REST APIs. The original [REST description](https://roy.gbiv.com/pubs/dissertation/rest_arch_style.htm) and [HTTP semantics](https://www.rfc-editor.org/rfc/rfc9110.html) explain these distinctions in more detail.

| Decision | gRPC with Protobuf in this book | A resource-oriented HTTP/JSON alternative |
| :--- | :--- | :--- |
| Contract and clients | A `.proto` declares operations and messages; generators produce language-specific types and stubs. The schema and runtime add tooling and a versioning process. | Resources, methods, representations, and statuses form the contract. Humans can often inspect JSON directly; an API description can also support validation and generated clients, but must be kept aligned with behavior. |
| Interaction | Unary calls fit the initial lookup; the framework also supports client, server, and bidirectional streaming. Long-lived streams require lifecycle, flow-control, and recovery decisions. | Ordinary request/response fits a lookup naturally. Server-sent events or WebSockets can address some live-update needs, with their own protocols and operational choices; a JSON API does not inherently provide gRPC's streaming model. |
| Browser and diagnostics | Native gRPC needs suitable client and intermediary support. Browser integrations can use [gRPC-Web](https://grpc.io/docs/platforms/web/basics/) and compatible infrastructure; the workshop instead serves a web interface from a separate HTTP adapter. | Browsers and common HTTP tools can consume HTTP/JSON directly. Readable messages aid investigation, but sensitive fields still require access controls and careful logging. |
| Operations and performance | HTTP/2, generated tooling, proxies, TLS, and trailers need compatible infrastructure and operator knowledge. Binary messages can be compact. | Existing HTTP infrastructure can be convenient, but proxies, caching, authentication, and schema coordination still need configuration. JSON can be larger and easier to inspect; benchmark the actual workload rather than assuming either choice is faster. |

For internal Java services that need streaming and share a maintained schema, the book's gRPC contract is a reasonable starting point. For a public catalog serving browsers and many independent consumers that mainly retrieve resources, an HTTP/JSON API may be easier to adopt and operate. A team can expose both through deliberate adapters if the extra contracts, authorization rules, tests, and versioning costs are worthwhile. A generated client is not a guarantee of compatible business behavior, and neither API style makes the network reliable or a reservation retry safe.

### The Object-Oriented Core: Patterns, Principles, and Consequences

* **Separation of Concerns (SoC):** Keep network transport mechanics separate from business decisions so each can be tested and changed independently.
* **Facade & Adapter Patterns (Gamma et al., 1994):** Wrap the generated gRPC stub inside `org.suiren.client.GrpcInventoryClient`, translating wire replies and `StatusRuntimeException` into `org.suiren.domain.LookupOutcome`.
* **Single Responsibility Principle (SRP) (Martin, 2003):** Callers change when business workflows change; `GrpcInventoryClient` changes when gRPC transport or deadline configuration changes.
* **Information Hiding (Parnas, 1972):** Callers depend only on `InventoryClient` and `LookupOutcome`. Zero `io.grpc.*` or `com.google.protobuf.*` imports leak into `org.suiren.domain`.
* **Fail-Fast & Explicit Failure Modeling:** Returning `null` from a `catch` block hides *why* a call failed and invites `NullPointerException`. A Java 21 `sealed interface` names the permitted outcome types, such as `Found`, `NotFound`, and `Unavailable`. An exhaustive switch can receive a compile-time completeness check, but callers can ignore the result or use a catch-all; the type does not force every caller to handle each outcome meaningfully. Chapter 3 examines that distinction.

### Architecture Seam Sketch

![Figure 1.5: A caller uses the InventoryClient contract; GrpcInventoryClient implements it and translates gRPC replies and statuses into domain outcomes.](../figures/ch01-rpc-boundary.svg)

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

### Build Tests and a Coverage Gate Early

The three contract cases establish important mappings, but they are not an exhaustive specification of your adapter. For example, the walkthrough also chooses to reject null and blank SKUs. Write your own tests for those policies in a separate test class and assert the intended exception; do not modify `UnaryLookupContractTest`. Examine the remaining uncovered handwritten code and decide which observable behaviors deserve tests. Executing a path is not enough: a test should fail when the behavior it claims to protect is wrong.

The public starter initially attaches JaCoCo's agent and generates a report, but does not check a threshold. First finish the lookup implementation and run `mvn -B -fae clean verify` from the starter root. Once the tests and PMD pass, open `target/site/jacoco/index.html`. Inspect the instruction count for the handwritten classes and their source views, not just the overall percentage: the original report also includes generated Protobuf code. Coverage counts bytecode execution, not correctness, and a bundle-wide percentage can hide gaps in an individual class.

To measure the same meaningful scope in the report and the gate, exclude the generated Java package from both. The starter's `inventory.proto` sets `java_package` to `org.suiren.proto.v1`; JaCoCo filters class-file paths, so the corresponding pattern is `org/suiren/proto/v1/**`. Keep handwritten application and domain classes included. If you later change the generated package, revisit the pattern instead of excluding a broader area just to make the check pass.

Replace only the existing `jacoco-maven-plugin` element in your starter's `pom.xml` with the following complete plugin configuration. Keep the existing `jacoco.plugin.version` property and all other plugins. The shared `configuration` applies the same exclusion to `report` and `check`; `prepare-agent` continues to attach the coverage agent before tests. `BUNDLE` means this rule measures the included classes together within this one module. The `INSTRUCTION` / `COVEREDRATIO` limit is a fraction between zero and one, not a percent integer.

```{.xml .keep-together}
<plugin>
    <groupId>org.jacoco</groupId>
    <artifactId>jacoco-maven-plugin</artifactId>
    <version>${jacoco.plugin.version}</version>
    <configuration>
        <excludes>
            <exclude>org/suiren/proto/v1/**</exclude>
        </excludes>
    </configuration>
    <executions>
        <execution>
            <id>prepare-agent</id>
            <goals>
                <goal>prepare-agent</goal>
            </goals>
        </execution>
        <execution>
            <id>report</id>
            <phase>verify</phase>
            <goals>
                <goal>report</goal>
            </goals>
        </execution>
        <execution>
            <id>check</id>
            <phase>verify</phase>
            <goals>
                <goal>check</goal>
            </goals>
            <configuration>
                <rules>
                    <rule>
                        <element>BUNDLE</element>
                        <limits>
                            <limit>
                                <counter>INSTRUCTION</counter>
                                <value>COVEREDRATIO</value>
                                <minimum>${coverage.instruction.minimum}</minimum>
                            </limit>
                        </limits>
                    </rule>
                </rules>
            </configuration>
        </execution>
    </executions>
</plugin>
```

Add `<coverage.instruction.minimum>0.00</coverage.instruction.minimum>` to the existing top-level `<properties>` temporarily. Run `mvn -B -fae clean verify` again and inspect the new report: the generated package should be absent, while handwritten classes remain visible. Review uncovered behavior and add meaningful assertions before choosing a lasting threshold. Set the property to a decimal no higher than the measured, well-tested instruction ratio; for example, if the report shows 84%, `0.84` is a possible starting point, not a universal target. If rounding the displayed percentage obscures the exact value, choose a slightly lower decimal and confirm it with `verify`. Record the measured ratio, chosen threshold, and any consciously deferred cases. A temporary zero establishes the measurement scope; it is not the finished gate.

The threshold is a floor for future changes, not permission to stop testing once the number passes. A new class or branch can reduce the bundle's ratio; review its report and add tests for its behavior during the same exercise. Do not remove assertions, skip tests, lower the established floor, or exclude handwritten code just to recover a green build. An intentional change to the threshold or measurement scope needs review and an explanation. Chapter 11 revisits branch and class counters, per-module checks, and why none substitutes for human judgment.

### Recap

- Buffer acceptance and TCP acknowledgement do not establish that business code ran.
- A deadline describes the caller's wait budget, not the server's final state.
- The three starter tests distinguish two successful replies from an unreachable-server status.
- Translate transport and protobuf observations once, at the client adapter boundary.
- Add meaningful tests and establish a measured JaCoCo floor before starting later exercises.

### Check Your Intuition
*(Answers and reasoning appear in Appendix B.)*

1. If a client hits `DEADLINE_EXCEEDED`, can you assume the server never received the request? Explain using buffers and the three failure windows.
2. Why does a TCP ACK not guarantee that a gRPC call completed?
3. Which principle is violated when business code catches `StatusRuntimeException` directly?
4. Which failure information does `LookupOutcome.Unavailable` preserve that `null` loses, and what must a caller still do with it?
5. For each starter contract test, state whether the adapter receives a reply or a gRPC status and which `LookupOutcome` it must return. Which test does not assert an exact status code?
6. A browser-facing public catalog needs ordinary lookups, while internal inventory services need bidirectional exchanges. Which interface would you consider for each boundary, and what costs and reliability policies remain?

### Further Reading & References
* Fielding, R. T. (2000). *Architectural Styles and the Design of Network-based Software Architectures*, Chapter 5. <https://roy.gbiv.com/pubs/dissertation/rest_arch_style.htm>
* Gamma, E., Helm, R., Johnson, R., & Vlissides, J. (1994). *Design Patterns: Elements of Reusable Object-Oriented Software*. Addison-Wesley.
* gRPC Authors. (n.d.). *Core concepts, architecture and lifecycle*. <https://grpc.io/docs/what-is-grpc/core-concepts/>
* gRPC Authors. (n.d.). *gRPC-Web basics*. <https://grpc.io/docs/platforms/web/basics/>
* gRPC Authors. (n.d.). *Deadlines*. <https://grpc.io/docs/guides/deadlines/>
* gRPC Authors. (n.d.). *gRPC over HTTP/2*. <https://github.com/grpc/grpc/blob/master/doc/PROTOCOL-HTTP2.md>
* gRPC Authors. (n.d.). *Performance Best Practices*. <https://grpc.io/docs/guides/performance/>
* IETF. (2022). *RFC 9110: HTTP Semantics*. <https://www.rfc-editor.org/rfc/rfc9110.html>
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

## Applied Exercise: Establish and Challenge Your Coverage Floor

Complete the lookup adapter first, leave the three contract tests unchanged, and add separate tests for the input policies and other uncovered behaviors you can meaningfully assert. Apply the JaCoCo configuration above, inspect the handwritten-only report, and set a nonzero floor informed by your measured result. Save the original selected value before testing the gate.

Demonstrate that the check can fail without weakening any test. If the measured instruction ratio is below 100%, temporarily set `coverage.instruction.minimum` to a valid decimal above the actual ratio, up to `1.00`. Run `mvn -B -fae clean verify`: confirm tests and PMD passed and the build failed specifically at the JaCoCo check. Restore the selected floor and rerun the same command successfully. If the actual ratio is already 100%, do the demonstration in a disposable copy of your completed starter instead: add a temporary, untested handwritten production class in an included package, set its copy's floor to `1.00`, and verify that the JaCoCo check fails. Discard the copy; do not add the probe to your working starter. Record the failed check and the final passing result, and keep the original floor active as you add code and tests in subsequent chapters.

## Verification Gate
On a fresh checkout, the test phase is expected to fail because `lookupStock` throws `UnsupportedOperationException`. After implementing the adapter and the exercise's gate, run `mvn -B -fae clean verify`: confirm all three unchanged contract tests and your additional tests pass, PMD reports zero violations, and the JaCoCo `check` meets your recorded nonzero instruction floor. Verify that the report excludes generated Protobuf classes, not handwritten classes. Keep the check active in later exercises.
