# Chapter 11: Automated Architecture Gates (PMD, JaCoCo, and Tests)

*Part IV: Observability, Quality Gates & Capstone Synthesis*

::: lecture
## Learning Objectives

After this chapter, you should be able to read a Maven verification lifecycle, distinguish the starter's actual checks from the workshop's reactor gates, interpret class/instruction/branch coverage, and choose tests that establish behavior rather than merely execute lines.

## Lecture Notes: Evidence Has a Scope

An automated gate gives repeatable evidence about one declared property. JUnit can show that a particular input and schedule produced an asserted outcome. PMD can show that the configured static rules found no violations in analyzed source. JaCoCo can show which instrumented instructions and branches executed and whether configured ratios passed. None of those results means “the system is correct” without qualification.

### Distilled Mechanics: The Three Checks

* **Behavioral tests:** Assert the externally meaningful result and state change. For a reservation, checking that a result is non-null is weaker than asserting the remaining balance, version, status, and unchanged state on rejection. In-process gRPC tests verify the adapter and service path they construct; they do not simulate DNS, kernel buffers, TLS handshakes, or a remote host.
* **Static analysis:** PMD parses source and evaluates its selected rules. It can flag configured complexity, naming, design, or correctness patterns. It cannot infer every domain invariant or prove a race absent. `failOnViolation=true` makes reported violations fail the configured goal, but an omitted or excluded rule is not being checked.
* **Coverage:** JaCoCo instruments bytecode and counts execution. Its `CLASS` counter reports a class covered when some instrumented code from the class ran; it does not mean every method, line, or branch was tested. Instruction and branch percentages identify unvisited bytecode and decisions, not whether assertions captured the correct semantics.

![Figure 11.1: The workshop reactor runs tests first, then configured PMD and JaCoCo checks during verification.](../figures/ch11-quality-gates.svg)

### Worked Example: Executed Is Not Asserted

Imagine a test calls `reserve(2)` on stock 8 and checks only `assertNotNull(outcome)`. The aggregate can return `Reserved("SKU-42", 3)` after an incorrect subtraction and the test still passes. It may execute the success branch and contribute coverage, yet fail to establish the arithmetic invariant. A stronger test asserts the typed outcome, resulting snapshot, version increment, and no mutation for insufficient stock. A separate duplicate test confirms the retry path returns the defined duplicate result without a second state change.

The same principle applies to exceptions and concurrency. A test that only asserts “some exception” can pass for the wrong failure; a deterministic overlap test should assert accepted count, rejected count, and final stock. Coverage helps find a branch that no test reaches, but a branch hit by a weak assertion is not evidence that the branch's contract is correct.

![Figure 11.2: Executed lines can still lack meaningful behavioral assertions.](../figures/ch11-coverage-vs-assertions.svg)

### Reading Complexity Signals

