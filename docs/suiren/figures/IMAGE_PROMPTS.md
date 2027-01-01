# Suiren Visual & Diagram Prompt Manifest

This manifest lists ready-to-run prompts for generating companion PNG illustrations and SVG diagrams. Save generated PNGs into `figures/` and reference them from the manuscript Markdown (`![Caption](../figures/name.png)`).

## Automated Build Integration
Both `build/build.ps1` and `build/build.sh` pass `--resource-path` pointing at the package root, `manuscript/`, and `figures/` so referenced assets can be found. Referenced figures are included in the DOCX or PDF output; optional, unreferenced targets are not embedded merely because they exist in `figures/`.

## Companion PNG Illustration Prompts (Optional Upgrades)
1. **Front Cover (`figures/suiren-cover.png`)**
   * *Prompt:* Clean editorial technical book cover illustration on dark charcoal slate background (`#1e293b`). Two skilled hands working a wooden fire-drill, sparks rising and morphing into a warm ember-orange distributed network node-and-edge lattice. Balanced, minimalist, no clutter, no tattoos, no extra text.
2. **Part I Opener Metaphor (`figures/part1-wire-contract.png`)**
   * *Prompt:* Minimalist flat technical editorial illustration showing a clean wooden bridge separating two islands representing local Java objects and a remote gRPC network. Warm slate (`#1e293b`) and ember (`#9a3412`) palette on crisp off-white background (`#f8fafc`). No text.
3. **Part II Opener Metaphor (`figures/part2-deterministic-state.png`)**
   * *Prompt:* Minimalist flat technical editorial illustration of a brass compass and mechanical gear locked inside a crystal cube, symbolizing deterministic, thread-safe, durable state. Warm slate and ember palette on off-white background. No text.
4. **Part III Opener Metaphor (`figures/part3-streaming-flow.png`)**
   * *Prompt:* Minimalist flat technical editorial illustration of glowing water/ember beads flowing smoothly through a controlled valve into three balanced channels, symbolizing gRPC streaming, backpressure, and shard routing. Warm slate and ember palette on off-white background. No text.
5. **Part IV Opener Metaphor (`figures/part4-quality-gates.png`)**
   * *Prompt:* Minimalist flat technical editorial illustration of three clean architectural arches in alignment with a guiding ember beam passing straight through, symbolizing JUnit 5, PMD, and JaCoCo quality gates. Warm slate and ember palette on off-white background. No text.

**Chapter 13: Browser paths (`figures/ch13-browser-boundaries.png` or `.svg`)**
   * *Prompt:* Contrast the unpublished starter preview's browser form, HTTP controller, learner-owned adapter and fixed-data example server with the separate workshop's polling, snapshot feed, SSE controller and htmx browser. Label the unfinished adapter and state that a polled snapshot is not a mutation acknowledgement. Use accessible labels, restrained colors and clear direction arrows.

**Chapter 14: Container boundary (`figures/ch14-container-boundary.png` or `.svg`)**
   * *Prompt:* Show a host browser accessing a container's web port 8080, with the adapter and example gRPC server at container loopback `127.0.0.1:9091` inside the same container. Label the web port as published and gRPC as not published, the adapter as unfinished initially, and the Windows Podman VM as an additional possible boundary. Avoid depicting multiple hosts or production isolation guarantees.

**Chapter 14: Kubernetes TLS boundaries (`figures/ch14-kubernetes-tls-boundaries.png` or `.svg`)**
   * *Prompt:* Show the inventory shard and dashboard client each initiating gRPC to the registry using the verified name `grpc-registry`, and the dashboard client initiating gRPC to a shard using `inventory`. Explain that mTLS additionally authenticates each client certificate. Separately label browser HTTP and Kubernetes HTTP probes as outside the gRPC TLS profile. Do not imply that TLS alone supplies application authorization or that the demonstration identity is production-ready.

