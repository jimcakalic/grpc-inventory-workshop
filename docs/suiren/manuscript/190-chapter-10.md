# Chapter 10: Observability: Logs, Metrics, and Trace Context

*Part IV: Observability, Quality Gates & Capstone Synthesis*

::: lecture
## Learning Objectives

After this chapter, you should be able to trace metadata and MDC through asynchronous gRPC callbacks, distinguish correlation from span-based tracing, interpret the transport and inventory meter families, and explain how status and frame-timeout accounting differ.

## Lecture Notes: Observe a Request Across Boundaries

A reservation can cross a browser-facing client, a registry-discovered channel, a shard session, and a server callback on a reused executor thread. No debugger can freeze all of those processes at once. Observability combines structured logs for one event, metrics for aggregate rates and durations, and trace context for causal relationships. Tests and live drills provide separate evidence about selected behavior; they are not additional telemetry pillars.

### Worked Trace: `correlation-id` and W3C Context

The transport metadata keys are `correlation-id`, `traceparent`, and `tracestate`. On an outbound client call, the interceptor gives a valid caller-supplied correlation ID and trace parent precedence independently. Missing or malformed values inherit the current gRPC context (or a validated MDC value); if none exists, the factory generates a UUID correlation ID and a random non-zero trace and span ID. A valid explicit trace parent keeps only its associated valid `tracestate`; malformed or unattached state is discarded.

On the server, `GrpcServerTelemetryInterceptor` validates inbound metadata before invoking the service. It stores a `RpcTelemetryContext` in gRPC `Context` and enters `TelemetryScope` around listener callbacks. `MdcScope` saves the callback thread's complete previous MDC map, adds `correlationId` and `traceparent`, then clears and restores the previous map in a `finally`-backed close. This matters when Netty or an executor reuses a thread: the next request must not inherit the previous caller's values. Server response headers or trailers carry the context back, and the client interceptor binds it around `onHeaders`, `onMessage`, `onReady`, and terminal callbacks.

`TraceParent` rejects malformed values, zero trace/span IDs, and version `ff`; it accepts a syntactically valid future version under the W3C forward-compatibility rule. `TraceState` is bounded to 512 characters and 32 members, validates member syntax, and is retained only with a valid trace parent. This prevents untrusted metadata from becoming unbounded context. The transport does not create spans, replace a parent ID with a new span ID, sample traces, or export them. It propagates context; deploying a tracing SDK is a different integration.

Header precedence is applied per field, not as an all-or-nothing “use explicit metadata” switch. A valid explicit correlation ID can be kept while a malformed explicit `traceparent` is replaced from an inherited context or a fresh fallback. A valid explicit trace parent with no valid `tracestate` does not borrow unrelated state from another parent. This avoids accidentally joining the caller's `tracestate` to a different trace. If a valid value comes from the current gRPC context, it follows that context into the next outbound call; otherwise the factory creates only the fields that are missing.

The callback wrapper is important even when the channel itself carries the metadata correctly. MDC is thread-local, while a gRPC listener may run later on a pooled executor. The interceptor binds values immediately before invoking the application callback and restores the thread's prior map in `finally`, including when the callback throws. A test that checks only the MDC value inside one direct-executor callback misses the leak case: run two calls on a reused worker, make the first callback throw, and verify that the next callback sees only its own context and that the worker's preexisting map is restored afterward.

![Figure 10.1: Correlation and trace metadata are bound to callbacks, while MDC state is restored after each callback.](../figures/ch10-observability-interceptor.svg)

### A Log, a Metric, and a Trace Are Not Interchangeable

For one failed reservation, a structured log may include the correlation ID, SKU, shard identity, status, and outcome. The correlation ID helps find related log records, but the log store needs access controls and retention because those fields can be sensitive. A metric should answer a bounded population question such as “how many server calls returned `UNAVAILABLE`?” A trace system would add timed spans and parent-child relationships. The current transport does not install a span processor or trace exporter, so a `traceparent` header alone does not give a UI in which to inspect a span tree.

