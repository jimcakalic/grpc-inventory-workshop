# Part IV Foundations: Evidence, Operations, and Limits

*Part IV: Observability, Quality Gates & Capstone Synthesis*

::: lecture
## Learning Objectives

By the end of this foundations chapter, you should be able to:

- distinguish request correlation from distributed tracing and explain callback-scoped MDC restoration;
- identify the exact meter names, finite tags, and cardinality policy used by the workshop;
- state what an assertion, PMD, and JaCoCo each establish—and what none of them proves; and
- plan a staged move from the one-module starter to a reactor without claiming the target modules or tests already exist in the starter.

## Observability Is Evidence From Several Scopes

A log, metric, trace, and test answer different questions. A structured log can record the details of one failed reservation. A counter or timer aggregates behavior over many requests. A distributed trace links timed spans across services and transports. A test exercises an explicit scenario with known inputs and assertions. No one signal replaces the others.

The workshop's generic transport interceptors propagate `correlation-id`, W3C `traceparent`, and `tracestate` metadata. The server interceptor validates or creates context, binds `correlationId` and `traceparent` in SLF4J MDC around each callback, and restores the callback thread's complete prior MDC map in a `finally`-backed scope. The client interceptor independently honors valid caller-supplied correlation and trace values, inherits missing values from gRPC `Context` or MDC, and creates a fallback when no safe value exists. Invalid external values do not fail the RPC.

![Figure P4.1: Correlation context travels through gRPC metadata and callback-scoped MDC while metrics retain only bounded dimensions.](../figures/part4-foundations-evidence.svg)

### Worked Scenario: One Reservation and Three Evidence Streams

The client sends a reservation frame with a correlation ID. The client interceptor adds or validates `correlation-id`, `traceparent`, and associated `tracestate`. On the server, the interceptor extracts or creates the context and binds its MDC keys for the callback. The inventory service can emit a structured log containing the correlation ID, SKU, shard, and result. The correlation ID is useful to find that event; it is not a metric tag.

The transport recorder produces call counts, status outcomes, durations, message counts, active-call and active-stream gauges, and a client frame-timeout counter. These series use fixed labels such as `side`, bounded `method`, `status`, and message `direction`. The inventory server adds per-logical-instance request, retry, stream, duration, and selected failure counters. The application exposes Prometheus-format meters through `/actuator/prometheus` when its management endpoint is enabled.

This context propagation does not create OpenTelemetry spans. The transport carries a valid W3C `traceparent` and bounded `tracestate` without a tracing SDK, exporter, parent-child span creation, sampling decision, or trace backend. Correlation is a searchable request label; a trace is a timed causal graph. A system can propagate trace headers without producing a distributed trace, and a correlation ID by itself is not W3C tracing.

### Low-Cardinality Metrics in the Current Transport

The reusable transport limits distinct method labels to 100 by default; later method values map to the shared `__overflow__` series. Its meter IDs use the Micrometer names below. Status values are the finite gRPC status-code set, and message direction is `request` or `response`.

| Meter ID | Type | Bounded tags | Meaning |
| :--- | :--- | :--- | :--- |
| `grpc.transport.rpc.calls` | Counter | `side`, `method` | Started client or server calls |
| `grpc.transport.rpc.active` | Gauge | `side`, `method` | Calls not yet terminal |
| `grpc.transport.streams.active` | Gauge | `side`, `method` | Streaming calls not yet terminal |
| `grpc.transport.rpc.messages` | Counter | `side`, `method`, `direction` | Request and response messages observed |
| `grpc.transport.rpc.outcomes` | Counter | `side`, `method`, `status` | Terminal status outcomes |
| `grpc.transport.rpc.duration` | Timer | `side`, `method`, `status` | Started-call duration through terminal callback |
| `grpc.transport.frames.active` | Gauge | `side=client` | Correlated frames still pending in the client map |
| `grpc.transport.frames.timeouts` | Counter | `side=client` | Per-frame deadlines that won completion |

