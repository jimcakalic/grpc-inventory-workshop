# Chapter 9: Bidirectional Streaming and Backpressure

*Part III: Distributed Coordination, Streaming & Backpressure*

::: lecture
## Lecture Notes: Streams, Flow Control, and Not Drowning a Slow Consumer

Unary RPCs send one request and receive one reply. When a service needs to push a continuous sequence of stock updates—or process a live feed of orders—opening thousands of unary calls wastes overhead. gRPC **bidirectional streaming** lets both client and server send an open sequence of messages over one HTTP/2 stream.

The hidden danger of streaming is **unbounded buffering**. If a fast producer emits 50,000 events per second and a slow consumer can only process 5,000, the unmatched 45,000 events per second pile up in memory until the JVM crashes with `OutOfMemoryError`. **Backpressure** is the mechanism that lets a slow consumer signal a fast producer to pause or slow down.

### Distilled Flint: gRPC Streaming and Flow Control

1. **`StreamObserver<T>`:** gRPC's callback interface with three methods: `onNext(T)` (a message arrived), `onError(Throwable)` (stream failed), and `onCompleted()` (stream ended cleanly).
2. **Manual flow control:** By default, gRPC delivers messages as fast as it reads them. Calling `disableAutoInboundFlowControl()` on a `CallStreamObserver` and requesting explicit batches with `request(n)` puts the consumer in charge of pace.
3. **Stream cancellation:** Either side can stop early if the work is no longer needed; cleanup must release observers and buffers cleanly.

### The Object-Oriented Core: Patterns, Principles, and Consequences

* **Observer Pattern (Gamma et al., 1994):** `StreamObserver` is a direct realization of the Observer pattern—decoupling event production from event handling.
* **Bounded Resources Principle:** Every queue or buffer between a producer and consumer must have a finite capacity or explicit demand signal. Unbounded queues turn temporary slowdowns into fatal crashes.
* **Single Responsibility Principle (SRP):** Separate stream lifecycle management (opening, flow control, cancellation) from processing each individual domain event.

### Design Heuristic to Remember

> A stream without backpressure is just a delayed `OutOfMemoryError`. Always bound the demand between a fast producer and a slow consumer.

### Failure Modes in the Wild

| Mistake | Named Principle or Smell Violated | What Happens in Production | Better Discipline |
| :--- | :--- | :--- | :--- |
| Calling `onNext` from multiple threads simultaneously | gRPC `StreamObserver` contract | Stream corruption or protocol errors | Serialize `onNext` calls on a single owner |
| Buffering events in an unbounded `LinkedBlockingQueue` | Bounded resources | Heap fills up and crashes the JVM | Enforce explicit capacity or `request(n)` flow control |
| Ignoring `onError` / `onCompleted` | Lifecycle hygiene | Leaked listeners and hanging futures | Always terminate pending state on terminal signals |

### Architecture Seam Sketch


![Figure 9.1: Bounded bidirectional streaming with explicit consumer request(n) backpressure.](../figures/ch09-backpressure-stream.svg)
```text
[ Producer ] ---onNext(event)---> [ Stream Boundary ] ---request(n)---> [ Slow Consumer ]
                (bounded)           enforces pace          signals ready
```

### Distilled Mechanics: Credit-Based Flow Control (`request(n)`)

In standard push-based streaming, the producer dictates the pace and can flood a slow consumer until heap memory runs out (`OutOfMemoryError`). Manual gRPC flow control reverses control using **credits**: the consumer signals `request(n)` to grant permission for at most `n` messages.

![Figure 9.2: Credit-based flow control with request(n).](../figures/ch09-credit-flow-control.svg)

Because gRPC requires `StreamObserver.onNext` to be called sequentially (never concurrently from two threads), pairing a single serialized emitter with explicit `request(n)` demand bounds memory even under heavy load.

### Check Your Intuition
*(Answers and reasoning appear in Appendix B.)*
1. Why is `onNext()` on a gRPC `StreamObserver` *not* safe to call concurrently from two threads?
2. What happens to memory usage when a fast producer ignores a slow consumer?
3. How does `request(n)` reverse control compared to pushing blindly?

### Further Reading & References
* Gamma, E., Helm, R., Johnson, R., & Vlissides, J. (1994). *Design Patterns: Elements of Reusable Object-Oriented Software*. Addison-Wesley. (Observer.)
* gRPC Authors. (n.d.). *Flow Control in gRPC*. <https://grpc.io/docs/guides/flow-control/>
:::

## Cleanroom Brief
Implement a bidirectional streaming feed with bounded buffering and clean terminal handling (`onError` / `onCompleted`).

## Invariants
- Never call `StreamObserver.onNext` concurrently from multiple threads.
- A slow consumer never causes unbounded heap growth.

## Portable Prompt Contract
```text
Task: Implement a bounded bidirectional streaming boundary with explicit demand/backpressure handling.

Invariants:
- Never call `StreamObserver.onNext` concurrently from multiple threads.
- A slow consumer never causes unbounded heap growth.

Constraints:
- Java 21, Spring Boot 4.2.1, explicit @Configuration / SmartLifecycle wiring.
- Immutable record mementos, sealed outcomes, "Ask, Don't Tell".
- Zero Lombok, zero reflection, zero *Utils/*Helper/*Common classes.
- Do not modify grading tests to make them pass.

Verification:
- Run `mvn -B -fae clean verify` and report test, PMD, and JaCoCo status.
```

## Prompt Clinic (Common Trap)
LLMs often store incoming stream messages in an unbounded `ArrayList` or `LinkedBlockingQueue` without checking capacity.

## Tiered Hints
1. Guard `onNext` / `onCompleted` / `onError` with a single-threaded or synchronized emitter.
2. Test backpressure using a slow test consumer and assert bounded in-flight count.
3. Ensure cancellation cleans up observer references.

## Verification Gate
Run `mvn -B -fae clean verify` and confirm all tests pass, PMD reports zero violations, and JaCoCo meets the repository thresholds.