The workshop exposes Prometheus-format meters at `/actuator/prometheus` when the service's Actuator endpoint is configured. Micrometer meter IDs use dot-form names; Prometheus exposition normalizes these into its text format and type-specific suffixes. A scrape is an aggregate snapshot, not a record of every frame. For timeouts, distinguish the gRPC call's terminal status from a per-frame deadline in a multiplexed bidi stream: the frame counter can increment while the enclosing long-lived gRPC stream remains open and later terminates with `OK`.

### From Observation to a Controlled Experiment

Observability can also help a team test a resilience hypothesis. For example, before introducing a bounded delay into one disposable shard, record the workload, client outcomes, per-shard observations, and a baseline time window. Compare the same signals during the intervention and after restoring the original configuration; keep an unaffected shard as a comparison rather than assuming it must behave identically. A counter delta, an application error frame, and a terminal RPC status describe different events, so the experiment must define what each observation means in advance.

A controlled experiment is not a replacement for deterministic tests, production monitoring, or incident analysis. It offers evidence about a particular setup and intervention, not proof of resilience under every failure. [Chapter 15](240-chapter-15.md) develops the hypothesis, safety boundaries, stopping conditions, and restoration procedure before asking you to run an optional local drill.

### Distilled Mechanics: Exact Transport Meter Families

The reusable transport admits up to 100 distinct method tag values, then aggregates additional values under `__overflow__`. It never tags correlation IDs, trace IDs, SKUs, user keys, or payloads.

| Meter ID | Type | Tags | Interpretation |
| :--- | :--- | :--- | :--- |
| `grpc.transport.rpc.calls` | Counter | `side`, `method` | A client call after `start()` or a server call at interception |
| `grpc.transport.rpc.active` | Gauge | `side`, `method` | Calls not yet terminal |
| `grpc.transport.streams.active` | Gauge | `side`, `method` | Streaming calls not yet terminal |
| `grpc.transport.rpc.messages` | Counter | `side`, `method`, `direction` | Request/response messages observed by the interceptors |
| `grpc.transport.rpc.outcomes` | Counter | `side`, `method`, lowercase `status` | Terminal status distribution |
| `grpc.transport.rpc.duration` | Timer | `side`, `method`, lowercase `status` | Started-call duration through `onClose` or server terminal callback |
| `grpc.transport.frames.active` | Gauge | `side=client` | Pending frame correlations, not all remote work |
| `grpc.transport.frames.timeouts` | Counter | `side=client` | A per-frame timeout that wins local completion |

The one-shot measurement uses an atomic completion guard so client `cancel`, `onClose`, and server terminal callbacks do not decrement active gauges twice. A client metric starts on `ClientCall.start()`, not merely on interceptor creation. Server `close()` records its requested status, but the active measurement completes at the terminal listener callback because `close()` alone is not proof that the peer has finished observing the call.

Read a single RPC's meter sequence carefully. The call counter records the started call; request and response message counters record messages observed at their respective interceptor boundaries; the outcome counter records the final gRPC status; the timer records duration through that terminal event. The active gauge increments when measurement begins and decrements exactly once at completion. A client call object that is created and abandoned before `start()` contributes no active call. A server may call `close(OK)` and then receive cancellation before the terminal callback; the final measurement must follow the terminal status selected by the interceptor's lifecycle guard rather than treating `close()` as immediate completion.

| Event | RPC-level meter effect | Frame-level meter effect |
| :--- | :--- | :--- |
| Client starts a bidi session | One started call and one active stream | No frame increment until a request is admitted |
| One request and one response message cross the interceptor | Request and response message counters increase | The matching correlation is removed when its response completes the future |
| A local frame deadline wins while the bidi session stays open | No terminal RPC status is recorded solely for that frame | One timeout counter; one pending correlation is removed |
| The whole session later closes with `UNAVAILABLE` | One terminal outcome and one duration sample for that RPC | Other pending correlations fail through session cleanup |

