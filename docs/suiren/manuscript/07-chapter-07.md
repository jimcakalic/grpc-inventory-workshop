# Chapter 7: Explicit Lifecycle and Graceful Shutdown

*Part III: Distributed Coordination, Streaming & Backpressure*

::: lecture
## Lecture Notes: Startup Order, Shutdown Order, and `SmartLifecycle`

Starting a distributed Java service is not just calling `main()`. A server opens listening ports, registers with a discovery service, starts background threads, and serves live client requests. Shutting it down abruptly with `kill -9` drops in-flight reservations, leaves stale registry entries pointing at a dead port, and forces clients to time out.

### Distilled Flint: Graceful Shutdown Basics

1. **Startup order (dependencies first):** Open storage -> start the gRPC server listening on a port -> register with the service registry -> advertise readiness.
2. **Shutdown order (reverse of startup):** Deregister from the registry -> stop accepting new calls -> wait briefly for in-flight calls to finish -> shut down the gRPC server and channels -> flush final snapshots.
3. **Spring `SmartLifecycle`:** Spring Boot's explicit hook for components that start and stop in deterministic `phase` order without fragile `@PostConstruct` / `@PreDestroy` guesswork.

### The Object-Oriented Core: Patterns, Principles, and Consequences

* **Single Responsibility Principle (SRP):** Lifecycle orchestration lives in explicit `@Configuration` and `SmartLifecycle` beans, not hidden inside static singletons or domain objects.
* **Explicit Over Magic:** Avoid hidden reflection or implicit startup side effects in constructors. Constructing an object should be fast and cheap; starting sockets belongs in `start()`.
* **Resource Acquisition Is Managed:** Every resource opened in `start()` has a deterministic, idempotent cleanup path in `stop()`.

### Design Heuristic to Remember

> Construct objects without side effects, start them from the bottom up (storage before sockets before registry), and stop them in exact reverse order.

### Failure Modes in the Wild

| Mistake | Named Principle or Smell Violated | What Happens in Production | Better Discipline |
| :--- | :--- | :--- | :--- |
| Registering before the gRPC port is bound | Startup race | Clients route traffic to a port that refuses connections | Start gRPC server in an earlier `phase` than registration |
| Opening sockets inside a constructor | Side-effecting constructor | Unit tests hang or bind conflicting ports | Move I/O startup into `SmartLifecycle.start()` |
| Stopping channel without awaiting termination | Abrupt shutdown | In-flight requests fail mid-commit | Call `shutdown()` then `awaitTermination(...)` |

### Architecture Seam Sketch


![Figure 7.1: SmartLifecycle bottom-up startup and exact reverse-order graceful shutdown.](../figures/ch07-smart-lifecycle.svg)
```text
Start:   [1. Storage] ---> [2. gRPC Server] ---> [3. Registry Heartbeat]
Stop:    [3. Deregister] ---> [2. Drain & Close Server] ---> [1. Flush Storage]
```

### Distilled Mechanics: Why `stop()` Must Be Idempotent

During shutdown, more than one path can invoke cleanup: Spring's `SmartLifecycle`, a `try-with-resources` block in tests, or an error handler during partial startup. Without a guard, closing a server or channel twice can throw unexpected exceptions or corrupt teardown ordering.

![Figure 7.2: Idempotent shutdown guarded by AtomicBoolean.](../figures/ch07-idempotent-stop.svg)

Guarding `stop()` with `AtomicBoolean.compareAndSet(true, false)` guarantees that **only the first caller** executes deregistration, `awaitTermination(...)`, and final snapshot flushing; any subsequent call returns safely as a no-op.

### Check Your Intuition
*(Answers and reasoning appear in Appendix B.)*
1. Why should a server deregister from the registry *before* closing its gRPC listening socket?
2. What makes a constructor that starts background threads hard to unit-test?
3. Why does `stop()` need to be safe even if called twice?

### Further Reading & References
* Spring Framework Authors. (n.d.). *Lifecycle Callbacks (`SmartLifecycle`)*. <https://docs.spring.io/spring-framework/reference/core/beans/factory-nature.html#beans-factory-lifecycle-processor>
* gRPC Authors. (n.d.). *Graceful Shutdown in gRPC*. <https://grpc.io/docs/guides/performance/>
:::

## Cleanroom Brief
Wire server and client resources using explicit `@Configuration` and `SmartLifecycle` phases so startup and shutdown are deterministic and leak-free.

## Invariants
- Servers bind and listen before registering availability.
- Shutdown drains in-flight calls and leaves zero dangling channels or non-daemon threads.

## Portable Prompt Contract
```text
Task: Wire gRPC server, channel, and lifecycle hooks using explicit `@Configuration` and `SmartLifecycle` phases.

Invariants:
- Servers bind and listen before registering availability.
- Shutdown drains in-flight calls and leaves zero dangling channels or non-daemon threads.

Constraints:
- Java 21, Spring Boot 4.2.1, explicit @Configuration / SmartLifecycle wiring.
- Immutable record mementos, sealed outcomes, "Ask, Don't Tell".
- Zero Lombok, zero reflection, zero *Utils/*Helper/*Common classes.
- Do not modify grading tests to make them pass.

Verification:
- Run `mvn -B -fae clean verify` and report test, PMD, and JaCoCo status.
```

## Prompt Clinic (Common Trap)
LLMs often spawn raw `Thread` instances inside constructors or rely on `Runtime.getRuntime().addShutdownHook` instead of Spring's `SmartLifecycle`.

## Tiered Hints
1. Implement `SmartLifecycle` with explicit `getPhase()` values documenting ordering.
2. Guard `start()` and `stop()` with an `AtomicBoolean` so repeated calls are harmless.
3. Verify shutdown waits briefly via `awaitTermination` before forcing `shutdownNow()`.

## Verification Gate
Run `mvn -B -fae clean verify` and confirm all tests pass, PMD reports zero violations, and JaCoCo meets the repository thresholds.
