# Appendix D: Annotated Bibliography

This bibliography gathers resources cited in the chapters and introduction, along with sources that deepen Appendix C's reference entries, so readers can see what each source is useful for and where its guidance stops. It supplements—not replaces—the citations and reading lists placed beside the relevant teaching. Entries are alphabetized by author or publishing organization; multiple works from one organization are grouped together. Chapter references identify where the book applies each resource or its ideas. Online documentation is version-sensitive; check the current page and the Java, gRPC, or tool version used by your project before relying on an API detail.

### Angular authors

[What is Angular?](https://angular.dev/overview) introduces its framework, tools, and capabilities. Compare the version actually adopted, and design and test accessibility, security, and offline behavior for the application; the framework's feature list does not guarantee them. Relevant: [Chapter 13](220-chapter-13.md).

### Campbell, G. A. (2023) {#campbell-2023}

[*Cognitive Complexity: A New Way of Measuring Understandability*](https://www.sonarsource.com/docs/CognitiveComplexity.pdf), version 1.7. SonarSource.

Campbell specifies a heuristic for control-flow disruptions and nesting, useful when investigating a reservation method that is difficult to follow. This is the author's scoring model, not an objective proof that a particular person or agent understands the code; analyzer implementations and versions may differ. Relevant: [Introduction](040-intro-agents-and-objects.md#srp-driven-sizing-and-structural-oo-metrics), [Chapter 11](200-chapter-11.md), and [Appendix C](270-appendix-c-principles-and-practices.md#cognitive-complexity).

### Chaos Monkey for Spring Boot contributors

The versioned [4.0.0 endpoint](https://github.com/codecentric/chaos-monkey-spring-boot/blob/v4.0.0/chaos-monkey-spring-boot/src/main/java/de/codecentric/spring/boot/chaos/monkey/endpoints/ChaosMonkeyRestEndpoint.java), [partial-update DTO](https://github.com/codecentric/chaos-monkey-spring-boot/blob/v4.0.0/chaos-monkey-spring-boot/src/main/java/de/codecentric/spring/boot/chaos/monkey/endpoints/dto/AssaultPropertiesUpdate.java), [assault defaults](https://github.com/codecentric/chaos-monkey-spring-boot/blob/v4.0.0/chaos-monkey-spring-boot/src/main/java/de/codecentric/spring/boot/chaos/monkey/configuration/AssaultProperties.java), and [assault documentation](https://github.com/codecentric/chaos-monkey-spring-boot/blob/v4.0.0/chaos-monkey-docs/src/main/asciidoc/assaults.adoc) describe the library used in the workshop. Check the version and actual application configuration before using any control; source behavior does not prove a particular live experiment or make an unauthenticated endpoint safe to expose. Relevant: [Chapter 15](240-chapter-15.md).

### Evans, E. (2003) {#evans-2003}

*Domain-Driven Design: Tackling Complexity in the Heart of Software.* Addison-Wesley.

Evans provides a vocabulary for modeling a domain and protecting its concepts from external models. The book draws on the anti-corruption layer idea when it separates Protobuf requests from `org.suiren.domain` commands. It is a broad design text, not a gRPC or Protobuf implementation manual; the small reservation example here is an instructional adaptation, not a claim that every system needs all DDD patterns. Relevant: [Chapter 2](080-chapter-02.md), [Chapter 3](090-chapter-03.md).

### Fielding, R. T. (2000)

[*Architectural Styles and the Design of Network-based Software Architectures*, Chapter 5](https://roy.gbiv.com/pubs/dissertation/rest_arch_style.htm). Doctoral dissertation, University of California, Irvine.

Fielding derives REST as an architectural style with interacting constraints, providing context for the resource-oriented HTTP comparison in [Chapter 1](070-chapter-01.md). A JSON response or a particular HTTP endpoint alone does not establish that a whole architecture satisfies the style.

### Fowler, M. (2018) {#fowler-2018}

*Refactoring: Improving the Design of Existing Code* (2nd ed.). Addison-Wesley.

Fowler's catalog and discussion of refactoring help readers recognize and improve structures such as feature envy and shotgun surgery. Use the named smells as questions about responsibility and change distribution, not as labels that automatically prescribe a particular class split. The inventory examples illustrate the vocabulary; they do not prove that every conditional or long method should be refactored. Relevant: [Chapter 2](080-chapter-02.md), [Chapter 3](090-chapter-03.md).

### Gamma, E., Helm, R., Johnson, R., & Vlissides, J. (1994) {#gamma-1994}

*Design Patterns: Elements of Reusable Object-Oriented Software.* Addison-Wesley.

The book is a foundational catalog of object-oriented collaboration patterns, including Adapter, Command, Facade, and Memento. It helps explain why a gRPC adapter translates between generated wire values and domain outcomes, and why snapshots can cross a persistence boundary without exposing setters. Its Command pattern encapsulates an executable request; the book's data-only `ReserveCommand` is related but is not necessarily that pattern. Patterns are named solutions to recurring design contexts, not checklists; apply them only when their trade-offs fit the problem. Relevant: [Chapter 1](070-chapter-01.md), [Chapter 2](080-chapter-02.md), [Chapter 3](090-chapter-03.md), [Chapter 6](130-chapter-06.md), and [Appendix C](270-appendix-c-principles-and-practices.md#command).

### Goetz, B., Peierls, T., Bloch, J., Bowbeer, J., Holmes, D., & Lea, D. (2006)

*Java Concurrency in Practice.* Addison-Wesley.

This text develops the reasoning behind Java thread safety, publication, synchronization, and concurrent design. It offers deeper context for why a stock read-check-update must be atomic and why immutable snapshots are useful when shared. Its examples predate Java 21 and do not describe the workshop's particular `ConcurrentMap.compute` and persistence implementation; combine its general principles with current Java API documentation and tests. Relevant: [Chapter 5](120-chapter-05.md).

### gRPC Authors {#grpc-authors}

- [Core concepts, architecture and lifecycle](https://grpc.io/docs/what-is-grpc/core-concepts/). A high-level orientation to RPCs, channels, and streaming. It helps place the call in the transport stack, but it does not make a remote operation local or specify this book's inventory failure and retry policies. Relevant: [Introduction](040-intro-agents-and-objects.md), [Chapter 1](070-chapter-01.md).
- [gRPC-Web basics](https://grpc.io/docs/platforms/web/basics/). Introduces a browser integration using generated client code and a compatible proxy in its example. Browser and streaming support depend on the chosen implementation and infrastructure; the workshop's htmx dashboard uses its own HTTP adapter. Relevant: [Chapter 1](070-chapter-01.md) and [Chapter 13](220-chapter-13.md).
- [Authentication](https://grpc.io/docs/guides/auth/). Introduces gRPC transport security and authentication options; the workshop's certificate authorities, peer names, mTLS policy, and application authorization still require explicit configuration. Relevant: [Chapter 14](230-chapter-14.md).
- [Deadlines](https://grpc.io/docs/guides/deadlines/). Explains deadline propagation and why callers should bound work. Native gRPC deadlines propagate remaining time rather than requiring synchronized absolute clocks; a deadline still reports a wait limit, not whether a remote mutation committed. This differs from the workshop's application-defined epoch-millisecond field, which is checked once against server wall time. Relevant: [Introduction](040-intro-agents-and-objects.md), [Chapter 1](070-chapter-01.md), and [Chapter 9](170-chapter-09.md).
- [Flow control](https://grpc.io/docs/guides/flow-control/). Introduces pressure between streaming producers and consumers. Read alongside the Java API contracts and Chapter 9's distinction among inbound credits, outbound readiness, message sizes, and application-owned queues. Relevant: [Chapter 9](170-chapter-09.md).
- [gRPC over HTTP/2](https://github.com/grpc/grpc/blob/master/doc/PROTOCOL-HTTP2.md). Specifies length-prefixed messages, HTTP/2 frames, headers, and status trailers; message and DATA-frame boundaries need not match. This wire protocol does not guarantee application execution or a particular channel's connection count. Relevant: [Chapter 1](070-chapter-01.md).
- [Performance Best Practices](https://grpc.io/docs/guides/performance/). Recommends reusing channels and describes how a channel can use zero or more HTTP/2 connections. Recommendations are workload- and version-sensitive, not a promise of a permanent connection. Relevant: [Chapter 1](070-chapter-01.md).
- [Retry](https://grpc.io/docs/guides/retry/). Describes gRPC retry configuration and behavior. It is transport policy, not an application idempotency or exactly-once effect contract; check the version-specific behavior of the deployed library. Relevant: [Chapter 4](110-chapter-04.md).
- [Status Codes](https://grpc.io/docs/guides/status-codes/). Describes gRPC status values and notes that the library can generate only some of them; the same code may also be returned by server application code. A status name therefore does not identify which timeout mechanism produced it, and an application error value inside a streaming message is not itself a terminal RPC status. Relevant: [Chapter 1](070-chapter-01.md) and [Chapter 9](170-chapter-09.md).

### gRPC-Java

The API references below define library-level contracts for the Java implementation. They are useful for checking callback, lifecycle, discovery, and builder behavior, but they do not define the workshop's business invariants or guarantee that every transport event has been tested by an in-process test.

- [`ClientCallStreamObserver`](https://grpc.github.io/grpc-java/javadoc/io/grpc/stub/ClientCallStreamObserver.html), [`CallStreamObserver`](https://grpc.github.io/grpc-java/javadoc/io/grpc/stub/CallStreamObserver.html), [`ServerCallStreamObserver`](https://grpc.github.io/grpc-java/javadoc/io/grpc/stub/ServerCallStreamObserver.html), and [`StreamObserver`](https://grpc.github.io/grpc-java/javadoc/io/grpc/stub/StreamObserver.html). Consult these together for callback, cancellation, readiness, and flow-control methods; a method-specific guarantee does not make all observer calls thread-safe. Relevant: [Chapter 9](170-chapter-09.md).
- [`LoadBalancer`](https://grpc.github.io/grpc-java/javadoc/io/grpc/LoadBalancer.html) and [`NameResolver`](https://grpc.github.io/grpc-java/javadoc/io/grpc/NameResolver.html). These APIs explain the extension points used to translate changing endpoint results into subchannels and picks. They do not provide the workshop's SKU ownership rule, topology agreement, or state migration. Relevant: [Chapter 8](160-chapter-08.md).
- [`ManagedChannelBuilder.disableRetry()`](https://grpc.github.io/grpc-java/javadoc/io/grpc/ManagedChannelBuilder.html#disableRetry()). The method documents disabling the channel's retry and hedging subsystem; distinguish this from a configured retry policy and from TCP retransmission. Confirm behavior against the gRPC-Java version in use. Relevant: [Chapter 4](110-chapter-04.md).
- [`Server`](https://grpc.github.io/grpc-java/javadoc/io/grpc/Server.html). The API describes server lifecycle and termination methods. In particular, a shutdown request and terminal transport completion are distinct events. Relevant: [Chapter 7](150-chapter-07.md).

### Hitz, M., & Montazeri, B. (1995) {#hitz-montazeri-1995}

[*Measuring Coupling and Cohesion in Object-Oriented Systems*](https://www.isys.uni-klu.ac.at/PDF/1995-0043-MHBM.pdf). Proceedings of the International Symposium on Applied Corporate Computing.

The paper examines object-oriented coupling and graph-based class cohesion, including connections among methods and shared state. It provides background for [Appendix C's LCOM4 discussion](270-appendix-c-principles-and-practices.md#lcom4-lack-of-cohesion-of-methods). Its graph model cannot determine the semantic responsibility of a class, and an analyzer's precise treatment of members and calls must be checked separately. Relevant: [Introduction](040-intro-agents-and-objects.md#srp-driven-sizing-and-structural-oo-metrics).

### htmx authors

[htmx documentation](https://htmx.org/docs/) and [SSE extension documentation](https://htmx.org/extensions/sse/). These explain HTML-driven requests and event-stream enhancement; compare the deployed version and extension with the examples, since the preview and workshop use different versions. Neither defines the inventory feed's freshness or retention contract. Relevant: [Chapter 13](220-chapter-13.md).

### IETF (2022) {#ietf-rfc-9110}

[RFC 9110: HTTP Semantics, §9.2.2](https://www.rfc-editor.org/rfc/rfc9110.html#section-9.2.2).

This section defines idempotency for HTTP methods in terms of intended effect, which provides a useful contrast with repeated network delivery or identical response bytes. The wider RFC also specifies HTTP methods, statuses, and representation semantics for the resource-oriented comparison in [Chapter 1](070-chapter-01.md). It specifies HTTP semantics, not an inventory gRPC key store; the book uses it as an analogy and states the application-level key, scope, conflict, retention, and replay contract separately. Relevant: [Chapter 4](110-chapter-04.md).

### JaCoCo Authors

[JaCoCo Documentation](https://www.jacoco.org/jacoco/trunk/doc/).

The documentation describes bytecode instrumentation, report counters, and build checks. It is the reference for interpreting execution ratios, not evidence that a test asserted the right inventory balance. The fresh starter's report-only configuration and the workshop reactor's thresholds are different project configurations, described in the chapters. Relevant: [Part IV foundations](180-part-iv-foundations.md), [Chapter 11](200-chapter-11.md).

### JDepend report example (2014) {#jdepend-report}

[JDepend Report Metrics](https://www.mojohaus.org/jdepend-maven-plugin/examples/jdepend-report.html), MojoHaus Maven plugin example, version `1.0.0` as displayed on the report page.

This example defines $C_a$ and $C_e$ as counts of other packages, illustrating why analyzer conventions differ from Martin's class-based category counts. The displayed version identifies the example report, not a recommendation to install that historical plugin or a claim about a particular JDepend engine version. This book does not configure or run it; check the chosen analyzer's version, bytecode support, input scope, and exclusions before using its results. Relevant: [Introduction](040-intro-agents-and-objects.md#srp-driven-sizing-and-structural-oo-metrics) and the coupling entries in [Appendix C](270-appendix-c-principles-and-practices.md).

### Kleppmann, M. (2017) {#kleppmann-2017}

*Designing Data-Intensive Applications.* O'Reilly Media.

Kleppmann's text gives a broad treatment of distributed data, replication, partitioning, and the limits of coordination. It is useful when reasoning about stale ownership views, state movement, and why local persistence is not replicated failover. It is not a specification for the workshop's registry or a substitute for a concrete fencing protocol. Relevant: [Chapter 4](110-chapter-04.md), [Chapter 8](160-chapter-08.md).

### Kubernetes Authors

[Kubernetes Concepts](https://kubernetes.io/docs/concepts/) and its documentation for workloads, Services, probes, images, and [Secrets](https://kubernetes.io/docs/concepts/configuration/secret/) explain the orchestration vocabulary in [Chapter 14](230-chapter-14.md). Behavior and operational requirements depend on cluster version and configuration; controllers and persistent volumes do not automatically provide application-level fencing or replication. Secrets require appropriate access controls and encryption-at-rest configuration.

### Martin, R. C. (1994) {#martin-1994}

[*OO Design Quality Metrics: An Analysis of Dependencies*](https://condor.depaul.edu/dmumaugh/OOT/Design-Principles/oodmetrc.pdf), October 28, 1994.

Martin defines category-level afferent coupling as outside classes depending on the category, and efferent coupling as classes inside it that depend on outside classes. The paper relates those counts to dependency management and abstractness, but its proposed design pattern and metrics are a lens, not proof of maintainability or agent performance. Tool conventions may count packages or dependency targets instead; compare only with the analyzer, version, inputs, and counting scope stated. See also the [JDepend report example](#jdepend-report). Relevant: [Introduction](040-intro-agents-and-objects.md#srp-driven-sizing-and-structural-oo-metrics) and the coupling entries in [Appendix C](270-appendix-c-principles-and-practices.md).

### Martin, R. C. (2003) {#martin-2003}

*Agile Software Development, Principles, Patterns, and Practices.* Pearson.

Martin's book develops object-oriented design principles and patterns, including SRP and DIP as used in the early adapter and domain-boundary examples. Treat the principles as prompts for examining reasons to change and dependency direction, not as mechanical instructions to maximize interfaces or minimize every class. For the distinct class-count conventions behind the coupling discussion, see his [1994 metrics paper](#martin-1994). Relevant: [Chapter 1](070-chapter-01.md), [Chapter 2](080-chapter-02.md), [Chapter 4](110-chapter-04.md), [Chapter 6](130-chapter-06.md).

### McCabe, T. J. (1976) {#mccabe-1976}

“[A Complexity Measure](https://doi.org/10.1109/TSE.1976.233837).” *IEEE Transactions on Software Engineering*, SE-2(4), 308–320.

McCabe introduces the graph-based measure behind cyclomatic complexity, helping readers reason about independent control-flow paths and test planning. The metric does not enumerate every execution or prove that a reservation's behavior is correct; modern analyzers may count language constructs differently. The publisher page may require access to the full paper. Relevant: [Introduction](040-intro-agents-and-objects.md#srp-driven-sizing-and-structural-oo-metrics), [Chapter 11](200-chapter-11.md), and [Appendix C](270-appendix-c-principles-and-practices.md#cyclomatic-complexity).

### MDN Web Docs

[Using server-sent events](https://developer.mozilla.org/en-US/docs/Web/API/Server-sent_events/Using_server-sent_events) and the [form element](https://developer.mozilla.org/en-US/docs/Web/HTML/Element/form) introduce browser behavior behind the examples in [Chapter 13](220-chapter-13.md). They describe web-platform mechanisms, not the workshop's polling, recovery, or bounded-history policy.

### Micrometer Authors

[Micrometer Reference](https://docs.micrometer.io/micrometer/reference/).

The reference describes Micrometer's meter model and integrations, useful for understanding counters, gauges, timers, and registry exposition. It does not prescribe the workshop's meter names, tag values, cardinality cap, or the meaning of its inventory-specific retry counter; those are application contracts documented in Chapter 10. Relevant: [Part IV foundations](180-part-iv-foundations.md), [Chapter 10](190-chapter-10.md).

### NATO Science Committee (1968)

[*Software Engineering: Report of a Conference Sponsored by the NATO Science Committee*, Garmisch, Germany, 7–11 October 1968](https://www.cs.uni.edu/~wallingf/teaching/172/resources/nato1968.pdf).

This historical report is a primary-era record of practitioners' discussion about software engineering challenges and more systematic approaches. The introduction uses it as evidence that the community was discussing a broad engineering problem; it should not be read as documenting one universally agreed cause or one solution, nor as proving a direct, simple origin story for object-oriented programming. Relevant: [Introduction](040-intro-agents-and-objects.md).

### OpenSSL Authors

[OpenSSL `verify`](https://docs.openssl.org/3.0/man1/openssl-verify/) documents certificate verification and name checks used in [Chapter 14](230-chapter-14.md); use the manual for the installed version. Successful verification of one certificate is not a production key-management or authorization policy.

### Oracle {#oracle}

These Java SE and tutorial materials provide language, library, and memory-model details that can be checked against the Java version used by the examples. The language and API specifications define behavior more precisely than a general design text; they do not establish that the application's synchronization or persistence protocol is correct.

- [Java Language Updates: Records and Sealed Classes](https://docs.oracle.com/en/java/javase/21/language/). Use for Java 21 syntax and language behavior; shallow record immutability and domain validation still require design decisions. Relevant: [Chapter 3](090-chapter-03.md).
- [The Java Tutorials: Concurrency](https://docs.oracle.com/javase/tutorial/essential/concurrency/). A learning-oriented introduction to Java concurrency concepts. It is not a Java 21 API specification and does not cover every detail of the workshop implementation. Relevant: [Chapter 5](120-chapter-05.md).
- [Virtual Threads (Java 21)](https://docs.oracle.com/en/java/javase/21/core/virtual-threads.html) and [`StandardSocketOptions.TCP_NODELAY` (Java SE 21)](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/net/StandardSocketOptions.html#TCP_NODELAY). These describe Java's lightweight threads and TCP socket option; neither establishes workload performance or the workshop's transport lifecycle. Relevant: [Chapter 7](150-chapter-07.md).
- [`ConcurrentHashMap` (Java SE 21)](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/concurrent/ConcurrentHashMap.html). Defines operations and guarantees of the concurrent map used for per-key transitions. A map's guarantees do not make a multi-call protocol or a mutable value graph atomic. Relevant: [Chapter 5](120-chapter-05.md).
- [`FileChannel` (Java SE 21)](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/nio/channels/FileChannel.html) and [`Files` (Java SE 21)](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/nio/file/Files.html). Consult for `force`, move options, and provider-specific filesystem behavior. `force` describes a local-storage guarantee for changes made since the channel was created; opening a new channel after writing through a separate stream does not establish that the earlier stream writes were forced. This is a limitation of the guarantee, not a report of observed data loss. These APIs do not promise that every remote volume, directory entry, or power-loss scenario is durable. Relevant: [Chapter 6](130-chapter-06.md).
- [The Java Language Specification, §17.4.5: Happens-before Order](https://docs.oracle.com/javase/specs/jls/se21/html/jls-17.html#jls-17.4.5). The normative Java Memory Model rule used to explain visibility through synchronization. It does not make unsynchronized compound state changes atomic. Relevant: [Chapter 5](120-chapter-05.md).

### Parnas, D. L. (1972) {#parnas-1972}

On the criteria to be used in decomposing systems into modules. *Communications of the ACM*, 15(12), 1053–1058.

Parnas's paper is a foundational argument for decomposing systems around design decisions likely to change, supporting information hiding and modular boundaries. The book applies that lens to separating domain policy from transport representation. It is a concise historical paper, not a recipe for a specific Java package layout. Relevant: [Chapter 1](070-chapter-01.md), [Chapter 3](090-chapter-03.md).

### PMD Authors

[PMD Documentation](https://pmd.github.io/pmd/).

The documentation explains PMD's analysis and rule configuration. The [PMD 7.7.0 design-rule reference](https://docs.pmd-code.org/pmd-doc-7.7.0/pmd_rules_java_design.html#cyclomaticcomplexity) describes the version used by default with the pinned starter's Maven PMD Plugin `3.26.0`; its `CyclomaticComplexity` rule and method threshold are selected in the starter ruleset. An omitted rule is not enforced, and a clean run does not prove business correctness or absence of concurrency defects. Relevant: [Part IV foundations](180-part-iv-foundations.md), [Chapter 11](200-chapter-11.md).

### Podman Authors

[Podman installation](https://podman.io/docs/installation) and the version-specific machine, build, and run documentation explain local engine setup, image construction, and port publishing in [Chapter 14](230-chapter-14.md). A successful local run does not establish Kubernetes image availability, multi-host failover, or production isolation.

### Principles of Chaos Engineering contributors

[*Principles of Chaos Engineering*](https://principlesofchaos.org/) introduces steady-state hypotheses and controlled experiments. Use it to frame an investigation, not as evidence that any particular system is resilient; the locally scoped safeguards in [Chapter 15](240-chapter-15.md) remain essential.

### Protocol Buffers Authors

[Language Guide (`proto3`)](https://protobuf.dev/programming-guides/proto3/).

The guide describes Protobuf schema syntax, field numbers, defaults, presence, and compatibility considerations. It is essential for wire-contract decisions, but wire readability does not prove semantic compatibility between independently deployed clients and servers. Use it with rollout tests and explicit boundary validation. Relevant: [Chapter 2](080-chapter-02.md).

[ProtoJSON Format](https://protobuf.dev/programming-guides/json/) specifies the JSON representation of Protobuf messages, including field names, default values, and unknown-field behavior. It is not a specification for all JSON APIs; check the deployed implementation's options and actual consumers before relying on compatibility. Relevant: [Chapter 2](080-chapter-02.md).

### React authors

[Start a New React Project](https://react.dev/learn/start-a-new-react-project) describes React project and framework options. It informs the [Chapter 13](220-chapter-13.md) comparison, not a claim that React automatically supplies offline operation or removes server-side responsibilities; review the versions and surrounding tooling selected by your team.

### Simula history resource

[Simula History](https://users.dcc.uchile.cl/~cgutierr/cursos/LP/SimulaHistory.html), an educational history page hosted in a University of Chile course site.

This is a concise orientation for the introduction's note that object-oriented language history predates the 1968 NATO conference. It is a secondary teaching resource, not a substitute for primary historical sources or a complete account of Simula's development. Relevant: [Introduction](040-intro-agents-and-objects.md).

### Spring Boot

[Externalized configuration](https://docs.spring.io/spring-boot/reference/features/external-config.html) explains configuration sources, JSON application properties, and environment-variable binding used by the optional [Chapter 14](230-chapter-14.md) TLS example. Binding and precedence should be checked against the deployed Boot version; a property source alone does not establish a successful TLS handshake.

### Spring Framework

[`SmartLifecycle` Javadoc](https://docs.spring.io/spring-framework/docs/current/javadoc-api/org/springframework/context/SmartLifecycle.html).

The Javadoc defines Spring's lifecycle callbacks, phase ordering, and auto-start behavior. It helps readers understand how the workshop orders listener and registration components, but phases alone do not serialize every resource race or make synchronous cleanup bounded. Consult the documentation matching the Spring Framework version in the application. Relevant: [Chapter 7](150-chapter-07.md).

### Thaler, D. G., & Ravishankar, C. V. (1998)

[*Using Name-Based Mappings to Increase Hit Rates*](https://www.microsoft.com/en-us/research/wp-content/uploads/2017/02/HRW98.pdf). The paper describes highest-random-weight mapping and its placement properties, informing the proposed rendezvous comparison in [Chapter 8](160-chapter-08.md). Its mapping assumes a consistent server list; it does not implement the workshop's routing or provide state migration and writer fencing.

### Thymeleaf Authors

[Using Thymeleaf: text and escaping](https://www.thymeleaf.org/doc/tutorials/3.1/usingthymeleaf.html#text-and-escaping) explains escaped template output used by the preview in [Chapter 13](220-chapter-13.md). Escaping is context-specific and does not by itself secure every URL, JavaScript context, or application route.

### W3C (2021)

[*Trace Context*, Level 1 Recommendation](https://www.w3.org/TR/2021/REC-trace-context-1-20211123/).

The specification defines the interoperable `traceparent` and `tracestate` headers and their validation and propagation rules. It helps distinguish trace-context propagation from creating spans, sampling decisions, or exporting a trace. A valid header alone does not make a tracing backend or prove that every intermediary preserves context. Relevant: [Part IV foundations](180-part-iv-foundations.md), [Chapter 10](190-chapter-10.md).