The table explains why a frame timeout and an `UNAVAILABLE` rate must not be conflated. The timeout counter represents a local per-frame wait expiring; the outcome counter represents a gRPC call reaching a terminal status. In a long-lived session, those events may occur minutes apart or not at all for the same frame if its eventual response arrives before its deadline.

### Worked Meter Reading: Two Frames, One Session

The foundations chapter explains why bounded dimensions matter. Now use the names above to account for a concrete sequence. Assume a fresh test registry, one instrumented **client** bidi call for a single method, and no other work using the recorder. A first admitted frame receives its correlated response. A second admitted frame's local timer wins, and later the whole call terminates with `UNAVAILABLE`. Read counters as increases from the baseline and gauges as values *after* each event; this is a constructed sequence, not a claim that a timeout caused the stream failure.

| Event | Client calls counter | Active calls / streams | Active frames | Frame timeouts | `unavailable` RPC outcomes |
| :--- | :--- | :--- | :--- | :--- | :--- |
| Call starts | +1 | 1 / 1 | 0 | +0 | +0 |
| First frame admitted | +1 | 1 / 1 | 1 | +0 | +0 |
| First response completes the frame | +1 | 1 / 1 | 0 | +0 | +0 |
| Second frame admitted | +1 | 1 / 1 | 1 | +0 | +0 |
| Its local timer wins | +1 | 1 / 1 | 0 | +1 | +0 |
| Call's terminal callback reports `UNAVAILABLE` | +1 | 0 / 0 | 0 | +1 | +1 |

The terminal callback also contributes one duration sample for that RPC status. A response observed by the interceptor increments the response-message counter; the table does not infer a second request-message count merely from frame admission, which is an application boundary rather than proof of delivery. The outcome series may not exist until its first event, so an absent series is not itself a numerical reading. On a shared registry, compare deltas and scoped tags rather than assuming these absolute gauge values; concurrent calls or frames change the totals. Nor does removing the timed-out correlation establish whether server work stopped. The deterministic registry tests in the verification gate let you inspect the actual meter IDs and tags; a live scrape adds a separate exposition check.

### Inventory Server Operation Meters

The domain-facing recorder additionally emits `workshop.inventory.grpc.requests` with `pod` and `rpc` tags; `workshop.inventory.grpc.rpc.duration` with `pod`, `rpc`, and `status`; `workshop.inventory.grpc.active.streams` with `pod`; `workshop.inventory.grpc.retries` with `pod`; and `workshop.inventory.grpc.failures` with `pod` and `status`. The request counter is an application-operation measurement, so a multiplexed wire frame can include both an enclosing frame operation and a nested reserve/allocate operation. The retry counter means an idempotency replay observed by the dispatcher; it does not count channel reconnect attempts. Failure accounting is deliberately assigned to one layer for an `ABORTED` or `UNAVAILABLE` frame, while per-operation timers remain available.

The inventory recorder currently fills its `pod` tag from `ShardIdentity.instanceId`, which is `inventory-<shardId>` by default. It describes the logical shard identity, not a unique Kubernetes pod when overlapping replicas exist. Operational dashboards should label this scope honestly. The generic transport's `side` and bounded `method` labels provide client/server detail without using the shard ID as an unbounded identifier.

Keep the two metric families' units and scopes visible in dashboards. The generic `grpc.transport.rpc.duration` timer spans the instrumented client or server call; the application `workshop.inventory.grpc.rpc.duration` timer covers its inventory operation boundary. Their measured intervals need not be identical because serialization, transport buffering, and listener scheduling can happen outside the domain operation timer. Similarly, the inventory request counter counts dispatcher-level operations, while the generic call counter counts RPC lifecycles. Comparing them can reveal multiplexing, but they are not expected to match one-for-one.

![Figure 10.2: Fixed meter dimensions aggregate populations; identifiers are omitted from metric tags and logged only when justified and protected.](../figures/ch10-metric-cardinality.svg)

### Status, Deadlines, and Cardinality Trade-Offs