Inventory-specific meter IDs include `workshop.inventory.grpc.requests` (`pod`, `rpc`), `workshop.inventory.grpc.rpc.duration` (`pod`, `rpc`, `status`), `workshop.inventory.grpc.active.streams` (`pod`), `workshop.inventory.grpc.retries` (`pod`), and `workshop.inventory.grpc.failures` (`pod`, `status`). The latter increments only for `ABORTED` and `UNAVAILABLE`, with the multiplexed frame layer owning nested failure accounting so one failed command frame counts once.

The inventory meter's `pod` tag is currently populated from `ShardIdentity.instanceId`, whose default value is `inventory-<shardId>`. It is therefore a stable logical shard identity, not a unique Kubernetes pod name when replicas overlap. Interpret its distribution at that scope. If operators need actual per-pod attribution, inject a unique pod identity and adjust the bounded tag design; do not assume the tag name alone makes it unique.

Never add `correlationId`, `traceparent`, `tracestate`, SKU, order key, or idempotency key as metric labels. Those values have unbounded or user-controlled variation. Keep them in protected, structured logs with appropriate retention and access controls. Low cardinality bounds series growth, but does not make log payloads automatically safe or free of sensitive data.

### Evidence Gates: Questions Each Can Answer

The public starter's `org.suiren:suiren-starter:1.0.0-SNAPSHOT` is one Maven module. Its original POM configures PMD with `failOnViolation=true` and binds JaCoCo's `report` goal at `verify`, but has no JaCoCo `check` threshold. On a fresh checkout, the unchanged `UnaryLookupContractTest` cases fail with `UnsupportedOperationException` from the intentionally incomplete Chapter 1 adapter, so later verification goals do not establish a green baseline. Chapter 1 has you implement the adapter, add tests, and establish a measured instruction-coverage floor in your working copy. The original three tests still establish only their in-process lookup mappings.

The workshop reactor has a different quality configuration. The root build enables PMD `check` during `verify` with `failOnViolation=true`, uses a project ruleset, and excludes generated Protobuf sources. JaCoCo runs per module with `BUNDLE` thresholds of 100% covered classes and at least 95% instruction and branch coverage; generated Protobuf packages are excluded. The build is stricter, but its results answer only the configured rule and execution questions.

| Evidence | Can establish | Cannot establish by itself |
| :--- | :--- | :--- |
| Contract/unit test | An asserted behavior for selected inputs and schedules | All possible inputs, production topology, or every thread interleaving |
| PMD `check` | The configured static rules reported no violations in analyzed source | Domain correctness, runtime safety, or rules the ruleset does not contain |
| JaCoCo report/check | Which classes, instructions, and branches executed and whether configured ratios passed | That assertions were meaningful or that a tested path had the right result |
| Live/container drill | Observed behavior in one environment and topology | Universal durability, cross-host failover, or untested network conditions |

JaCoCo's class counter marks a class covered when some instrumented code in it executed; that does not mean every method or invariant was tested. High instruction coverage with weak assertions can still miss a wrong stock balance. A clean static report means the selected rules ran, not that every architectural rule is statically enforceable. Use outcome assertions, negative cases, migration tests, and operational drills to answer different questions.

### A Staged Migration, Not a Prebuilt Starter Reactor

Keep the starter red until the Chapter 1 contract is implemented. Then extend the single module through the prescribed examples while preserving its tests. Extract modules only after the learner has named each boundary: generated contracts, reusable transport, workshop discovery/routing glue, registry service, inventory state owner, and browser client. For each move, first make one module compile with an explicit dependency direction, then run that module's tests before proceeding. The final chapter will give the detailed mapping and call out package and coordinate changes between the two repositories.

