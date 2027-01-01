# Part I Foundations: The Network Is Not a Method Call

*Part I: From Procedural Java to Wire Contracts*

::: lecture
## Learning Objectives

By the end of this foundations chapter, you should be able to:

- distinguish a same-process method call from a remote procedure call (RPC);
- explain why a successful socket write or TCP acknowledgement is not proof of application completion;
- trace a request through serialization, transport buffers, server execution, and reply handling;
- explain why wire messages and domain values should have separate types and owners; and
- describe how the deliberately incomplete `suiren-starter` sequence relates to, but does not already contain, the later workshop architecture.

## A Local Call Has Stronger Assumptions

Consider `available = inventory.lookup("SKU-42")`. In an ordinary Java call, the caller and callee execute in the same process. The caller passes a reference or value through the JVM calling convention, the callee runs on a thread, and the result returns through the call stack. Both sides see the same process memory and machine clock. If the callee throws, that exception unwinds the same call stack. The caller does not need to guess whether a return value was produced but lost in transit.

This does not make local methods automatically correct: they can block, violate invariants, or throw. It does mean that a method's control flow is comparatively direct. A synchronous method returns or throws to the caller that invoked it. If two objects share a mutable reference, their memory changes are visible according to Java's concurrency rules, not copied through a network protocol.

An RPC looks similar in source code but has a different execution path. A client creates a request value, serializes it, and asks a transport to send bytes. Those bytes may wait in user-space queues, HTTP/2 flow-control windows, a socket send buffer, network devices, and the server's receive buffer before application code sees them. The server decodes a message, invokes a handler, and independently serializes a response. Each handoff can be delayed or fail.

![Figure P1.1: A local method call shares a process stack; an RPC crosses serialization, HTTP/2, TCP, and operating-system buffers.](../figures/part1-foundations-call-boundary.png)

## Worked Scenario: One Stock Lookup

Suppose a client asks for `SKU-42`, and the server currently stores seven units. In the starter, `UnaryLookupContractTest.returnsFoundWhenSkuExists` constructs an in-process server with that value and expects `LookupOutcome.Found("SKU-42", 7)`. The in-process transport makes the test deterministic; it still exercises the generated gRPC stub and server contract, but it does not simulate a real network, packet loss, or a remote operating system.

First reason about the observation without committing to a transport implementation. If the server answers that the item exists with seven units, the adapter can return `Found`. If no answer arrives, the caller cannot conclude that the item was absent. Even a received answer is a snapshot of what the server reported at that time, not a promise that stock remains unchanged afterward.

On a real HTTP/2-over-TCP connection, the adapter constructs `LookupStockRequest(sku="SKU-42")`; Protobuf encodes its fields, and gRPC carries the message on an HTTP/2 stream. TCP transports an ordered byte stream. An acknowledgement at that layer only confirms transport-level receipt of bytes; it does not say that the server handler ran or that inventory state was read. The server maps the request to its lookup behavior, constructs a reply with `found=true` and `available_quantity=7`, then sends the reply in the other direction. Only after the client receives and decodes that reply can its adapter return `Found`. The in-process test above exercises the mapping without this real TCP path.

Now compare the missing-SKU test. The server is reachable and returns a normal reply with `found=false`; the adapter returns `NotFound`. In the third contract test, no in-process server is listening under the generated name. The adapter observes a gRPC status and returns `Unavailable`. These are three distinct observations: a successful reply describing present data, a successful reply describing absent data, and a transport/status failure. Collapsing them into `null` would discard information the caller needs.

The same trace explains deadline ambiguity. If a two-second client deadline expires, the server may never have received the request, may still be executing it, or may already have completed while the reply is delayed. The client sees the same `DEADLINE_EXCEEDED` status in each window. A deadline limits how long the client waits; cancellation is communicated to the server, but application code must cooperate with cancellation to stop work. A deadline therefore bounds waiting, not the certainty of what the remote process did.

This foundation asks which observation the caller has and which conclusion it can justify. [Chapter 1](070-chapter-01.md) takes the next step: trace actual framing and adapter decisions, compare those decisions with each contract test, and implement the boundary without treating the in-process test as network evidence.

## Data Boundaries and Types

An RPC request is a wire contract, not the domain model. The `.proto` schema defines field numbers and wire representations; generated Java classes are implementation types for that contract. A domain command expresses business intent, and a domain outcome expresses a business result. The adapter translates between these vocabularies at the boundary. The mapping has a cost—more types and explicit code—but it prevents a schema rename or transport status from spreading through every domain rule.