**Chapter 15: Controlled experiment (`figures/ch15-experiment-loop.png` or `.svg`)**
   * *Prompt:* Show a clear three-stage comparison: record target and control baseline, apply one bounded intervention to the target while observing both, then disable, verify, and compare recovery. Show the stop condition prominently; note that a shared-host control has limits and a delay is not a failover test. Restrained print-friendly colors and accessible labels.

## SVG Diagrams and Optional Targets
Referenced diagrams are passed to the document builders; actual display depends on output-format and viewer support. Other files and prompt targets are optional until referenced. Numbered chapters use chapter-specific diagrams where referenced; Chapter 9 instead refers back to the Part III foundations diagram `part3-foundations-stream-directions.svg` (Figure P3.3). Foundations chapters use separately named diagrams where a concept needs to be established before the numbered walkthroughs.

**JVM Memory Versus Container cgroup Limit (`figures/jvm-memory-vs-cgroup-limit.svg`)**
   * *Prompt:* Contrast resident heap and native JVM memory with other cgroup charges and the container limit. Distinguish `-Xmx` from current usage and the limit, and a Java `OutOfMemoryError` from a cgroup OOM kill. Show the need for headroom; do not imply proportional accounting.

**PID 1 And SIGTERM Shutdown (`figures/pid1-sigterm-shutdown.svg`)**
   * *Prompt:* Show the container runtime sending SIGTERM to PID 1, Java receiving it and running shutdown hooks, and bounded graceful shutdown. Explain that a shell wrapper must forward signals and reap children, or use `exec` to replace itself with Java; forced termination can prevent hooks from completing.

**Kubernetes Probes And Lifecycle Timeline (`figures/k8s-probes-lifecycle-timeline.svg`)**
   * *Prompt:* Distinguish startup suppression of readiness and liveness, readiness traffic eligibility, and restart on repeated startup or liveness failure. Show termination grace including `preStop`, followed by SIGTERM and eventual forced termination, with endpoint removal occurring concurrently and propagation delays possible.

**htmx Fragment Versus SPA Loop (`figures/htmx-fragment-vs-spa-loop.svg`)**
   * *Prompt:* Contrast an htmx interaction, server-rendered HTML fragment, and browser swap with an SPA interaction, data response, and client-rendered page update. Show that each loop repeats on later interactions.

**htmx Target Swap Lifecycle (`figures/htmx-target-swap-lifecycle.svg`)**
   * *Prompt:* Show a lookup form submission, HTTP request, server HTML fragment response, and `outerHTML` replacement of `#lookup-result`. Show the returned element retaining that ID as the target for the next submission.

**Chapter 1: Lookup transport and adapter (`figures/ch01-*.png` or `.svg`)**
   * *Prompt:* Create clear, separate textbook diagrams for TCP acknowledgement versus application completion; the three alternative deadline histories; the gRPC/HTTP/2/TCP stack on an example connection; a unary lookup sequence; and the `InventoryClient` adapter seam. In the sequence, show gRPC and HTTP/2 framing before local socket acceptance, TCP delivery and acknowledgement separately from server execution, and response plus final status returning to the client. A deadline can expire independently of these events. The reusable channel may manage zero or more connections; do not imply one permanent socket or a guaranteed connection pool. Label `InventoryClient` as the contract and `GrpcInventoryClient` as its implementation. Use concise text, dark readable labels, and restrained slate and ember colors.

**Introduction: Inventory Service and Polymorphism (`figures/intro-inventory-polymorphism.png` or `.svg`)**
   * *Prompt:* Side-by-side technical textbook diagram contrasting an `InventoryService` that chooses and depends directly on in-memory and persistent stores with one that depends on an `InventoryStore` interface implemented by both. Distinguish dependency and implementation arrows, and note that application wiring selects the implementation. Label the example illustrative, not part of the fresh starter. Use a white background, restrained slate and contrasting muted accents, and legible text.

