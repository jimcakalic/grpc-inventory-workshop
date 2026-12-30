# Junie Engineering & Architectural Guidelines

## 1. Core Technology & Runtime
- **Java Version:** Java 21 (use records, sealed interfaces, pattern matching, and virtual threads).
- **Framework:** Spring Boot 4.2.1 (`spring-boot-starter-web`, `spring-boot-starter-actuator`, `spring-boot-starter-log4j2`).
- **gRPC Wiring:** Wire `io.grpc.Server` and `io.grpc.ManagedChannel` explicitly via Spring `@Configuration` and `SmartLifecycle` beans. Do **not** use third-party gRPC Spring Boot starters that hide `NameResolver`, `LoadBalancer`, or `StreamObserver` plumbing.
- **No Lombok:** Lombok is strictly prohibited everywhere in production and test code.
- **Logging:** Use SLF4J 2 (`org.slf4j.Logger` / `LoggerFactory`) backed by Log4j2. Declare `private static final Logger LOG = LoggerFactory.getLogger(...);`.
- **Metrics & Observability:** Expose Micrometer metrics via `/actuator/prometheus`. Track RPC latencies, active streams, per-pod request distribution, retry counts, and `ABORTED`/`UNAVAILABLE` rates.
- **Chaos Engineering:** Configure `de.codecentric:chaos-monkey-spring-boot` (`4.0.0`) with `@Component` and `@Service` watchers exposed via Actuator endpoints.

## 2. Object-Oriented Design & Clean Code Rules
- **Ask, Don't Tell:** Encapsulate state and behavior together. Avoid JavaBean getters and setters on domain and service objects. Objects must execute domain actions when asked rather than exposing internal fields for callers to inspect and manipulate.
- **Records as Mementos:** Use immutable Java `record`s strictly as data carriers/mementos when crossing architectural boundaries (e.g., mapping Protobuf messages to domain snapshots or rendering UI view models). Validate invariants in compact constructors (`Objects.requireNonNull`, bounds checks throwing `IllegalArgumentException`).
- **Immutability & SOLID:** Favor `final` classes and `final` fields, constructor injection exclusively (no `@Autowired` on fields), small cohesive classes (Single Responsibility), and composition over inheritance.
- **No Technical Prefixes:** Never prefix interfaces with `I` or classes with `C` (e.g., `InventoryStore` and `InMemoryInventoryStore`).
- **Zero Utility / Helper Classes:** Static utility classes (`*Utils`, `*Helper`, `*Common`) are strictly forbidden. Extract cohesive domain collaborator objects instead.
- **Terminology Discipline:** Use precise failure wording in code, comments, logs, tests, and documentation; prefer `"application termination"`, `"process failure"`, or `"stream interruption"` for the prohibited abrupt-failure concept.

## 3. Static Analysis & Testing Quality Gates
- **PMD Enforcement:** `mvn verify` runs `maven-pmd-plugin` with `failOnViolation=true`. Refactor high cyclomatic/cognitive complexity methods into small collaborator objects.
- **Unit Test Coverage (JaCoCo):** All hand-written classes (excluding generated Protobuf stubs) must meet **100% class coverage** and **>= 95% instruction and branch coverage** using JUnit 5 (`org.junit.jupiter`), Mockito, and `grpc-testing` (`InProcessServerBuilder` / `InProcessChannelBuilder`).
- **No Reflection in Tests:** Never use reflection to invoke private methods. Extract complex logic into package-private or public methods on dedicated collaborator classes.

## 4. Documentation Standards
- Provide `package-info.java` files for every Java package.
- Write thorough Javadocs on every interface, class, record, and public method explaining architectural intent, thread-safety guarantees, and gRPC lifecycle behavior.
- **Code Blocks:** All fenced code blocks in Suiren documentation must render with left-gutter line numbers (`numberLines` / CSS `source-line` counters), a vertical divider rule, and IntelliJ Light Theme print styling via WeasyPrint.