The starter already demonstrates this separation: `org.suiren.proto.v1` is generated from the schema, `org.suiren.domain.LookupOutcome` is a sealed Java type, and `org.suiren.client.GrpcInventoryClient` is the adapter seam. The domain package does not need imports from gRPC or Protobuf. The records nested in `LookupOutcome` carry results; because their components are `String` and primitive `int`, those particular values are immutable. Records are only shallowly immutable in general—a record that stores a mutable list still exposes a mutable component unless it defensively copies it.

Types also make failure states visible. `Found`, `NotFound`, and `Unavailable` are not interchangeable strings. An exhaustive switch expression over the sealed outcome hierarchy can ask the compiler to check that each permitted variant is handled. A caller using `if` statements, a `default` branch, or ignoring the value is not automatically forced to make a meaningful decision; type design helps, but does not replace review or tests.

## Trade-Offs and Limits

Remote calls add latency, independent clocks, partial failure, serialization, and resource limits. A synchronous stub is easy to understand and fits the starter's three contract tests, but it occupies a calling thread while waiting. A long-lived channel amortizes connection setup, while a deadline prevents an unbounded wait. Neither choice makes a remote call equivalent to a local method or proves that a timed-out operation had no effect.

An in-process test is excellent for checking adapter mappings and service contracts without binding a port. It cannot establish behavior under real DNS, TLS, kernel buffering, network partitions, or host termination. Those need separate integration and operational tests later in the book. The foundations here are a reasoning model, not a claim that one test environment proves every transport property.

## The Starter Learning Path

The public `suiren-starter` repository is one small Maven module. Its `GrpcInventoryClient.lookupStock` method is intentionally unimplemented, and its unchanged contract test has three cases. On a fresh checkout, the test phase is expected to report `UnsupportedOperationException`; that is the red starting state, not a passing quality gate. Implement Chapter 1 before expecting those tests to pass. The fresh starter's PMD check is configured to fail on violations, while JaCoCo generates a report without a numeric threshold. In Chapter 1, you add a measured coverage floor to your working copy and keep it active as the code grows.

Chapters 1–3 remain prescriptive: they teach the existing lookup adapter, then propose a reservation schema and domain model as exercises. The later chapters describe incremental architecture that the starter does not already contain. They do not silently add Spring Boot, persistence, a registry, shard modules, or the workshop's transport implementations. The capstone will explain the migration path and distinguish demonstrated code from proposed exercise work.

## Recap

- Local calls share one process and call stack; RPCs cross independently buffered layers.
- Transport receipt, server execution, and client observation are separate events.
- A timeout cannot tell the client whether a request was applied.
- Wire DTOs, domain commands, and domain outcomes serve different boundaries.
- Use each test to establish only the behavior it actually exercises.

## Check Your Intuition
*(Answers and reasoning appear in Appendix B.)*

1. What does a TCP acknowledgement establish, and what does it leave unknown about the inventory handler?
2. Why can a deadline expire after a reservation has already been applied?
3. Which properties does the in-process starter test verify, and which real-network properties does it not verify?

## Applied Exercise: Trace Before Coding

For each of the starter's three lookup tests, record the input, the kind of observation available to the adapter (reply or gRPC status), and the required domain outcome. Then draw the request and response path from the client method to the server handler and back. Mark the point at which the client deadline starts and write one sentence about what the client cannot infer when it expires.

## Applied Exercise: Classify the Boundary Values

Place each item in one column—wire message, domain command, domain outcome, or transport observation—and name the component that should translate it: `LookupStockRequest`, `ReserveStockRequest`, `ReserveCommand`, `ReservationOutcome.InsufficientStock`, `LookupOutcome.Unavailable`, and `DEADLINE_EXCEEDED`. For each item, state one layer that should not depend on it. Then explain why `ReserveCommand` may be a useful domain value even though the starter does not yet define a reservation service.

## Applied Exercise: Compare Two Deadline Traces

Trace these cases separately: a request that never reaches the server, and a reservation that commits before the response is delayed beyond the client's deadline. For each, record what the client observes, what the server may have done, and whether a blind retry is safe. Mark the additional contract (such as an idempotency key and replayed outcome) needed before the write can be retried safely. Do not claim that TCP ordering answers the business question.

## Verification Note

On a fresh starter checkout, confirm that the failing `UnsupportedOperationException` occurs in the unchanged contract tests. Do not edit the tests or describe the initial red build as a successful verification gate.
:::