`DEADLINE_EXCEEDED` names a status, but it does not identify by itself which deadline mechanism produced the observation or whether a mutation took effect. A native gRPC deadline applies to the whole call; when that call is a long-lived bidi session, its termination is an RPC-level event. An application can also return this code as a terminal gRPC status. In the workshop's multiplexed precheck, however, the code is placed in a correlated `StreamFrame.error_detail` payload; it is an ordinary `onNext` message, not a terminal status for the enclosing session.

The local per-frame `Duration` is different again. If its scheduler wins, the client completes that future exceptionally with `FrameTimeoutException`, removes the local correlation, and increments `grpc.transport.frames.timeouts`. It does not increment `grpc.transport.rpc.outcomes` merely because one frame expired; the shared bidi call can remain active and later finish with `OK` or another status. If the server's positive `deadline_epoch_ms` precheck wins first, the caller instead receives a correlated error frame normally, and neither `grpc.transport.frames.timeouts` nor `grpc.transport.rpc.outcomes` is incremented by that payload. Because the epoch check runs once before dispatch, it cannot stop work that has begun; client/server clock skew can also make it reject early or late. In every case, a timeout or status is an observation, not rollback evidence: the server may have applied the mutation before the client stopped waiting.

Bounding the method label set to 100 protects against a dynamic method string producing unlimited series, but it has a cost: after the budget fills, several excess names share `__overflow__`. The overflow series remains observable but does not identify which method produced a sample. Application method names are statically generated in this workshop, so the limiter is defensive protection for the reusable transport rather than a substitute for validating arbitrary user input elsewhere.

### Choosing Evidence for a Reservation Service

Suppose operators need to answer two different questions: “How often does a submitted reservation receive a useful result within its local wait limit?” and “How often do the shared gRPC sessions end unsuccessfully?” A possible *proposed* operation-level indicator is the fraction of terminal reservation attempts whose timely result meets an agreed definition of useful. Define the observation window and terminal-attempt denominator, timeout and rejection treatment, retry counting, and treatment of attempts still pending at the window boundary before interpreting the ratio. If the desired unit is a logical reservation rather than an attempt, deduplication and observations across attempts require a separate design. The existing frame timeout counter alone supplies neither this denominator nor all success and failure outcomes; new, tested instrumentation would be needed. It also cannot tell whether timed-out server work later committed.

Separately, the existing `grpc.transport.rpc.outcomes` counter can describe terminal statuses of instrumented sessions. Its RPC denominator and long-lived stream lifecycle differ from frame attempts; dividing frame timeouts by session terminations would not give a meaningful reservation success rate. An RPC ending `OK` also does not establish that every application frame succeeded. Choose the observation boundary before comparing numbers, and decide how to treat missing data and sessions still open at the end of a reporting window.

For diagnosis, record an appropriately protected correlation ID, operation outcome, and relevant timing in structured logs under an explicit privacy and retention policy; do not use request identifiers or SKUs as metric tags. A tracing integration could create and export spans and use a documented sampling policy, for example sampling ordinary requests while separately evaluating how to retain evidence of errors. Sampling, volume, privacy, and backend costs affect what can later be investigated. The workshop currently propagates trace context but does not create, sample, or export those spans, so this is a design option rather than an existing trace system.

### Recap

- The metadata keys are `correlation-id`, `traceparent`, and `tracestate`; MDC keys are `correlationId` and `traceparent`.
- Context scopes restore the callback thread's prior MDC, even when it is reused.
- Correlation and W3C header propagation do not create or export tracing spans.
- Transport metrics have exact, low-cardinality names and a 100-method budget plus overflow.
- Inventory retry metrics count deduplicated operations; frame timeouts and RPC terminal statuses are different events.
:::

## Check Your Intuition
*(Answers and reasoning appear in Appendix B.)*

1. Why is a gRPC `ServerInterceptor` a better place for request timing than putting `System.nanoTime()` inside every service method?
2. What is the difference between a metric and a structured log line when debugging a single failed reservation?
3. Why should unique UUIDs stay out of metric labels?
4. Does forwarding `traceparent` create a distributed trace, and what are the MDC keys actually named?
5. How would you separately observe reservation attempts and long-lived session outcomes, and what logging and tracing decisions would help investigate a failure without putting identifiers in metric tags?

