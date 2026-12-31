# Book Outline: Suiren: The Discipline of Resilient, Object-Oriented Distributed Java

**Working Subtitle (back cover / secondary):** Cleanroom gRPC-Java Challenges and Disciplined AI Pairing  
**Target Audience:** Readers with one semester of procedural Java syntax and zero distributed-systems or gRPC experience.  
**Stack:** Java 21, Spring Boot 4.2.1, Maven 3.9.x, gRPC-Java, JUnit 5, PMD, JaCoCo, Micrometer, SLF4J 2 + Log4j2, htmx.  
**Pedagogy:** Cleanroom challenges with failing contract tests, typed seams, explicit invariants, tiered hints, and LLM-agnostic Prompt Contract blocks.

---

## Front Matter
- **Preface: Why Suiren?**
  - The heritage of Suiren (*Suirenshi*, the Fire-Drill Person): teaching the repeatable craft of making fire rather than handing over a lantern.
  - The discipline (*gongfu* and repetition): moving from single-process `main()` to resilient distributed systems through the four-step Contract Loop.
  - The intent: zero distributed-systems prerequisites, zero copy-paste listings, completely LLM-agnostic.
- **How to Use This Book: The Contract Loop**
  - The four-step cycle: Read the failing test, state the invariant and seams, collaborate with an AI pair (or write manually), and audit the diff before running `mvn -B -fae clean verify`.
  - The Portable Prompt Contract template.
  - The three-question adversarial diff audit.

---

## Part I: From Procedural Java to Wire Contracts
- **Part I Foundations: The Network Is Not a Method Call** *(unnumbered)*
  - Local versus remote execution, transport buffers, deadline ambiguity, data boundaries, Java types, and the actual starter learning path.
- **Chapter 1: Why `main()` Breaks at the Network Boundary**
  - Working a unary lookup through client buffers, HTTP/2, TCP, server execution, and the three deadline uncertainty windows.
  - Mapping the unchanged starter contract tests to `Found`, `NotFound`, and `Unavailable` without claiming they test a real network.
- **Chapter 2: Designing the `.proto` Seam Without Leaking State**
  - Protobuf defaults, field presence and evolution through a proposed reservation contract.
  - Mapping direction at client/server adapters while keeping generated types out of the domain.
- **Chapter 3: Objects, Not Bags of Data**
  - Separating commands, aggregates, snapshots, and sealed outcomes with SKU and quantity invariants.
  - Explaining shallow record immutability and the specific compile-time guarantees of exhaustive switches.

---

## Part II: Deterministic State & Single-Node Correctness
- **Part II Foundations: State Changes, Retries, and Recovery** *(unnumbered)*
  - Delivery attempts versus effects, scoped idempotency, per-SKU atomic transitions, and the limits of local snapshots.
- **Chapter 4: Timeouts, Retries, and the Idempotency Discipline**
  - Stable command identity, replay, conflict, retention, bounded retry budgets, and the current workshop's narrower behavior.
- **Chapter 5: Concurrency Without Shared-Mutable Chaos**
  - Per-SKU `ConcurrentMap.compute`, striped idempotency locks, deep immutability, and deterministic overlap tests.
- **Chapter 6: Durability Through Snapshots and Mementos**
  - Coherent stock-plus-retry snapshots, commit ordering, journal failure behavior, and qualified filesystem durability.

---

## Part III: Distributed Coordination, Streaming & Backpressure
- **Part III Foundations: Liveness, Ownership, and Flow** *(unnumbered)*
  - Lifecycle ordering and readiness, key ownership versus endpoint discovery, heartbeat limits, and inbound/outbound stream flow control.
- **Chapter 7: Explicit Lifecycle and Graceful Shutdown**
  - Phase-ordered listener and registration startup; readiness, mutation admission, bounded drain, flush, deregistration, and the limits of stop flags.
- **Chapter 8: Service Discovery and Shard Routing**
  - The actual `TARGET_SKU` and `TARGET_INSTANCE` picker paths, topology agreement, TTL staleness, data movement, and fencing limits.
- **Chapter 9: Bidirectional Streaming and Backpressure**
  - RPC shapes, `request(n)`, outbound readiness, bounded in-flight frames, observer serialization, cancellation, and terminal cleanup.

---

## Part IV: Observability, Quality Gates & Capstone Synthesis
- **Part IV Foundations: Evidence, Operations, and Limits** *(unnumbered)*
  - Correlation versus tracing, callback-scoped MDC, bounded Micrometer labels, gate semantics, and the honest starter-to-reactor path.
- **Chapter 10: Observability: Logs, Metrics, and Trace Context**
  - Metadata precedence, W3C context validation, MDC restoration, exact transport and inventory meter families, and bounded method cardinality.
- **Chapter 11: Automated Architecture Gates (PMD, JaCoCo, and Tests)**
  - What tests, static rules, and coverage counters establish; the starter-versus-reactor configuration difference.
- **Chapter 12: Capstone: Integrating the Resilient Inventory Mesh**
  - Actual module dependencies, a worked multiplexed reservation frame, timeout/recovery limits, and a staged migration from the one-module starter.
- **Chapter 13: Server-Rendered Lookup and Live Inventory Snapshots**
  - Introductory HTTP, server-rendered lookup and htmx; a separate look at the reference workshop's polling and SSE dashboard.
- **Chapter 14: From a Local Process to a Container**
  - Images, containers, Podman, Kubernetes workloads, an isolated reference deployment, TLS/mTLS trust and scope-limited recovery evidence.
- **Chapter 15: Controlled Experiments With Chaos**
  - Hypotheses, baselines, blast radius, stop conditions, and restoration; an optional isolated workshop experiment with measured outcomes and explicit limits.

---

## Appendix
- **Appendix A: Authoring Transparency and the Meta-Workflow**
  - AI-assisted authorship, human responsibility, and the scoped limits of automated tests, PMD, JaCoCo, and live drills.
- **Appendix B: Check Your Intuition — Answer Key & Reasoning**
  - Concise reasoning for the four foundations chapters and all numbered chapter questions, with implementation limits called out explicitly.
- **Appendix C: Principles and Practices**
  - An alphabetized reference that revisits the design and distributed-systems ideas taught in the chapters, with inventory examples, trade-offs, and chapter/bibliography cross-references.
- **Appendix D: Annotated Bibliography**
  - An alphabetized guide to the works and technical documentation cited throughout the manuscript, explaining applicability and limits while retaining the chapter-level citations.
