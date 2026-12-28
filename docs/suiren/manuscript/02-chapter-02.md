# Chapter 2: Designing the `.proto` Seam Without Leaking State

*Part I: From Procedural Java to Wire Contracts*

::: lecture
## Lecture Notes: Schema Contracts, Boundaries, and Design Vocabulary

In Chapter 1, you implemented a unary lookup across a gRPC channel. Now you will extend `src/main/proto/inventory.proto` to support mutating reservations and build an explicit **Anti-Corruption Layer (ACL)** so generated wire classes never leak into `org.suiren.domain`.

### Distilled Flint: Protocol Buffers (`proto3`) Rules

1. **Package and Java options:** Keep `package org.suiren.inventory.v1;` and `option java_package = "org.suiren.proto.v1";` so generated classes stay cleanly separated from domain code.
2. **Field tags (`= 1`, `= 2`, `= 3`):** Protobuf identifies fields on the wire by number, not by name. Never reuse a retired tag number; mark removed tags and names with `reserved`.
3. **Zero-value defaults:** In `proto3`, omitted fields decode to `0`, `""`, or `false`. Validate required inputs explicitly at the adapter boundary.

### The Object-Oriented Core: Patterns, Principles, and Consequences

* **Anti-Corruption Layer (ACL) (Evans, 2003):** Keeps wire-format quirks out of the domain model.
* **Adapter Pattern (Gamma et al., 1994):** Translates `ReserveStockRequest` into an immutable Java 21 command `record`.
* **Single Responsibility Principle (SRP) & Dependency Inversion Principle (DIP) (Martin, 2003):** Domain code changes for business rules; adapters change for wire changes.
* **Shotgun Surgery (Fowler, 2018):** Without an ACL, changing one `.proto` field forces scattered edits across callers and tests.

### Architecture Seam Sketch

![Figure 2.1: Anti-Corruption Layer translating .proto wire messages into immutable domain records.](../figures/ch02-acl-proto-seam.svg)

### Step-by-Step Implementation Guide

1. **Extend `src/main/proto/inventory.proto`** with `ReserveStock`:

```proto
rpc ReserveStock (ReserveStockRequest) returns (ReserveStockReply);

message ReserveStockRequest {
  string idempotency_key = 1;
  string sku = 2;
  int32 quantity = 3;
}

message ReserveStockReply {
  bool accepted = 1;
  int32 remaining_quantity = 2;
  string rejection_reason = 3;
}
```

2. **Create a pure domain command record** in `org.suiren.domain`:

```java
package org.suiren.domain;

public record ReserveCommand(String idempotencyKey, String sku, int quantity) {
    public ReserveCommand {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new IllegalArgumentException("idempotencyKey must not be blank");
        }
        if (sku == null || sku.isBlank()) {
            throw new IllegalArgumentException("sku must not be blank");
        }
        if (quantity <= 0) {
            throw new IllegalArgumentException("quantity must be positive");
        }
    }
}
```

3. **Translate once at the boundary** inside `org.suiren.client` (or `org.suiren.transport`) so zero `org.suiren.proto.v1.*` imports appear in `org.suiren.domain`.
4. **Run `mvn -B -fae clean verify`** to confirm protobuf generation, compilation, and PMD checks pass.

### Check Your Intuition
*(Answers and reasoning appear in Appendix B.)*
1. Why is reusing tag `= 3` worse than renaming a local variable?
2. Which code smell appears when domain classes import `org.suiren.proto.v1.*` directly?
3. Why validate `idempotency_key` at the adapter edge instead of deep inside business logic?

### Further Reading & References
* Evans, E. (2003). *Domain-Driven Design: Tackling Complexity in the Heart of Software*. Addison-Wesley.
* Fowler, M. (2018). *Refactoring: Improving the Design of Existing Code* (2nd ed.). Addison-Wesley.
* Protocol Buffers Authors. (n.d.). *Language Guide (proto3)*. <https://protobuf.dev/programming-guides/proto3/>
:::

## Cleanroom Brief
Extend `inventory.proto` with `ReserveStock`, add `ReserveCommand` in `org.suiren.domain`, and keep all protobuf imports strictly inside the boundary adapter.

## Verification Gate
Run `mvn -B -fae clean verify` and confirm zero PMD violations and zero protobuf imports in `org.suiren.domain`.
