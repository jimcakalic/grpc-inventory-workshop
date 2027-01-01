# How to Use This Book

1. Complete **Technical Requirements & Environment Setup** and record the starter's intentionally red baseline; do not treat it as a passing gate.
2. Read **Part I Foundations** before working through **Chapters 1–3**, which retain prescriptive, step-by-step guidance against the single-module starter.
3. Progress through **Chapters 4–12** using the **Distilled Mechanics**, diagrams, invariants, and **Appendix B** answer key. Treat architecture not present in the starter as a proposed exercise until you build it. Part II Foundations and Chapter 4 identify the available paths before you need the reference implementation.
4. Use `../EDITORIAL_BALANCE.md` and `../build/chapter-balance.py` to see how instructional and exercise prose are counted; the measure supplements, but does not replace, editorial review.
5. Consult **Appendix C** after the relevant chapters as an alphabetized refresher, and use **Appendix D** to explore the cited resources further. Neither appendix replaces the chapter explanations, exercises, or citations where each source is introduced.

After the capstone, Chapters 13 and 14 introduce the browser and deployment boundaries. Their starter walkthroughs require the separately supplied, unpublished preview described in Technical Requirements; the pinned published starter does not yet include that scaffold. The workshop examples remain a separate reference path.

Chapter 15 builds on the observability and deployment lessons to teach controlled resilience experiments. Its live drill is optional, uses a disposable workshop rather than the starter, and must not be run against a shared or production environment.

## Two Repositories, Three Ways to Work

The pinned checkouts and tool requirements are in **Technical Requirements & Environment Setup**. Keep the two directories separate; run Maven from the root of the project you intend to verify.

| Repository | What you start with | What you do with it |
| :--- | :--- | :--- |
| `suiren-starter` | One `org.suiren` Maven module, a unary lookup proto and three intentionally failing lookup contract tests | Complete Chapters 1–3 in your own working copy, add your own tests, and keep the Chapter 1 coverage floor active. Later features and tests are yours to introduce; the fresh starter does not contain them. |
| `grpc-inventory-workshop` | A separate `com.workshop.*` Maven reactor with `proto`, `grpc-transport`, `common-grpc`, `registry`, `inventory-server`, and `inventory-client` | Inspect an existing implementation and its tests; run its own reactor checks. Translate ideas, not package names or its tests, into the cleanroom project. |

From Chapter 4 onward a brief can be approached in three distinct ways. **Design-only:** write the contract, scenarios, and expected results without claiming executable evidence. **Starter implementation:** add the missing behavior and your own tests to your Chapter 3 `org.suiren` working copy; run its existing checks and your new tests. **Reference inspection:** read the named workshop code and tests, then compare their actual behavior with the proposed contract; a passing reference test does not prove a feature the reference does not implement. Your instructor may require the implementation path; a design or inspection alone is not a substitute for that requirement. Chapter 4 gives a concrete first checkpoint, and Chapter 12 develops the longer migration route.
