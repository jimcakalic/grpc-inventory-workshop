# Preface

::: {.preface-text}
Most technical books begin with a finished architecture and ask you to admire it. *Suiren* began the opposite way—from watching real engineers, real teams, and real AI coding agents collide with distributed systems complexity, and then stripping the problem down until the essential boundaries could actually be taught.

## Where This Book Came From

*Suiren* did not emerge as an abstract exercise in gRPC syntax or a nostalgia piece about object-oriented design. It grew out of three converging lines of work:

1. **Unary-style communication over bidirectional streaming.** Building request/response semantics on top of a persistent, bidirectional gRPC stream forces you to confront what tidy local method calls hide: socket and kernel buffering, HTTP/2 framing, flow control, deadlines, head-of-line effects, and the ambiguity of a lost reply. You cannot pretend the network is reliable when you are managing the stream yourself.
2. **Schema-driven gRPC code generation.** Building an `openapi-generator`-style tool to emit resilient, idiomatically object-oriented Java 21 clients and servers from `.proto` contracts exposes a second hard lesson: generated wire types will happily infect an entire codebase if you let them. Good boundaries—anti-corruption layers, immutable values, explicit failure outcomes, and automated build gates—have to be designed into the seam, not bolted on afterward.
3. **Mentoring a senior capstone team from a cleanroom specification.** Combining aspects of both efforts into a minimized, cleanroom set of requirements for a team of college seniors proved to be the real test of clarity. It revealed which concepts can be absorbed early, where cognitive overload hits when too many modules arrive at once, and why engineers need a deliberate progression rather than a five-module drop on day one.

Those three roots explain why this repository starts so small. Dropping a learner directly into the full multi-module **`grpc-inventory-workshop`** teaches survival, not architecture. Instead, **`suiren-starter`** (`org.suiren`) begins as a single Maven module with one `.proto` contract, one pure domain outcome, one adapter stub, and one failing contract test. Every piece you add from Chapter 1 through Chapter 12 is a deliberate step back toward that battle-tested lineage.

## Why *Suiren* Exists Now

The name *Suiren* (燧人) recalls the mythological figure who brought the discipline of making fire—turning a dangerous force into a usable craft. Today, AI coding agents give us remarkable speed, but speed is not an architecture. An agent can generate or alter dozens of files in minutes, repeating a misplaced business rule or a broken concurrency assumption at machine speed.

This book rests on a practical conviction: **object-oriented design can help people guide AI-assisted engineering**, not just organize code for human readers. The following are reasons to try that approach and evaluate it in your own work, not measurements of agent performance established by this book.

* **Small, cohesive objects** can bring a rule and the state it governs closer together, giving an agent a more focused context and a reviewer a more localized change. An agent may still need distant callers and cross-object invariants.
* **Explicit types and boundaries**—validated `record` values, `sealed` outcomes, and adapter seams—can make invalid inputs or wire-type leakage into `org.suiren.domain` easier to spot. A record is only shallowly immutable, and types do not prove the rule itself.
* **Polymorphism for the Open–Closed Principle** can localize a real variation behind an existing contract rather than duplicating selection logic in callers. An inadequate contract still needs an explicit revision; a speculative interface may only add indirection.
* **Automated feedback** can steer an edit–verify loop. The original starter has JUnit contract tests and a configured PMD check, including cyclomatic complexity; its JaCoCo configuration produces a report, not a threshold gate. Chapter 1 adds a measured coverage floor in the reader's copy, while the reference workshop has its own PMD and JaCoCo checks. Other measures, such as cognitive complexity, LCOM4, and afferent/efferent coupling, are optional investigations unless a suitable analyzer and rules are actually configured.

None of these practices eliminate the need for human judgment. Good names, shallow immutability, and green metrics are signals, not proofs; gaming a threshold can make a design worse. The engineer still owns the invariants, the trade-offs, the review, and the code that ships.

## How This Book Approaches the Journey

*Suiren* uses a **lecture-first, cleanroom progression** with a **gradual release of responsibility**:

* **Before you code,** *Technical Requirements & Environment Setup* gets Java 21, Maven 3.9+, Git, and your baseline failing build in place.
* **In Chapters 1–3,** the guidance is intentionally prescriptive—step-by-step walkthroughs paired with visual primers on buffering, TCP, HTTP/2, gRPC deadlines, `.proto` seams, and *Ask, Don't Tell* encapsulation.
* **In Chapters 4–12,** the training wheels come off. You still get the **Distilled Mechanics**, architecture diagrams, invariants, and *Appendix B* reasoning guide, but you design and verify the implementation yourself—whether writing by hand or pairing with an AI agent inside clear guardrails.

The goal is not merely to get `mvn verify` green once. It is to learn to build distributed Java systems that people—and the agents collaborating with them—can understand, verify, and safely change. The inventory mesh is the vehicle, while the *discipline* is what I hope you will take to their next project.
:::