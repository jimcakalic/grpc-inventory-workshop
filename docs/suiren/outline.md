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
- **Chapter 1: Why `main()` Breaks at the Network Boundary**
  - Contrasting local method calls with remote procedure calls.
  - Setting up the Maven reactor, starter stubs, and reading your first failing contract test.
- **Chapter 2: Designing the `.proto` Seam Without Leaking State**
  - Protobuf messages, unary versus streaming RPCs, and schema evolution rules.
  - Keeping generated gRPC stubs out of domain aggregates.
- **Chapter 3: Objects, Not Bags of Data**
  - Replacing anemic getters/setters and `*Helper` classes with immutable `record` mementos, sealed outcomes, and "Ask, Don't Tell" invariants.

---

## Part II: Domain Shards, Registry, and Transport Separation
- **Chapter 4: Carving `grpc-transport` From Workshop Glue**
  - Separating reusable transport mechanics (`grpc-transport`) from thin workshop adapters (`common-grpc`).
  - Enforcing one-way dependency rules and eliminating `LoosePackageCoupling`.
- **Chapter 5: Shards, Registration, and Routing Boundaries**
  - Building `registry`, `inventory-server`, and `inventory-client` seams without hardcoding shard assumptions into `grpc-transport`.
- **Chapter 6: Streams, Deadlines, and Backpressure**
  - Surviving slow consumers with bounded in-flight capacity, deadlines, and deterministic stream tests.

---

## Part III: Durability, Retries, and Security
- **Chapter 7: Idempotency and Surviving Restarts**
  - Append-only journal replay, snapshot recovery, and why naive retries cause double deductions.
- **Chapter 8: Graceful Draining and `SmartLifecycle` Ordering**
  - Coordinating shutdown hooks, flushing persistence, deregistering heartbeats, and preventing Netty close-race failures.
- **Chapter 9: TLS 1.3 and mTLS Without Ceremony**
  - Opt-in security profiles, certificate and trust validation on startup, and keeping local/CI defaults ergonomic.

---

## Part IV: Observability, Drills, and the htmx Front Door
- **Chapter 10: Metadata, MDC Hygiene, and Transport SLIs**
  - Propagating `correlationId` and W3C `traceparent`, clearing `MDC` in `finally` blocks, and recording low-cardinality Micrometer metrics.
- **Chapter 11: Smoke Tests, Chaos Drills, and Quality Gates**
  - Container and Kubernetes smoke checks, failover and drain rehearsals, and treating PMD and JaCoCo thresholds as design tutors.
- **Chapter 12: Wiring the htmx Client (Capstone Challenge)**
  - Connecting a thin browser client to the finished gRPC-Java backend and running a full cleanroom verification pass.

---

## Appendix
- **Appendix A: Authoring Transparency and the Meta-Workflow**
  - How the reference `grpc-inventory-workshop` repository is maintained using explicit architectural rules, independent audits, and continuous integration gates.
