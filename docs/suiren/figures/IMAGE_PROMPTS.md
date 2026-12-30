# Suiren Visual & Diagram Prompt Manifest

This manifest lists ready-to-run prompts for generating companion PNG illustrations and SVG diagrams. Save generated PNGs into `figures/` and reference them from the manuscript Markdown (`![Caption](../figures/name.png)`).

## Automated Build Integration
Both `build/build.ps1` and `build/build.sh` pass `--resource-path` pointing at the package root, `manuscript/`, and `figures/`, so Pandoc embeds every `figures/*.svg` and `figures/*.png` automatically during DOCX and PDF builds.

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

## Embedded SVG Diagrams (Included in `figures/`)
The numbered chapters (`01` through `12`) include publication-ready SVG diagrams in `figures/chXX-*.svg`. Foundations chapters use separately named diagrams where a concept needs to be established before the numbered walkthroughs.

**Introduction: Inventory Service and Polymorphism (`figures/intro-inventory-polymorphism.png` or `.svg`)**
   * *Prompt:* Side-by-side technical textbook diagram contrasting an `InventoryService` that chooses and depends directly on in-memory and persistent stores with one that depends on an `InventoryStore` interface implemented by both. Distinguish dependency and implementation arrows, and note that application wiring selects the implementation. Label the example illustrative, not part of the fresh starter. Use a white background, restrained slate and contrasting muted accents, and legible text.

**Introduction: Reservation Deadline Ambiguity (`figures/intro-reservation-deadline.png` or `.svg`)**
   * *Prompt:* Three clearly separated, lettered alternative histories for a reservation RPC: A, the request is delayed or lost before server receipt; B, the server received the request and is still processing when the client deadline expires; C, the reservation succeeded but the reply is delayed or lost. Show client and server endpoints, directional arrows, and short explanatory notes for each. Emphasize that the same client timeout cannot distinguish the histories and that server work may continue after the deadline. Use a white background, restrained slate and ember accents, and legible print-sized text.

6. **Part I Foundations Network Boundary (`figures/part1-foundations-call-boundary.png` or `.svg`)**
   * *Prompt:* Clear technical textbook diagram contrasting a local Java method call on one JVM stack with a remote gRPC request crossing serialization, HTTP/2, TCP, and operating-system buffers before server execution. Include a small deadline callout that says a timeout does not reveal whether the request was applied. Use restrained slate and ember colors, legible labels, white background, no decorative clutter.
7. **Part II Foundations Commit Boundary (`figures/part2-foundations-commit-boundary.png` or `.svg`)**
   * *Prompt:* Technical textbook diagram of an inventory reservation retry. Show one shard owner atomically changing stock and recording command identity and the original outcome; in durable mode show complete snapshot, sibling temporary file, force, provider-supported atomic replacement, then acknowledgement. Show exact retry replaying the outcome and changed payload returning conflict. Add a concise note that local snapshots are not replication or fencing. Slate and ember palette, clean readable arrows, no decorative clutter.
8. **Part III Foundations Lifecycle (`figures/part3-foundations-lifecycle.png` or `.svg`)**
   * *Prompt:* Clear timeline diagram showing Spring lifecycle startup with listener phase 0 before registry registration phase 10. Show shutdown in the actual order: readiness down, close mutation admission, bounded drain, flush, complete heartbeat stream and registry eviction, then graceful gRPC shutdown with bounded fallback. Note that timeout does not prove client convergence. Slate and ember palette with readable, concise labels.
9. **Part III Foundations Ownership and Discovery (`figures/part3-foundations-ownership-discovery.png` or `.svg`)**
   * *Prompt:* Two-row technical diagram separating deterministic SKU-to-logical-shard mapping from dynamic registry-watch resolution of shard identity to host and port. Add a compact caution that changing shard count is a migration and heartbeat expiry does not fence an old writer. Slate and ember palette, clear flow arrows, white background.
10. **Part III Foundations Stream Directions (`figures/part3-foundations-stream-directions.png` or `.svg`)**
   * *Prompt:* Bidirectional gRPC flow-control diagram with client-to-server inbound request messages and reverse `request(n)` credit arrows, plus server-to-client outbound response messages governed by server `isReady()` / `onReady` callbacks. Add a bottom note that application queues and transport buffers need separate bounds and that callbacks must be serialized. Clean technical textbook style, slate/ember palette.
11. **Part IV Foundations Evidence (`figures/part4-foundations-evidence.png` or `.svg`)**
   * *Prompt:* Technical diagram following one request's correlation-id and W3C traceparent through a gRPC interceptor into callback-scoped MDC and a structured log, with a separate bounded Micrometer metric series. Add three compact evidence boxes for JUnit assertions, configured PMD rules, and JaCoCo execution coverage, each clearly scoped. State that context propagation does not create spans and passing gates do not prove every invariant. Slate/ember palette, clean readable layout.