Cyclomatic complexity measures independent paths in a control-flow graph: a simple reservation method with one decision between sufficient and insufficient stock has two. Additional decisions give a reviewer more paths to understand and give an agent more possibilities to consider and test. Cognitive complexity instead uses a heuristic that also penalizes nesting, seeking to flag control flow that may be harder to follow. The measures answer different questions; neither counts every execution, measures comprehension directly, or proves that stock remains valid. See [McCabe's paper](https://doi.org/10.1109/TSE.1976.233837) and [Campbell's specification](https://www.sonarsource.com/docs/CognitiveComplexity.pdf), annotated in Appendix D.

If a warning points to a method that validates a wire message, decides stock availability, and formats a reply, inspect whether those responsibilities belong at different boundaries. Moving translation to the adapter can clarify the stock decision and make focused tests easier to interpret. Do not divide a coherent method into trivial helpers merely to lower a score. A tool reports these signals only when the relevant metric or rule is configured; consult its version and ruleset rather than assuming the starter or workshop enforces every metric described here. Appendix C defines both complexity measures and LCOM4 in more detail.

For the pinned starter, inspect `config/pmd/ruleset.xml`: it selects `CyclomaticComplexity` with `methodReportLevel` set to `10`. Its POM selects Maven PMD Plugin `3.26.0`, which uses PMD `7.7.0` by default; the [versioned rule documentation](https://docs.pmd-code.org/pmd-doc-7.7.0/pmd_rules_java_design.html#cyclomaticcomplexity) explains that analyzer's counting and reporting properties. This is a rule in the configured PMD check, not a guarantee that every difficult method will be reported. The rule executes only if the build reaches it; the fresh starter's intentionally failing tests do not establish a passing check. The starter does not configure a cognitive-complexity, LCOM4, or $C_a$/$C_e$ gate. If you add an analyzer, record its version, scope, exclusions, and counting rules before comparing results with another report.

### Starter Configuration Versus Workshop Reactor

Do not copy the workshop's gate claim into the public starter's README. The public starter is one Maven module with group/artifact `org.suiren:suiren-starter:1.0.0-SNAPSHOT`. Its original PMD plugin has `failOnViolation=true`; JaCoCo prepares the agent and runs `report` at `verify`, but the original POM has no `check` execution or numeric threshold. On a fresh checkout, the three unchanged lookup tests fail first with `UnsupportedOperationException`. Since the test phase fails, the build does not reach a successful verify result or a passing JaCoCo report. In Chapter 1 you implement the lookup, add meaningful tests, and configure a measured instruction-coverage floor in your own copy. That learner-selected floor is not the published baseline or the workshop's three thresholds.

The reference workshop root is a Maven aggregator with six artifact modules: `proto`, `grpc-transport`, `common-grpc`, `registry`, `inventory-server`, and `inventory-client`. The root enables PMD `check` at `verify` with `failOnViolation=true`, imports the standard categories plus its project ruleset, and excludes generated sources. The JaCoCo plugin runs a `BUNDLE` check in each module with thresholds of 100% class coverage, 95% instruction coverage, and 95% branch coverage. Generated Protobuf classes are excluded; handwritten application and transport classes are not broadly excluded. A module that has no handwritten code should be interpreted by its actual counters, not by an invented test count.

The root custom ruleset excludes `LoosePackageCoupling` because no package/class coupling lists are configured; it leaves the other design rules enabled. That is a declared limit of the gate, not evidence that package coupling has been measured. A new coupling rule should either define meaningful allowed dependencies or remain an explicit review obligation; inventing lists only to suppress a warning would make the gate less honest.

| Repository | JUnit tests | PMD | JaCoCo |
| :--- | :--- | :--- | :--- |
| Fresh starter | Three Chapter 1 contract cases intentionally fail until the adapter is implemented | Enforced at verification with the starter ruleset | Report-only; no numeric check |
| Chapter 1 working copy | Original contract tests and learner-added behavior tests | Starter check remains enforced | Learner-selected instruction floor; generated Protobuf excluded |
| Workshop reactor | Tests run across the six artifact modules; generated contracts are exercised through adapters | Root `check` fails the build on configured violations | Per-bundle thresholds: 100% class, 95% instruction, 95% branch; generated Protobuf excluded |

### Bundle Thresholds: Read the Counters

The workshop JaCoCo check applies a `BUNDLE` rule to each artifact module. `BUNDLE` aggregates the included classes in that module; it is not one combined percentage that lets a strong module hide a weak one. The `CLASS` counter is a binary class-level measure: with a 100% threshold, every included hand-written class must execute some instrumented code. It does not assert that every method or line in each class ran. The `INSTRUCTION` counter counts executed bytecode instructions; the `BRANCH` counter counts executed outcomes of instrumented decisions such as `if` branches.

For example, suppose a module contains 20 included classes and all 20 have at least one executed instruction. It can meet the class threshold even if one class's rare error branch never ran. If the bundle has 10,000 instructions and 9,500 executed, it meets 95% instruction coverage; if it has 200 branches and 190 executed, it meets 95% branch coverage. Those ratios still say nothing about whether an assertion would catch a balance of 7 where the contract requires 8. Review the class and source reports to find the uncovered paths and then decide whether a meaningful test is missing.

Generated Protobuf stubs are excluded because they are mechanically generated and not the workshop's handwritten behavior. The exclusion is path-specific to generated code; it is not a blanket exemption for application classes. The `proto` module should be interpreted from its actual included class counter and rule configuration, not assumed to be a tested domain module. The root check is the authoritative pass/fail; individual HTML reports provide diagnostic detail.

Maven's lifecycle also changes what a failure proves. A test failure in `test` prevents a successful `verify` for that module, so PMD and JaCoCo executions bound later in the lifecycle have not passed for that run. With a multi-module reactor and `-fae`, Maven can continue other modules to collect more results, but the overall build remains failed. Record each module's state as passed, failed, skipped, or not reached instead of reporting only the tests that did finish.

### A Repeatable Verification Read

Use the same toolchain recorded by the project and run `mvn -B -fae clean verify` from the reactor root. `clean` removes prior reports, `test` runs the suite, and `verify` executes PMD and JaCoCo checks. `-fae` asks Maven to continue other modules after a module failure so the report is more complete, but the overall build remains failed. A screenshot of green test output is not enough: inspect the final reactor summary, the PMD result, the JaCoCo check for each handwritten module, and any warnings that change the meaning of the gate.

When a test fails, classify the failure before editing: compilation, an assertion, environment setup, or a static/coverage gate. Preserve the grading contract. Do not delete assertions, mark tests skipped, add broad suppressions, lower thresholds, or exclude a class to manufacture green output. Fix the behavior or explain why an intentionally red baseline is expected at that stage of the tutorial.

For a PMD finding, first investigate whether the reported code violates a useful rule. Refactor or correct a real violation rather than concealing it. A rule can also report a false positive, or a deliberately retained exception may be justified: record the specific reason and review the decision before using the narrowest applicable suppression. Rerun the configured check and confirm that unrelated findings remain visible. A documented, scoped exception is different from suppressing a real problem simply to make the gate pass. The [PMD suppression guidance](https://pmd.github.io/pmd/pmd_userdocs_suppressing_warnings.html) describes rule-specific alternatives to a broad `@SuppressWarnings("PMD")`.

### Choose the Boundary Before Claiming Evidence

An injected callback test can exercise correlation and a chosen ordering cheaply, without constructing a gRPC call. In `grpc-transport`, `StreamFrameMultiplexerTest` supplies an outbound `Consumer`, a mutable clock, and a mocked scheduler. The expiration test drives the captured callback itself and checks capacity and the timeout counter. That tells us about this multiplexer under the selected ordering; it does not show that a real network delivered a frame or that a server applied a mutation. A fake callback is a controlled stimulus, not an imitation of all scheduler behavior.

An in-process test adds a gRPC client, server, and the service or interceptors explicitly installed in that fixture, but still uses an in-memory transport. For example, `InventoryGrpcServiceTest` constructs an actual in-memory inventory store and service, installs client and server telemetry interceptors, and uses `InProcessServerBuilder` and `InProcessChannelBuilder` with direct executors. `recordsTransportMetersForAnInventoryServiceCallThroughConfiguredInterceptors` sends a `CreateProduct` call and asserts one client and one server call counter, plus one `ok` outcome on each side. The neighboring creation test asserts stock and duplicate behavior. Those assertions are evidence for their constructed service path, not proof that the deployed Spring application, discovery system, network, or Prometheus scrape is configured correctly.

At a different in-process boundary, `GrpcTelemetryInterceptorsTest.propagatesMetadataAndMdcAcrossUnaryAndBidirectionalCallsAndRecordsBoundedSlis` uses a small test service and checks responses, metadata, callback context, RPC meters, and selected active gauges after completion. Its direct executor gives a useful controlled arrangement; it is not representative evidence of all production thread scheduling. Likewise, the two-shard `InventoryClientSessionsTest` discussed in Chapter 9 uses an in-process fake service: it verifies the particular pending futures and response it asserts, not the behavior of two separately deployed inventory servers.

A real-network exercise answers different questions. The checked-in `scripts/container-smoke.ps1` starts a registry, three shards, and a client in containers, uses host `grpcurl` over published loopback ports directly to shard 0, and checks create, replenish, list, shard-0 deregistration, restart and idempotent replay. It checks the resulting available quantity remains 14 after replay. This provides a reproducible container/network path when run successfully; it is a graceful-stop and local-persistence drill, not a bidirectional late-response race, a remote multi-host or Kubernetes failover test, or evidence of replicated storage. The client reaches readiness, but these inventory RPCs are not sent through its shard sessions. The script's Prometheus checks are not a substitute for asserting every metric's meaning under every failure. Record the engine, prerequisites, output, and whether the drill actually passed rather than treating the existence of the script as a result.

**Question:** If an in-process test passes, can we infer that TLS, DNS, HTTP/2 socket behavior, and a remote host are healthy? **Answer:** No: the in-process transport does not exercise those boundaries. A separate appropriately configured network test is needed for each claim; even that only covers its setup and observed run. In particular, do not call the plaintext container smoke drill a TLS test. A green coverage gate is narrower still: it reports executed included bytecode and configured ratios, not transport fidelity or correct assertions.

### Reading a Quality Result as a Chain

For Junior Engineer Guide Lab 5, use Java 21 and Maven 3.9.16, then run the full reactor command below from the workshop root. First record the final reactor summary; for each module, identify whether tests passed and whether PMD and JaCoCo checks were reached and passed. Then inspect that module's `target/site/jacoco/index.html` for the bundle and class counters, and its PMD output/report for the configured rules. A report's existence from an earlier run is not proof of this run; `clean` removes prior build output before verification. A failure during tests cannot be promoted into a passing verify claim merely because a previous report is still available elsewhere.

```bash
mvn -B -fae clean verify
```

For a narrower investigation before the full gate, `mvn -B -fae -pl grpc-transport "-Dtest=StreamFrameMultiplexerTest,GrpcTelemetryInterceptorsTest" test` runs the two named transport test classes; `mvn -B -fae -pl inventory-server -am test` runs the server and its reactor prerequisites. These are test-phase commands, not PMD or JaCoCo verification. They provide focused failure localization, while the full verification supplies the configured quality-gate evidence. Report the exact command and outcome for each; a proposed test or an unread report is not a passing result.

### Trade-Offs and Limits

Strict coverage thresholds can encourage tests for small value types and may be expensive for generated artifacts, so generated code is excluded and hand-written code remains accountable. A single `BUNDLE` percentage can hide one weak class behind another well-tested class; reports should be reviewed per package and class even when the check passes. PMD rules can enforce only what they encode. Contract tests can preserve a stable API while missing new failure modes. Quality gates are guardrails and feedback loops, not formal proofs.

### Recap

- Tests establish asserted scenarios; PMD evaluates configured source rules; JaCoCo measures bytecode execution.
- The fresh starter is report-only; the Chapter 1 working copy and the workshop enforce different bundle checks.
- The fresh starter's expected test failure means its later verify gates have not passed.
- A green gate is scoped evidence; retain meaningful assertions and review uncovered cases.

### Further Reading & References
* Campbell, G. A. (2023). *Cognitive Complexity: A New Way of Measuring Understandability*, version 1.7. <https://www.sonarsource.com/docs/CognitiveComplexity.pdf>
* JaCoCo Authors. (n.d.). *JaCoCo Documentation*. <https://www.jacoco.org/jacoco/trunk/doc/>
* McCabe, T. J. (1976). “A Complexity Measure.” *IEEE Transactions on Software Engineering*, SE-2(4), 308–320. <https://doi.org/10.1109/TSE.1976.233837>
* PMD Authors. (n.d.). *PMD Documentation*. <https://pmd.github.io/pmd/>
* PMD Authors. (2024). *PMD 7.7.0 Java Design Rules: Cyclomatic Complexity*. <https://docs.pmd-code.org/pmd-doc-7.7.0/pmd_rules_java_design.html#cyclomaticcomplexity>
:::

## Check Your Intuition
*(Answers and reasoning appear in Appendix B.)*

1. Why can a test suite achieve 95% line coverage and still miss a critical bug?
2. How does keeping cyclomatic complexity low help both human reviewers and AI coding agents?
3. How should you respond to a real PMD violation versus a documented false positive, and what safeguards apply if suppression is justified?
4. What does 100% JaCoCo class coverage guarantee about methods and assertions?

## Cleanroom Brief

Audit the original starter, your Chapter 1 working copy, and the full reactor against their actual tests, PMD rules, and JaCoCo configuration. Do not modify grading tests or present a report-only goal as an enforced coverage gate.

## Invariants

- The three starter contract tests remain unchanged and the baseline failure is described accurately.
- No PMD violations are hidden by broad suppressions or disabled rules.
- The learner's JaCoCo floor and workshop thresholds apply to handwritten code with generated Protobuf classes excluded.
- A test must assert the domain result or invariant it claims to verify.

## Portable Prompt Contract
```text
Task: Audit verification evidence in the original starter, the Chapter 1 working copy, and the workshop without weakening configured gates.

Invariants:
- Keep grading tests unchanged.
- Distinguish the original starter's report, the learner's measured floor, and the workshop's numeric checks.
- Preserve meaningful behavior assertions and generated-source exclusions.

Constraints:
- Run Maven 3.9.x and Java 21 for the workshop verification.
- Fix implementation or configuration errors; do not lower thresholds or skip tests.
- State exactly which module and gate failed.

Verification:
- Run `mvn -B -fae clean verify`, inspect all module summaries and per-module JaCoCo reports, and report warnings separately.
```

## Applied Exercise: Read the Gate Configuration

From the original starter POM, your working-copy POM, and the workshop root POM, make a three-column inventory of test phase, PMD execution, JaCoCo report/check execution, thresholds, and generated-source exclusions. Predict which goals run after the fresh starter's intentionally failing tests. Then choose one behavior (for example, duplicate reservation replay) and write an assertion that proves its state effect rather than merely invoking its code.

## Applied Exercise: Make an Evidence Ledger

Run the focused transport command and the full verification command above when the required toolchain is available. For each, record the command, module, actual result, asserted behavior or gate, and what it cannot establish. Compare the in-process service test with the optional container smoke drill: `pwsh -NoLogo -NoProfile -File .\scripts\container-smoke.ps1 -Engine docker` requires PowerShell 7, Docker, `grpcurl`, and available loopback ports. If the drill is not run, mark its result unobserved, not passed; propose any additional TLS or multi-host test separately.

::: {.balanced-chapter-close}
## Prompt Clinic (Common Trap)

Do not make a build green by deleting an assertion, skipping a test, suppressing a whole PMD category, or excluding a handwritten class from JaCoCo. Such edits change the question the gate answers instead of fixing the implementation.

## Tiered Hints

1. Read plugin executions and lifecycle phases, not just plugin names or README claims.
2. Separate “class was touched” from “behavior was asserted” and “every branch was exercised.”
3. Let `-fae` collect additional module results, but report a failed reactor as failed.

## Verification Gate

Describe the fresh starter's expected red Chapter 1 test phase and report-only configuration without calling it a green gate. In your working copy, confirm the tests, PMD, and your Chapter 1 JaCoCo floor pass. For the workshop reactor, run `mvn -B -fae clean verify` and verify its separately configured thresholds module by module.
:::
