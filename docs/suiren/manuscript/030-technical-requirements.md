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

### Optional tools for later demonstrations

You do **not** need a container engine, Kubernetes, or a browser framework to complete the published Chapter 1 baseline. Install these tools only when following the corresponding later demonstration:

| Tool | Purpose and check |
| :--- | :--- |
| A current web browser | Opens the optional preview lookup or workshop dashboard; JavaScript and network access to the configured content delivery network are needed for htmx enhancement, not for the preview form's ordinary HTML fallback. |
| Podman and a running container engine | Builds and runs local images in Chapter 14. Check `podman --version` and `podman info`; on Windows and macOS, follow the [Podman installation and machine instructions](https://podman.io/docs/installation) for the installed version. An installed command alone does not establish that its machine is running. |
| `kubectl` and an isolated local Kubernetes cluster | Needed only for the optional workshop Kubernetes route. Check `kubectl version --client` and inspect `kubectl config current-context` before using a cluster; never point the workshop manifests at a shared or production context. |
| `grpcurl` | Optional command-line gRPC inspection; check `grpcurl -version`. It is not required for the Chapter 1 contract tests. |
| OpenSSL 3 or newer | Required for Chapter 14's optional disposable TLS certificate example; check `openssl version`. Protect and delete the test private keys as directed, and never reuse them outside the isolated demonstration. |
| PowerShell 7 (`pwsh`) | Required by the reference workshop's PowerShell container smoke scripts; check `pwsh -Version`. The single-container commands in Chapter 14 can also be run in Bash. |

Container image builds and the first browser load of an external script can require network access. A Kubernetes cluster also needs access to the images it will run; an image in a host's local store is not automatically visible inside every cluster. Ask your instructor about the approved environment if one is supplied.

## Obtain the Two Repositories

This edition's source examples were checked against these commits, not a moving branch. Start from a parent directory in which neither destination directory already exists. The first checkout is your editable cleanroom project; the second is a separate implementation reference. Git needs network access to clone both repositories, and Maven needs access to its dependencies or a populated local repository.

```bash
git clone https://github.com/jimcakalic/suiren-starter.git suiren-starter
git -C suiren-starter switch -c suiren-work 2463dac9d5e397547709e31cae6c1010d1f1b670
git clone https://github.com/jimcakalic/grpc-inventory-workshop.git grpc-inventory-workshop
git -C grpc-inventory-workshop switch -c workshop-reference 19ad164f0c0abd20fa2ef8ae2f99d3d083a97120
```

The named branches are local to these new clones; they let you keep your changes without changing the published baselines. If a directory or branch already exists, choose another name or use a clean clone rather than overwriting work. To confirm the starting points before editing, run:

```bash
git -C suiren-starter rev-parse HEAD
git -C grpc-inventory-workshop rev-parse HEAD
```

Compare the output with the full commit IDs above. If you have a course archive instead, check its supplied revision against those IDs; ask your instructor when it differs rather than assuming a different version has the same files or results. Newer upstream versions may behave differently.

### About the optional runtime preview

The pinned starter above does **not** contain a Spring application, web page, local example server, or `Containerfile`. A separate, unpublished starter working version is being prepared with those small scaffolds; Chapters 1, 7, 13, and 14 explain them for readers who have explicitly been given that version. A fresh clone at the commit above cannot run those preview commands. Do not switch revisions or expect preview files merely because they appear in the book: use the published baseline unless your instructor supplies the newer version. The original lookup exercise and contract tests remain the learning target in both versions.

## Clone the Starter Repository

Enter the starter clone for the initial exercise:

```bash
cd suiren-starter
```

Use the directory created by your archive if you are not using Git. The workshop is a sibling directory, not a module inside the starter; its own root POM and `com.workshop.*` packages are for reference, not a replacement for the `org.suiren` cleanroom project.

## Record the Intentionally Red Baseline

Before editing, run the full Maven command so you can distinguish the expected Chapter 1 starting failure from environment or compilation problems:

```bash
mvn -B -fae clean verify
```

### What to Expect on a Fresh Checkout
1. Maven downloads dependencies and runs `protobuf-maven-plugin` to generate `org.suiren.proto.v1.*` classes from `src/main/proto/inventory.proto`.
2. Production and test code compile cleanly under Java 21.
3. **The three `UnaryLookupContractTest` cases fail with `UnsupportedOperationException`** in the intentionally unimplemented `org.suiren.client.GrpcInventoryClient.lookupStock(String sku)`.

That expected red test phase is your **Chapter 1 starting line**, not a successful verification gate. Missing dependencies, an unsupported JDK, Protobuf generation or compilation errors, and failures other than those three exceptions are environment or other failures, not the intended baseline; resolve them before proceeding. Do not modify `UnaryLookupContractTest` to make it pass. After implementing the adapter in Chapter 1, rerun the command and expect the tests and PMD check to pass. The fresh starter generates a JaCoCo report without enforcing a numeric threshold; Chapter 1 then guides you to establish a measured coverage floor in your own copy.

## Repository Map (Chapter 1)

* `pom.xml`: `org.suiren:suiren-starter:1.0.0-SNAPSHOT`, Java 21, gRPC-Java, Protobuf, JUnit 5, PMD (`failOnViolation=true`), and a JaCoCo report execution.
* `config/pmd/ruleset.xml`: Baseline static analysis rules enforced on every build.
* `src/main/proto/inventory.proto`: Minimal wire contract (`org.suiren.proto.v1`).
* `src/main/java/org/suiren/domain/LookupOutcome.java`: Pure Java 21 `sealed interface` with zero gRPC or protobuf imports.
* `src/main/java/org/suiren/client/InventoryClient.java`: Clean boundary interface hiding transport details.
* `src/main/java/org/suiren/client/GrpcInventoryClient.java`: Your Chapter 1 implementation target.
* `src/test/java/org/suiren/client/UnaryLookupContractTest.java`: The three contract tests you will make green.
* `.github/copilot-instructions.md`: Engineering guardrails for AI-assisted pairing.

If you received the separate preview, it adds `org/suiren/runtime/` for explicit Spring and gRPC ownership, `org/suiren/server/ExampleInventoryService.java` for the fixed lookup response, `org/suiren/web/InventoryLookupController.java` and templates for the optional page, and a `Containerfile`. These files support one visible local lookup; they do not supply the reservation exercises or turn the project into a reactor. Start with the domain contract, adapter, and unchanged tests above; revisit the other files when the relevant chapters introduce them.
