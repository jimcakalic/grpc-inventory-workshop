# Chapter 11: Automated Architecture Gates (PMD, JaCoCo, and Tests)

*Part IV: Observability, Quality Gates & Capstone Synthesis*

::: lecture
## Lecture Notes: Turning Design Rules Into Automated Build Checks

Human code reviews catch nuance, but humans get tired and overlook drift—especially when an AI coding agent generates 200 lines of code in seconds. **Automated quality gates** turn your architectural principles into repeatable checks that run on every build.

### Distilled Flint: What Each Gate Measures

1. **Contract & Unit Tests (JUnit 5):** Verify *behavior*—does the system preserve its invariants under valid inputs, bad inputs, duplicates, and concurrency?
2. **Static Analysis (PMD):** Inspects your source code without running it to catch complexity spikes, unused imports, dead code, and style violations early.
3. **Code Coverage (JaCoCo):** Reports which lines and branches your tests actually executed. Low coverage flags untested paths; 100% coverage does *not* prove correctness, only that code ran.

### The Object-Oriented Core: Principles and Consequences

* **Architectural Prompting:** Automated checks constrain AI agents better than long natural-language rules. When `mvn verify` fails on a complexity violation, the agent receives exact, objective feedback.
* **Cognitive & Cyclomatic Complexity:** Short, cohesive methods with few nested branches are easier to read, test, and refactor—for both humans and LLMs.
* **Broken Windows Theory (Hunt & Thomas, 1999):** Leaving failing rules or warnings suppressed encourages more shortcuts. Keep gates strict and green.

### Design Heuristic to Remember

> Never rely on memory or good intentions to enforce architectural boundaries. If a rule matters enough to put in a README, enforce it in the build.

### Failure Modes in the Wild

| Mistake | Named Principle or Smell Violated | What Happens in Production | Better Discipline |
| :--- | :--- | :--- | :--- |
| Chasing 100% coverage with weak assertions | Goodhart's Law / superficial testing | Tests pass even when behavior is broken | Assert meaningful domain outcomes and invariants |
| Silencing PMD rules with broad suppressions | Broken Windows | Complexity and coupling silently creep back in | Refactor the method into smaller, cohesive pieces |
| Skipping `verify` after an AI-generated patch | Unverified delegation | Drift slips into `main` | Treat `mvn -B -fae clean verify` as the definition of done |

### Architecture Seam Sketch


![Figure 11.1: Automated JUnit 5, PMD, and JaCoCo verification pipeline.](../figures/ch11-quality-gates.svg)
```text
[ Code / AI Diff ] ---> [ JUnit 5 Contract Tests ] ---> [ PMD Static Rules ] ---> [ JaCoCo Gate ] ---> PASS
```

### Distilled Mechanics: Coverage Counts Execution, Not Correctness

A test that invokes `reserve(2)` and checks only `assertNotNull(outcome)` achieves high line coverage while failing to catch a wrong balance calculation or a broken invariant.

![Figure 11.2: Line coverage vs. behavioral assertions.](../figures/ch11-coverage-vs-assertions.svg)

Treat **JaCoCo** as a gap finder (highlighting unexecuted branches), **PMD** as a structural guardrail (keeping cyclomatic complexity low), and **JUnit 5 assertions** as the proof that invariants actually hold.

### Check Your Intuition
*(Answers and reasoning appear in Appendix B.)*
1. Why can a test suite achieve 95% line coverage and still miss a critical bug?
2. How does keeping cyclomatic complexity low help both human reviewers and AI coding agents?
3. Why is refactoring better than adding `@SuppressWarnings("PMD")`?

### Further Reading & References
* Hunt, A., & Thomas, D. (1999). *The Pragmatic Programmer*. Addison-Wesley. (Broken Windows.)
* JaCoCo Authors. (n.d.). *JaCoCo Documentation*. <https://www.jacoco.org/jacoco/trunk/doc/>
* PMD Authors. (n.d.). *PMD Static Code Analysis Documentation*. <https://pmd.github.io/pmd/>
:::

## Cleanroom Brief
Audit the full multi-module repository against automated test, PMD, and JaCoCo gates without weakening rules or editing grading tests.

## Invariants
- Zero PMD violations across all modules.
- All JUnit 5 tests pass with zero skipped contract assertions.
- JaCoCo meets repository thresholds without excluding domain classes.

## Portable Prompt Contract
```text
Task: Run the full verification pipeline, fix any complexity or boundary violations by refactoring, and keep all tests intact.

Invariants:
- Zero PMD violations across all modules.
- All JUnit 5 tests pass with zero skipped contract assertions.
- JaCoCo meets repository thresholds without excluding domain classes.

Constraints:
- Java 21, Spring Boot 4.2.1, explicit @Configuration / SmartLifecycle wiring.
- Immutable record mementos, sealed outcomes, "Ask, Don't Tell".
- Zero Lombok, zero reflection, zero *Utils/*Helper/*Common classes.
- Do not modify grading tests to make them pass.

Verification:
- Run `mvn -B -fae clean verify` and report test, PMD, and JaCoCo status.
```

## Prompt Clinic (Common Trap)
LLMs often try to pass a failing build by deleting assertions, adding `@SuppressWarnings`, or excluding classes in `pom.xml`.

## Tiered Hints
1. Fix root causes by extracting small, cohesive methods instead of suppressing warnings.
2. Add focused tests for untested branches rather than dummy getter tests.
3. Run the full reactor with `-B -fae` so every module reports status.

## Verification Gate
Run `mvn -B -fae clean verify` and confirm all tests pass, PMD reports zero violations, and JaCoCo meets the repository thresholds.