The existing workshop is an architectural reference, not a hidden set of starter exercises already completed. Its root POM uses `com.workshop.grpc:grpc-inventory-workshop`; its packages use `com.workshop.*`; the cleanroom starter uses `org.suiren:suiren-starter` and `org.suiren.*`. Preserve `org.suiren` if continuing the book's standalone starter. If importing a workshop module as a reference, translate the package and artifact names explicitly; do not copy a `com.workshop` implementation into the cleanroom domain and claim its contract tests already exist there.

### Trade-Offs and Limits

More telemetry improves diagnosis only when names, units, labels, and sampling semantics are clear. A method-label overflow series preserves bounded memory but hides which excess method produced a point. Callback-scoped MDC supports asynchronous execution without thread-local leakage, but it does not propagate context through arbitrary work scheduled outside the wrapped gRPC callbacks. Unit tests are fast and focused; live drills reveal integration behavior but cover only their actual configuration and topology. Report that scope rather than turning a successful demonstration into a proof of production guarantees.

### Recap

- Correlation IDs, W3C trace context, MDC, metrics, and tests answer different questions.
- The transport's method labels cap at 100 plus `__overflow__`; identifiers never become metric tags.
- The inventory `pod` tag currently means stable logical shard identity.
- The fresh starter reports coverage; the Chapter 1 working copy and workshop reactor have distinct numeric checks.
- Gates measure configured rules and exercised code, not correctness of every invariant.

### Further Reading & References
* W3C. (2021). *Trace Context*, Level 1 Recommendation. <https://www.w3.org/TR/2021/REC-trace-context-1-20211123/>
* Micrometer Authors. (n.d.). *Micrometer Reference*. <https://docs.micrometer.io/micrometer/reference/>
* JaCoCo Authors. (n.d.). *JaCoCo Documentation*. <https://www.jacoco.org/jacoco/trunk/doc/>
* PMD Authors. (n.d.). *PMD Documentation*. <https://pmd.github.io/pmd/>
:::

## Check Your Intuition
*(Answers and reasoning appear in Appendix B.)*

1. What is the difference between correlation context propagation and creating a distributed trace?
2. Which current meter tag can look like a pod ID but actually names a logical shard instance?
3. What does 100% JaCoCo class coverage mean, and what does it not mean?
4. Why is the fresh starter's failing test phase not evidence that PMD and JaCoCo passed?

## Applied Exercise: Trace the Evidence

For one reserve frame, write the metadata keys, MDC keys, structured log fields, and Micrometer meter IDs it may touch. Identify every tag value and prove it belongs to a finite set or the capped method set. Then explain which output would answer “what happened to this one request?” and which output would answer “how often are `UNAVAILABLE` outcomes increasing?”

## Applied Exercise: Compare the Two Gates

Compare the public starter's original POM, your Chapter 1 working copy, and the workshop root POM. Record the PMD execution, JaCoCo goals, thresholds, and generated-source exclusions for each. Explain why the fresh starter's red `lookupStock` tests stop before a passing gate, and how your measured instruction floor differs from the workshop's three counters. Do not copy reactor test counts or module names into the starter's current-state description.

## Applied Exercise: Bound a Metrics Budget

Assume four RPC method names, seven gRPC status values, two sides, and two message directions. Calculate the maximum combinations for the call/outcome/message meters before the method overflow series is needed. Then add a unique correlation UUID as a tag and explain why the series count grows with requests rather than with the fixed status and method sets. Finally, state why the workshop's `pod` tag does not distinguish two overlapping processes that share `inventory-<shardId>`.

## Applied Exercise: Write an Honest Gate Report

Given three results—fresh starter tests fail with the expected `UnsupportedOperationException`; PMD has not run because Maven stopped in the test phase; the original starter has no configured percentage check—write a one-sentence status for each goal. Then compare your Chapter 1 working copy's measured check and a hypothetical workshop run with all tests, PMD, and JaCoCo passing. Explain what you may claim about each configured suite and what still requires an operational or domain-specific test.

## Verification Note

Use the reporting endpoint and test registry actually configured in the running application. A locally green build, one Prometheus scrape, and one live request are complementary observations; none alone proves the whole distributed system.