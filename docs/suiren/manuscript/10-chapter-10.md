# Chapter 10: Observability: Logs, Metrics, and Trace Context

*Part IV: Observability, Quality Gates & Capstone Synthesis*

::: lecture
## Lecture Notes: Seeing Inside a Distributed System Without a Debugger

In a single-process Java program, you can set a breakpoint in your IDE and inspect every variable. In a distributed system, a single user request might cross a client, a registry, and two shards across separate machines. When something slows down or fails, you cannot pause the whole fleet in a debugger. Instead, you rely on **observability**—the ability to understand internal state from the outside using three pillars:

### Distilled Flint: The Three Pillars of Observability

1. **Structured logs:** Machine-readable log lines carrying key fields (`correlationId`, `sku`, `shardId`, `outcome`) rather than vague free-text messages.
2. **Metrics:** Low-cost numeric counters and timers (request count, error rate, p95/p99 latency) aggregated over time to spot trends and trigger alerts.
3. **Trace / correlation context:** A unique ID propagated across gRPC metadata headers so you can stitch together every log line belonging to one request across services.

### The Object-Oriented Core: Patterns, Principles, and Consequences

* **Interceptor / Decorator Pattern (Gamma et al., 1994):** Use gRPC `ClientInterceptor` and `ServerInterceptor` to capture timing, correlation IDs, and status codes automatically around every RPC—without cluttering business methods with logging code.
* **Cross-Cutting Concerns & SRP:** Logging and metrics are cross-cutting concerns. Mixing `log.info(...)` into every domain loop lowers readability and violates SRP.
* **Low-Cardinality Discipline:** Never put high-cardinality values (like unique `idempotency_key` UUIDs) into metric tag names; put them in structured logs instead so metrics memory does not explode.

### Design Heuristic to Remember

> Propagate correlation IDs at the transport seam with interceptors, emit structured facts instead of vague prose, and keep unique IDs in logs rather than metric labels.

### Failure Modes in the Wild

| Mistake | Named Principle or Smell Violated | What Happens in Production | Better Discipline |
| :--- | :--- | :--- | :--- |
| Copy-pasting timing/logging in every RPC method | **SRP** / Duplicated code | Logs diverge and miss new endpoints | Use a gRPC **Interceptor** (**Decorator**) |
| Dropping correlation ID at the network hop | Broken observability | Cannot trace a failed request across services | Forward ID in gRPC `Metadata` headers |
| Using `idempotency_key` as a metric tag | Cardinality explosion | Metrics backend runs out of memory | Keep unique IDs in structured logs only |

### Architecture Seam Sketch


![Figure 10.1: Correlation ID propagation via gRPC ClientInterceptor and ServerInterceptor.](../figures/ch10-observability-interceptor.svg)
```text
[ Client ] --(Metadata: x-correlation-id)--> [ ServerInterceptor ] ---> [ Service ]
                                               times call & logs          pure business logic
```

### Distilled Mechanics: Metric Cardinality vs. Structured Logs

Metrics systems store one time series in memory for **every unique combination of label values**. Placing a unique `idempotency_key` UUID into a metric tag creates a brand-new time series for every single request (**cardinality explosion**), eventually exhausting metrics memory.

![Figure 10.2: Metric cardinality explosion vs. bounded labels.](../figures/ch10-metric-cardinality.svg)

Keep metric tags strictly **low-cardinality** (such as `outcome` and `shardId`), and write unique identifiers (`correlationId`, `idempotency_key`) into **structured logs** for single-request tracing.

### Check Your Intuition
*(Answers and reasoning appear in Appendix B.)*
1. Why is a gRPC `ServerInterceptor` a better place for request timing than putting `System.nanoTime()` inside every service method?
2. What is the difference between a metric and a structured log line when debugging a single failed reservation?
3. Why should unique UUIDs stay out of metric labels?

### Further Reading & References
* Gamma, E., Helm, R., Johnson, R., & Vlissides, J. (1994). *Design Patterns: Elements of Reusable Object-Oriented Software*. Addison-Wesley. (Decorator.)
* gRPC Authors. (n.d.). *Interceptors and Metadata*. <https://grpc.io/docs/guides/metadata/>
:::

## Cleanroom Brief
Propagate correlation IDs across gRPC metadata headers and record structured call outcomes using interceptors without polluting domain logic.

## Invariants
- Every remote call carries or generates a correlation ID visible on both client and server logs.
- Domain classes remain free of gRPC `Metadata` or logging framework dependencies.

## Portable Prompt Contract
```text
Task: Add client and server gRPC interceptors to propagate correlation IDs and log structured outcomes.

Invariants:
- Every remote call carries or generates a correlation ID visible on both client and server logs.
- Domain classes remain free of gRPC `Metadata` or logging framework dependencies.

Constraints:
- Java 21, Spring Boot 4.2.1, explicit @Configuration / SmartLifecycle wiring.
- Immutable record mementos, sealed outcomes, "Ask, Don't Tell".
- Zero Lombok, zero reflection, zero *Utils/*Helper/*Common classes.
- Do not modify grading tests to make them pass.

Verification:
- Run `mvn -B -fae clean verify` and report test, PMD, and JaCoCo status.
```

## Prompt Clinic (Common Trap)
LLMs often log entire request payloads or put `idempotency_key` directly into Micrometer tags.

## Tiered Hints
1. Define a typed `Metadata.Key<String>` constant in the transport module.
2. Wrap `ServerCall.Listener` or `ForwardingClientCall` cleanly to record status on completion.
3. Verify zero `io.grpc.Metadata` imports leak into the domain module.

## Verification Gate
Run `mvn -B -fae clean verify` and confirm all tests pass, PMD reports zero violations, and JaCoCo meets the repository thresholds.
