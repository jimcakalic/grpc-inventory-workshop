# Appendix C: Principles and Practices

This appendix is a reference for ideas taught in the chapters, not a substitute for their examples, exercises, or qualifications. Read the relevant chapter first; use these alphabetized entries to revisit a definition, compare related ideas, or locate a trade-off. The principles are design aids rather than laws that automatically produce good software. A metric, type, or pattern is evidence or a constraint—not proof that a business or distributed-systems guarantee holds.

Each entry points back to the chapters where the idea is developed. Appendix D annotates the cited books, papers, standards, and technical documentation for readers who want to study a topic further. Chapter-level citations remain at the point where each source is first useful.

### Afferent Coupling ($C_a$)

The incoming dependencies of a class or package: how many other components depend on it, according to the scope and rules of a particular measurement. A high value at a central seam such as `InventoryClient` or `LookupOutcome` can mean a change has a wide blast radius. It can also be evidence that the seam is useful and stable; the count alone does not say whether the design is wrong. Before changing such a contract, identify its consumers, including those outside the analyzed code, make the contract change deliberate, and run tests that cover affected callers. Martin's category-level $C_a$ counts outside classes; the cited JDepend report counts other packages. Record the analyzer, version, scope, and exclusions before comparing values. See [Chapter 1](070-chapter-01.md), [Chapter 11](200-chapter-11.md), and Martin's metrics paper in [Appendix D](280-appendix-d-annotated-bibliography.md#martin-1994).

### Aggregate

A domain consistency boundary that owns state and enforces the invariants assigned to it. In the book's single-SKU example, `InventoryItem` checks that a reservation's SKU matches its own identity and that the requested quantity is available before changing the balance. An aggregate is not automatically thread-safe, transactionally durable, or a boundary for every rule spanning multiple SKUs. Those guarantees need their own coordination design. See [Chapter 3](090-chapter-03.md), [Chapter 5](120-chapter-05.md), and [Chapter 6](130-chapter-06.md); see also Evans in [Appendix D](280-appendix-d-annotated-bibliography.md#evans-2003).

### Anti-Corruption Layer (ACL)

A boundary adapter that translates one model into another so that an external representation does not dictate the internal domain vocabulary. For inventory, a server adapter can validate a generated `ReserveStockRequest`, construct a domain `ReserveCommand`, and map the domain outcome back to a reply. The client performs the reverse translation for its outbound request and inbound response. An ACL costs code and can involve lossy mappings; use it where the models genuinely differ, document those losses, and do not claim that a schema-compatible wire message necessarily has the intended business meaning. See [Chapter 2](080-chapter-02.md) and Evans in [Appendix D](280-appendix-d-annotated-bibliography.md#evans-2003).

### At-Most-Once Attempt Policy

An application can choose to make one call and never issue an application-level retry. That avoids retries initiated by that policy, but it does not ensure the request reaches or completes at the server, and a transport library may have its own transparent-attempt behavior. The caller trades away some opportunity for progress; it does not obtain proof of one delivery or one state effect. Distinguish application calls, RPC attempts, handler execution, and business effects. See the [Part II foundations](100-part-ii-foundations.md), [Chapter 4](110-chapter-04.md), and RFC 9110's narrower HTTP-method definition in [Appendix D](280-appendix-d-annotated-bibliography.md#ietf-rfc-9110).

### Backpressure and Bounded Work

Backpressure is a way for a slower consumer to constrain or signal the pace of a producer. It is not a synonym for “the stream is memory-safe.” A system must account for each buffer it owns: pending frame correlations, queued application messages, serialized bytes, materialized result lists, and transport buffers. A count limit such as `maxInFlight` bounds entries, not bytes or remote work already submitted. Define a capacity and a saturation policy at each application-owned queue, and distinguish transport signals from application limits. See the [Part III foundations](140-part-iii-foundations.md) and [Chapter 9](170-chapter-09.md); gRPC's guidance and Java APIs are annotated in [Appendix D](280-appendix-d-annotated-bibliography.md#grpc-authors).

### Bounded Retry Budget and Jitter

A retry budget limits attempts or elapsed time; exponential backoff increases the delay after repeated failures, while jitter varies delays so many clients are less likely to retry in synchrony. The delay, next attempt, and processing time must fit the original operation's deadline. Retry only statuses and operations whose semantics permit it, preserve the same logical command identity, and avoid treating reconnection as replay. No universal attempt count or delay fits every service. See [Chapter 4](110-chapter-04.md) and the gRPC retry references in [Appendix D](280-appendix-d-annotated-bibliography.md#grpc-authors).

### Cognitive Complexity

A heuristic for how difficult control flow may be to understand. It assigns increments to breaks in linear flow and, in many cases, additional increments for nesting; the exact rules depend on the analyzer and version. A reservation method with nested stock checks, retry handling, and response mapping may be harder to follow than one in which those responsibilities are clearly separated. A warning invites the team to inspect the code, not to manufacture a lower score by extracting meaningless methods. The number cannot establish actual human comprehension or correctness. See the [Introduction](040-intro-agents-and-objects.md#srp-driven-sizing-and-structural-oo-metrics), [Chapter 11](200-chapter-11.md), and Campbell in [Appendix D](280-appendix-d-annotated-bibliography.md#campbell-2023); compare [Cyclomatic Complexity](#cyclomatic-complexity).

### Cohesion

Cohesion describes how closely the responsibilities inside a component belong together. A component that changes for one related reason is generally easier to explain and test than one that mixes reservation rules, Protobuf conversion, journal writes, and logging. [LCOM4](#lcom4-lack-of-cohesion-of-methods) can point to disconnected groups within a class, but a score is an invitation to inspect responsibilities, not an automatic instruction to split it. A class can have one connected method graph and still have several reasons to change. See the [Introduction](040-intro-agents-and-objects.md#srp-driven-sizing-and-structural-oo-metrics) and [Chapter 11](200-chapter-11.md).

### Command

A command records an intention to change state, for example “reserve three units of `SKU-42` for order `order-17`.” It is not the same thing as a snapshot of current stock or an outcome describing what the aggregate decided. A command record can validate facts intrinsic to the request, such as a nonblank key and positive quantity; the state owner still checks facts that depend on current state, such as available stock and SKU ownership. A Java record is only shallowly immutable if one of its components is mutable.

Gamma and colleagues' **Command** pattern encapsulates a request as an object, commonly with an operation that executes it through a receiver. The book's data-only `ReserveCommand` shares the idea of representing a request as a value, but the inventory item performs the decision; the record is not necessarily an implementation of that pattern. See [Chapter 2](080-chapter-02.md), [Chapter 3](090-chapter-03.md), and Gamma et al. in [Appendix D](280-appendix-d-annotated-bibliography.md#gamma-1994).

### Coupling

Coupling describes dependencies between components. Some dependencies are necessary; the design question is whether they point across an intentional boundary and whether a change forces unrelated components to change. In this book, generated Protobuf and gRPC types belong at transport adapters rather than in `org.suiren.domain`. Coupling measures are scope-dependent, and low counts do not guarantee a good design: a stable, explicit dependency can be safer than a hidden dependency. See [Chapter 1](070-chapter-01.md), [Chapter 2](080-chapter-02.md), and the [Introduction](040-intro-agents-and-objects.md#srp-driven-sizing-and-structural-oo-metrics).

### Cyclomatic Complexity

A control-flow measure based on the number of linearly independent paths through a program's flow graph. For a simple method with one `if` deciding whether stock is sufficient, the graph has two independent paths; additional decisions can increase the measure. It helps identify decisions and test cases worth investigating, but it is not the total number of possible executions, a count of bugs, or proof that tests cover the business invariant. Tool rules for language constructs and thresholds vary. See the [Introduction](040-intro-agents-and-objects.md#srp-driven-sizing-and-structural-oo-metrics), [Chapter 11](200-chapter-11.md), and McCabe in [Appendix D](280-appendix-d-annotated-bibliography.md#mccabe-1976); compare [Cognitive Complexity](#cognitive-complexity).

### Deadline

A deadline limits how long a caller is willing to wait for an operation. It is not a reservation rollback, a server-side transaction boundary, or evidence that the server stopped working. When a deadline expires without a reply, the request might not have arrived, might still be processing, or might already have changed state. For a multiplexed stream, the RPC deadline and an application's per-frame waiting deadline are different scopes. Use the remaining budget when retrying, and define how ambiguous writes are recognized. See the [Part I foundations](060-part-i-foundations.md), [Chapter 1](070-chapter-01.md), and [Chapter 9](170-chapter-09.md); gRPC's deadline guidance is in [Appendix D](280-appendix-d-annotated-bibliography.md#grpc-authors).

### Dependency Inversion Principle (DIP)

High-level policy should not be forced to depend directly on low-level implementation details; both sides should meet at a contract appropriate to the responsibility. An inventory workflow can depend on an `InventoryStore` contract rather than a concrete file implementation, while adapters translate external messages at the edge. The principle does not require an interface for every class or make a poor contract safe. Add a seam for a real boundary or variation, not speculative future flexibility. See [Chapter 2](080-chapter-02.md), [Chapter 12](210-chapter-12.md), and Martin in [Appendix D](280-appendix-d-annotated-bibliography.md#martin-2003).

### Efferent Coupling ($C_e$)

The outgoing dependencies of a component: the classes, packages, or frameworks it relies on under a defined measurement. High efferent coupling in a domain object can enlarge the context needed to understand it; importing generated gRPC messages into a stock aggregate is also a concrete boundary leak, regardless of the numeric score. Keep the domain dependent on business concepts and move protocol translation to adapters. Martin's category-level $C_e$ counts classes *inside* the category that depend on outside classes; the cited JDepend report counts other packages depended on. Neither is a universal count of dependency edges. Record the analyzer, version, scope, and exclusions, and check forbidden dependencies directly. See the [Introduction](040-intro-agents-and-objects.md#srp-driven-sizing-and-structural-oo-metrics), [Chapter 2](080-chapter-02.md), [Chapter 11](200-chapter-11.md), and Martin's metrics paper in [Appendix D](280-appendix-d-annotated-bibliography.md#martin-1994).

### Encapsulation

Encapsulation keeps state-changing decisions with the state whose invariants they protect. A caller asks an inventory item to reserve a quantity rather than reading a balance, subtracting in the service, and writing a new value through a setter. Encapsulation narrows the ordinary paths by which state can change; it does not prevent reflection, unsafe publication, concurrent races, or a mistaken rule inside the object. Pair it with validation and a suitable concurrency boundary. See [Chapter 3](090-chapter-03.md) and Parnas in [Appendix D](280-appendix-d-annotated-bibliography.md#parnas-1972).

### Explicit Failure Modeling

Represent outcomes with enough meaning for the caller to choose a policy. `InsufficientStock` is a business decision; `UNAVAILABLE` or a client deadline is an observation about communication. Replacing both with `null` or one undifferentiated boolean erases distinctions callers may need. A sealed hierarchy can constrain the known alternatives, but it does not force every caller to inspect the result; an exhaustive switch expression is where Java can check completeness. See [Chapter 1](070-chapter-01.md), [Chapter 3](090-chapter-03.md), and [Chapter 10](190-chapter-10.md).

### Fencing

Fencing prevents a former owner from continuing to mutate state after ownership has moved. A heartbeat TTL or registry removal only reports that renewal was not observed; it does not stop a paused or partitioned process. Safe ownership transfer requires a token, epoch, lease enforcement, or external mechanism checked at the state boundary. The workshop's stable shard IDs and local journal do not implement distributed fencing. See the [Part III foundations](140-part-iii-foundations.md) and [Chapter 8](160-chapter-08.md); Kleppmann's distributed-data discussion is annotated in [Appendix D](280-appendix-d-annotated-bibliography.md#kleppmann-2017).

### Flow Control

Flow control regulates message production and consumption in a transport direction. In gRPC-Java, inbound `request(n)` credits govern delivery to a receiving observer; outbound `isReady()` and its callback guide a producer's writes. They are distinct, and neither automatically limits every application queue, message size, or buffer below the observer. Track buffer ownership, bound application queues, and specify what happens at capacity. See the [Part III foundations](140-part-iii-foundations.md) and [Chapter 9](170-chapter-09.md).

### Idempotency

An operation is idempotent when repeating the same logical command has the same intended state effect as applying it once. It does not mean one network delivery, identical responses, or automatic exactly-once behavior. A server-side idempotency contract needs a key scope, stable command identity or fingerprint, a defined replay/conflict policy, a retention period, and a storage lifetime consistent with that promise. Stock state and the replay record must share an atomic commit boundary if a durable retry claim depends on both. The workshop's composite key suppresses matching successful commands but does not detect every changed-payload reuse as a conflict. See the [Part II foundations](100-part-ii-foundations.md), [Chapter 4](110-chapter-04.md), [Chapter 6](130-chapter-06.md), and RFC 9110's qualified relevance in [Appendix D](280-appendix-d-annotated-bibliography.md#ietf-rfc-9110).

### Information Hiding

Information hiding keeps decisions likely to change behind a stable boundary, so callers depend on what a component promises rather than how it implements that promise. `InventoryClient` can hide gRPC status handling from domain callers, while the domain can avoid generated wire types. Hiding an unstable or underspecified contract does not make it stable; the boundary and its behavior still need review and tests. See [Chapter 1](070-chapter-01.md), [Chapter 2](080-chapter-02.md), and Parnas in [Appendix D](280-appendix-d-annotated-bibliography.md#parnas-1972).

### Invariant

An invariant is a condition that must remain true across every permitted state transition, such as available stock never becoming negative. Identify its owner and the full operation that preserves it: validation, state check, and update must not be scattered across callers or separated by a race. Some invariants span multiple aggregates or services and need a larger protocol, transaction, or coordination mechanism. Types and tests help express and check selected cases; neither alone proves the invariant for all execution histories. See [Chapter 3](090-chapter-03.md), [Chapter 5](120-chapter-05.md), and [Chapter 6](130-chapter-06.md).

### LCOM4 (Lack of Cohesion of Methods) {#lcom4-lack-of-cohesion-of-methods}

LCOM4 examines relationships *within* a class, unlike coupling measures that examine dependencies between components. In a common formulation, methods form a graph: methods are connected when they access the same field or one calls the other. The metric counts disconnected groups of methods. A value of `1` means the measured graph is connected; a value above `1` identifies groups worth examining. For example, an inventory class whose reservation methods use stock fields while unrelated journal-management methods use separate file fields could form two groups. That may suggest separating responsibilities, but inspect the actual design before changing it.

Tools differ in their treatment of constructors, static methods, inherited members, calls, and classes without methods, so compare scores only under known definitions. Shared fields can connect unrelated responsibilities, and disconnected methods can still form a sensible abstraction. Neither `1` nor a higher value proves a design is good or bad; splitting merely to improve a score can make it worse. See [Cohesion](#cohesion), the [Introduction](040-intro-agents-and-objects.md#srp-driven-sizing-and-structural-oo-metrics), [Chapter 11](200-chapter-11.md), and Hitz and Montazeri in [Appendix D](280-appendix-d-annotated-bibliography.md#hitz-montazeri-1995).

### Linearization Point

The linearization point is the instant at which a concurrent operation can be treated as having taken effect atomically in a legal serial history. In the workshop's in-memory store, a per-SKU `ConcurrentMap.compute` transition provides the state update boundary. It does not make a multi-SKU operation atomic, coordinate another process, or guarantee a journal commit by itself. Durable mode must also order persisted snapshots before acknowledging changes. See [Chapter 5](120-chapter-05.md) and [Chapter 6](130-chapter-06.md); relevant Java memory-model documentation appears in [Appendix D](280-appendix-d-annotated-bibliography.md#oracle).

### Memento

A memento is a value that captures state for transfer, display, or controlled restoration without exposing ordinary mutation access to the state owner. An `InventorySnapshot` can carry SKU, balances, version, and update time across a store or persistence boundary. Its contents must be coherent and immutable enough for their use; a record containing a mutable collection is not deeply immutable without a defensive copy or immutable component. A memento is not a transaction and does not itself make persistence durable. See [Chapter 3](090-chapter-03.md), [Chapter 6](130-chapter-06.md), and Gamma et al. in [Appendix D](280-appendix-d-annotated-bibliography.md#gamma-1994).

### Open–Closed Principle (OCP)

The OCP encourages designs that can accommodate a real variation by adding an implementation behind a stable contract rather than repeatedly editing every caller. If an inventory workflow already depends on `InventoryStore`, an in-memory and a journal-backed implementation can be selected in application wiring. This does not mean “never edit existing code”: a wrong contract, new invariant, or changed business meaning calls for an explicit contract revision. Speculative abstractions can add more complexity than they remove. See the [Introduction](040-intro-agents-and-objects.md#interfaces-polymorphism-and-the-cost-of-change), [Chapter 2](080-chapter-02.md), and Martin in [Appendix D](280-appendix-d-annotated-bibliography.md#martin-2003).

### Ownership and Discovery

Ownership answers which logical shard is responsible for a key; discovery answers which current endpoint advertises that shard. Deterministic hashing works only while clients agree on the hash rule and topology. Registry membership, a healthy address, or a new shard count does not move state or fence the old writer. A topology change needs a state-transfer and ownership protocol. See the [Part III foundations](140-part-iii-foundations.md) and [Chapter 8](160-chapter-08.md).

### Polymorphism

Polymorphism lets callers use different implementations through a shared type, with the selected object's implementation providing the behavior. It can move variation out of repeated caller conditionals and localize change, supporting OCP where the variation is real. It is not merely a requirement to replace every `if` with an interface; unnecessary abstractions create indirection, and no implementation can satisfy an incorrect contract without revising it. See the [Introduction](040-intro-agents-and-objects.md#interfaces-polymorphism-and-the-cost-of-change) and Gamma et al. in [Appendix D](280-appendix-d-annotated-bibliography.md#gamma-1994).

### Record and Shallow Immutability

A Java record makes its component fields final and supplies data-oriented methods, but it does not recursively freeze referenced objects. A record containing a mutable `List` can still expose mutable state unless it copies or wraps the list appropriately. Validate component invariants in the compact constructor and choose immutable component values or defensive copies when sharing a memento. Immutability of a value also does not make the aggregate that created it safe for concurrent mutation. See [Chapter 3](090-chapter-03.md), [Chapter 5](120-chapter-05.md), and the Java documentation in [Appendix D](280-appendix-d-annotated-bibliography.md#oracle).

### Retry and Reconnection

A retry repeats a logical operation or attempt; reconnecting restores a transport session. Reopening a bidirectional stream does not decide which previously submitted frames should be resent, whether a state change took effect, or how duplicate commands are recognized. Keep transport reconnect policy separate from command identity and business retry policy. See [Chapter 4](110-chapter-04.md), [Chapter 8](160-chapter-08.md), and [Chapter 9](170-chapter-09.md).

### Sealed Outcome

A sealed interface limits the types that may implement an outcome, making the modeled alternatives visible. Java can check a switch expression for exhaustiveness when it covers the permitted variants, but a caller may ignore the value or provide a `default`. Adding a new outcome can expose callers that need revision; it does not prove that the outcome names or business rules are complete. See [Chapter 3](090-chapter-03.md) and [Chapter 11](200-chapter-11.md).

### Shotgun Surgery

Shotgun surgery is a change to one conceptual responsibility that requires edits scattered across many classes or callers. If every inventory caller chooses among storage implementations, adding a genuine storage option can require repeated conditional edits. A cohesive owner and a stable polymorphic contract can reduce that distribution, but a change that truly alters the contract may appropriately affect multiple consumers. See [Chapter 2](080-chapter-02.md), [Chapter 3](090-chapter-03.md), and Fowler in [Appendix D](280-appendix-d-annotated-bibliography.md#fowler-2018).

### Single Responsibility Principle (SRP)

The SRP asks that a component's responsibilities be grouped by the reasons they change. It can encourage focused methods and cohesive classes: an inventory decision need not also parse a wire message and write a journal file. That locality can improve comprehension, testing, and review for people and coding agents. It is not a line-count rule. Splitting one coherent thought into trivial methods to satisfy a metric can make the design harder to follow. See the [Introduction](040-intro-agents-and-objects.md#srp-driven-sizing-and-structural-oo-metrics), [Chapter 1](070-chapter-01.md), and Martin in [Appendix D](280-appendix-d-annotated-bibliography.md#martin-2003).

### Snapshot and Durability

A snapshot captures a state view; a durable commit is a claim about when that view has been persisted and what failures it can survive. For retry-safe inventory recovery, the product balances, version, and eligible idempotency records must be captured together. The current journal writes the temporary file through a stream and then forces a separately opened `FileChannel`; Java SE 21's local-storage guarantee for changes since that channel was created does not establish that the earlier stream writes were forced. This is a limitation of the stated guarantee, not evidence that data loss was observed. A temporary file and atomic move can help protect visible replacement, but filesystem, directory-entry, and power-loss guarantees depend on provider and storage behavior. A local restart test is not replication or cross-host failover evidence. See [Chapter 6](130-chapter-06.md) and the Java file APIs in [Appendix D](280-appendix-d-annotated-bibliography.md#oracle).

### Tell, Don't Ask (Ask, Don't Tell)

The phrase encourages asking the object that owns a rule to perform the decision instead of extracting its state and doing the work in a caller. `InventoryItem.reserve(command)` keeps the stock check and subtraction with the item. The phrase is a design heuristic, not a ban on queries, immutable snapshots, or a caller making its own decisions. It does not by itself provide thread safety or make a multi-object transaction atomic. See [Chapter 3](090-chapter-03.md).

### Verification Evidence

Tests, static analysis, coverage, metrics, and live drills answer different questions. A test establishes an asserted result for selected inputs and schedules; PMD evaluates configured rules; JaCoCo counts instrumented execution; a live drill observes one environment and topology. A passing signal is useful only when its scope is stated. Coverage is not assertion quality, a clean static report is not a proof of invariants, and a local recovery drill is not cross-host failover evidence. See [Part IV foundations](180-part-iv-foundations.md), [Chapter 11](200-chapter-11.md), and [Chapter 12](210-chapter-12.md).