**Introduction: Reservation Deadline Ambiguity (`figures/intro-reservation-deadline.png` or `.svg`)**
   * *Prompt:* Three clearly separated, lettered alternative histories for a reservation RPC: A, the request is delayed or lost before server receipt; B, the server received the request and is still processing when the client deadline expires; C, the reservation succeeded but the reply is delayed or lost. Show client and server endpoints, directional arrows, and short explanatory notes for each. Emphasize that the same client timeout cannot distinguish the histories and that server work may continue after the deadline. Use a white background, restrained slate and ember accents, and legible print-sized text.

6. **Part I Foundations Network Boundary (`figures/part1-foundations-call-boundary.png` or `.svg`)**
   * *Prompt:* Clear technical textbook diagram contrasting a local Java method call on one JVM stack with a remote gRPC request crossing serialization, HTTP/2, TCP, and operating-system buffers before server execution. Include a small deadline callout that says a timeout does not reveal whether the request was applied. Use restrained slate and ember colors, legible labels, white background, no decorative clutter.
7. **Part II Foundations Commit Boundary (`figures/part2-foundations-commit-boundary.png` or `.svg`)**
   * *Prompt:* Technical textbook diagram of a **proposed**, stronger inventory reservation retry contract, visibly distinguished from the current workshop's composite-key behavior. Show one shard owner coordinating a stock transition with the scoped command fingerprint and original outcome; in the proposed durable path show a complete snapshot written and forced through the same channel, provider-supported atomic replacement, then acknowledgement. Show a matching retained retry replaying the outcome and changed payload returning conflict. Note that filesystem durability is conditional and local snapshots are not replication or fencing. Slate and ember palette, clean readable arrows, no decorative clutter.
8. **Part III Foundations Lifecycle (`figures/part3-foundations-lifecycle.png` or `.svg`)**
   * *Prompt:* Clear timeline diagram showing Spring lifecycle startup with listener phase 0 before registry registration phase 10. Show shutdown in the actual order: readiness down, close mutation admission, bounded drain, flush, complete heartbeat stream and registry eviction, then graceful gRPC shutdown with bounded fallback. Note that timeout does not prove client convergence. Slate and ember palette with readable, concise labels.
9. **Part III Foundations Ownership and Discovery (`figures/part3-foundations-ownership-discovery.png` or `.svg`)**
   * *Prompt:* Two-row technical diagram separating deterministic SKU-to-logical-shard mapping from dynamic registry-watch resolution of shard identity to host and port. Add a compact caution that changing shard count is a migration and heartbeat expiry does not fence an old writer. Slate and ember palette, clear flow arrows, white background.
10. **Part III Foundations Stream Directions (`figures/part3-foundations-stream-directions.png` or `.svg`)**
   * *Prompt:* Bidirectional gRPC diagram showing client application, client runtime, server runtime, and server application. Show requests flowing toward the server and responses toward the client. Show proposed `request(n)` inbound message demand as a local call from the server application to its runtime, not an arrow across the network; show server `isReady()` / `onReady` as a local advisory signal. Distinguish HTTP/2 stream and connection byte windows and `WINDOW_UPDATE` frames from message demand. Note that the workshop order and multiplexed handlers use automatic inbound flow control, while server-streaming `ProductListStream` uses outbound readiness; application queues and message sizes need separate bounds. Clean technical textbook style, slate/ember palette.
11. **Part IV Foundations Evidence (`figures/part4-foundations-evidence.png` or `.svg`)**
   * *Prompt:* Technical diagram following one request's correlation-id and W3C traceparent through a gRPC interceptor into callback-scoped MDC and a structured log, with a separate bounded Micrometer metric series. Add three compact evidence boxes for JUnit assertions, configured PMD rules, and JaCoCo execution coverage, each clearly scoped. State that context propagation does not create spans and passing gates do not prove every invariant. Slate/ember palette, clean readable layout.
