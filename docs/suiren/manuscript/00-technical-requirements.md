# Technical Requirements & Environment Setup

Before you write your first line of gRPC code, verify your local environment and clone the **`suiren-starter`** repository. This starter uses the neutral **`org.suiren`** package root and intentionally begins as a single, small Maven module so you can inspect every file in one glance.

## Required Tools

| Tool | Minimum Version | How to Verify |
| :--- | :--- | :--- |
| **Java (JDK)** | 21 (LTS) | `java -version` |
| **Apache Maven** | 3.9+ | `mvn -version` |
| **Git** | 2.40+ | `git --version` |
| **IDE (Recommended)** | IntelliJ IDEA, VS Code (Java Pack), or Eclipse | Import as a Maven project |

If `java -version` prints a version lower than 21, install a Java 21 JDK (for example, Eclipse Temurin 21) and confirm `JAVA_HOME` points to it before running Maven.

## Clone the Starter Repository

```bash
git clone <your-suiren-starter-repo-url> suiren-starter
cd suiren-starter
```

*(If you received the course archive as `suiren-starter-v2.zip`, unzip it instead and `cd suiren-starter-v2`.)*

## Run the Baseline Verification Gate

Run the full Maven build before making any edits:

```bash
mvn -B -fae clean verify
```

### What to Expect on a Fresh Checkout
1. Maven downloads dependencies and runs `protobuf-maven-plugin` to generate `org.suiren.proto.v1.*` classes from `src/main/proto/inventory.proto`.
2. Production and test code compile cleanly under Java 21.
3. **`UnaryLookupContractTest` fails with `UnsupportedOperationException`** in `org.suiren.client.GrpcInventoryClient.lookupStock(String sku)`.

That failing test is your **Chapter 1 starting line**. Do not modify `UnaryLookupContractTest` to make it pass.

## Repository Map (Chapter 1)

* `pom.xml`: Java 21, gRPC-Java, Protobuf, JUnit 5, PMD (`failOnViolation=true`), and JaCoCo.
* `config/pmd/ruleset.xml`: Baseline static analysis rules enforced on every build.
* `src/main/proto/inventory.proto`: Minimal wire contract (`org.suiren.proto.v1`).
* `src/main/java/org/suiren/domain/LookupOutcome.java`: Pure Java 21 `sealed interface` with zero gRPC or protobuf imports.
* `src/main/java/org/suiren/client/InventoryClient.java`: Clean boundary interface hiding transport details.
* `src/main/java/org/suiren/client/GrpcInventoryClient.java`: Your Chapter 1 implementation target.
* `src/test/java/org/suiren/client/UnaryLookupContractTest.java`: The three contract tests you will make green.
* `.github/copilot-instructions.md`: Engineering guardrails for AI-assisted pairing.