## Cleanroom Brief

Trace one RPC through metadata, callback-scoped MDC, structured logs, terminal status, and low-cardinality Micrometer meters without adding transport types to the domain.

## Invariants

- Every outbound RPC carries a validated correlation ID and trace context, using explicit valid values before inherited or fallback values.
- MDC values are restored to the callback thread's prior state after each callback.
- Metric labels exclude unique caller, request, SKU, and correlation identifiers; method labels remain bounded.
- Frame timeouts and terminal gRPC statuses are counted as distinct events.

## Portable Prompt Contract
```text
Task: Verify correlation, W3C metadata, callback-scoped MDC, and bounded transport SLIs in the explicit gRPC wiring.

Invariants:
- Valid caller metadata takes precedence independently; malformed values do not fail an RPC.
- MDC restores the entire prior thread context after normal and exceptional callbacks.
- Metrics use fixed or bounded tags and never include correlation, trace, SKU, or idempotency identifiers.
- Client call measurement begins at start and finishes on its terminal callback.

Constraints:
- Keep transport telemetry independent of inventory and registry domain packages.
- Distinguish context propagation from creating/exporting tracing spans.
- Do not log full request payloads or credentials.

Verification:
- Use a reused worker, in-process unary and bidi calls, cancellation races, and SimpleMeterRegistry to assert exact meter IDs and tags.
```

## Applied Exercise: Audit the Telemetry Contract

For `correlation-id`, `traceparent`, `tracestate`, `correlationId`, and the `side`, `method`, `status`, `direction`, `pod`, and `rpc` tags, write the owner, validation rule, and allowed value set. Then explain which of the three following events changes a frame timeout counter, an RPC outcome counter, or the inventory retry counter: a response arrives late, a bidi stream closes with `UNAVAILABLE`, or a duplicate command returns its saved snapshot.

## Prompt Clinic (Common Trap)

Logging an entire protobuf payload can expose data, while placing a correlation UUID in a metric tag creates one time series per request. A valid `traceparent` without spans and a completed interceptor test without worker-thread reuse are also narrower evidence than they first appear.

## Tiered Hints

1. Treat metadata, gRPC `Context`, MDC, and Micrometer tags as separate carriers with explicit boundaries.
2. Read the meter registration code for the exact ID and tags; don't infer names from the README or a Java field.
3. Assert MDC restoration after a callback on a reused worker and make timeout/status ownership exactly once.

## Verification Gate

You can verify the telemetry contract without starting a service or scraping an endpoint. At the pinned workshop revision `19ad164f0c0abd20fa2ef8ae2f99d3d083a97120`, run this from the workshop root:

```bash
mvn -B -fae -pl inventory-server -am \
  -Dtest=GrpcTelemetryInterceptorsTest,GrpcTransportMetricsTest,\
InventoryGrpcServerLifecycleTest \
  -Dsurefire.failIfNoSpecifiedTests=false test
```

`GrpcTelemetryInterceptorsTest` exercises in-process unary and bidirectional calls, metadata propagation, callback context, and meter outcomes. `GrpcTransportMetricsTest` uses `SimpleMeterRegistry` to assert exact meter IDs and tags—for example `grpc.transport.rpc.calls` with `side` and `method`, `grpc.transport.rpc.outcomes` with `side`, `method`, and lowercase `status`, and `grpc.transport.frames.timeouts` with only `side=client`—as well as active gauges and timeout counts. `InventoryGrpcServerLifecycleTest.recordsTransportMetricsThroughTelemetryWiredServerLifecycle` explicitly attaches client/server interceptors to a local test listener and asserts each call counter. This evidence checks meter registration and wiring; it does not verify HTTP exposure at `/actuator/prometheus`, scrape authorization, deployment labels, or a trace backend. A live scrape is a useful additional operational check, not a prerequisite for these deterministic meter assertions. Run `mvn -B -fae clean verify` when implementation changes, and report only configured backends and identity scopes.
