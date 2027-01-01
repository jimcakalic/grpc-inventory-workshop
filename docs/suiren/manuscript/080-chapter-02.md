# Chapter 2: Designing the `.proto` Seam Without Leaking State

*Part I: From Procedural Java to Wire Contracts*

::: lecture
## Learning Objectives

After this chapter, you should be able to read a `proto3` message as a versioned wire contract, explain why field numbers and default values matter, and locate each conversion between a wire message and a domain command on the correct side of the RPC.

## Lecture Notes: Schema Contracts, Boundaries, and Design Vocabulary

In Chapter 1, you implemented a unary lookup across a gRPC channel. The starter schema currently contains only `LookupStock`; the reservation messages below are the next exercise, not types that already exist in a fresh checkout. You will extend `src/main/proto/inventory.proto` and build an explicit **Anti-Corruption Layer (ACL)** so generated wire classes never leak into `org.suiren.domain`.

### Foundations Primer: Protocol Buffers (`proto3`) Rules

1. **Package and Java options:** Keep `package org.suiren.inventory.v1;` and `option java_package = "org.suiren.proto.v1";` so generated classes stay cleanly separated from domain code.
2. **Field tags (`= 1`, `= 2`, `= 3`):** Protobuf identifies fields on the wire by number, not by name. Never reuse a retired tag number; mark removed tags and names with `reserved`.
3. **Zero-value defaults and presence:** With ordinary proto3 scalar fields, an omitted `int32` reads as `0`, a `string` as `""`, and a `bool` as `false`. The receiver cannot distinguish omission from an explicitly sent default unless the schema models presence (for example with `optional`). Validate business-required values at the adapter boundary.
4. **Compatibility is a rollout property:** Adding a field with a new number is usually wire-compatible when old readers can safely ignore it. Changing a field's meaning or type can be unsafe even if the schema compiler accepts it. Deployments also need old and new clients and servers to coexist during rollout.

### Worked Reservation Contract

The request carries an idempotency key, a SKU, and a positive quantity. The reply carries the business decision and remaining quantity. Field names make the schema readable, but the numeric tags are what the wire encoding uses. If a later revision removes `rejection_reason`, reserve both its old number and name so a future author cannot accidentally assign them to a different meaning.

There are four translations around one call, not one universal mapper. On the client, the application command becomes `ReserveStockRequest`; the response becomes a domain-facing result. On the server, `ReserveStockRequest` becomes a validated `ReserveCommand`; the aggregate's sealed outcome becomes `ReserveStockReply`. That direction matters: a server receiving a request must not be described as the client constructing it. Each adapter knows generated types, while the domain command and outcome remain ordinary Java types.

The reply's `accepted` boolean is intentionally a small teaching contract, not a complete production API. It can represent success versus rejection, but a rejection string is less robust than typed error details or a versioned result oneof. For this cleanroom exercise, keep the schema small and make the mapping explicit; the later idempotency chapter will add a conflict outcome and discuss why a reused key with a different payload is not the same as insufficient stock.

### Choosing a Representation: Binary Protobuf and JSON

The protocol decision in Chapter 1 is related to, but distinct from, a message's representation. This exercise chooses a `.proto` schema and Protobuf's binary encoding for the gRPC request. Its declared fields and generated Java types give both ends a shared vocabulary, and field numbers support the compatible-evolution practices discussed below. Generation adds a build tool, generated sources, and schema governance to the workflow; readable field names in the schema do not make a captured binary payload as convenient to inspect as ordinary text.

A resource-oriented HTTP API could instead exchange a JSON object containing the same reservation intent: `{"idempotencyKey":"order-17","sku":"SKU-42","quantity":3}`. This is a hypothetical representation, not an endpoint in the starter. JSON is human-readable and widely supported in browsers and HTTP tools. A team may specify its JSON contract in documentation or a machine-readable schema and generate clients, but it must still decide how to validate types, missing values, extra properties, and business rules. Readability alone does not ensure the server understands the same reservation as the client.

Binary Protobuf and JSON have different evolution rules, so do not transfer the field-number rules blindly between them. Binary Protobuf identifies fields by number; a JSON representation uses field names, making a rename potentially visible to consumers. [ProtoJSON](https://protobuf.dev/programming-guides/json/) is the specified JSON representation of Protobuf messages, not a promise that every JSON API has identical rules: its default parser rejects unknown fields, although an implementation may offer an option to ignore them. Its treatment of defaults and presence also depends on the schema and serializer options. Test the actual encoders, consumers, and rollout combinations; translating through JSON can lose binary unknown fields.

For an internal Java-to-Java service that already needs the book's gRPC streaming exercises, one maintained Protobuf contract can be a useful choice. For a public catalog consumed directly by browsers and simple HTTP clients, a carefully specified JSON representation may lower adoption and diagnostic costs. The better choice depends on consumers, compatibility policy, tooling, privacy, and measured payload and performance needs; neither a schema nor compact bytes prove that a reservation is valid or durable. In either design, the ACL remains an independent decision: it costs mapping code but prevents the wire model from becoming the domain's only vocabulary.

### The Object-Oriented Core: Patterns, Principles, and Consequences

* **Anti-Corruption Layer (ACL) (Evans, 2003):** Keeps wire-format quirks out of the domain model.
* **Adapter Pattern (Gamma et al., 1994):** Translates `ReserveStockRequest` into an immutable Java 21 command `record`.
* **Single Responsibility Principle (SRP) & Dependency Inversion Principle (DIP) (Martin, 2003):** Domain code changes for business rules; adapters change for wire changes.
* **Shotgun Surgery (Fowler, 2018):** Without an ACL, changing one `.proto` field forces scattered edits across callers and tests.

### Architecture Seam Sketch

![Figure 2.1: Anti-Corruption Layer translating .proto wire messages into immutable domain records.](../figures/ch02-acl-proto-seam.svg)

### Step-by-Step Implementation Guide

Begin in your Chapter 1 `suiren-starter` working copy, with its lookup tests and your coverage floor passing. Steps 1–2 are the Chapter 2 implementation checkpoint. In step 3, the request-to-command direction can be tried now; the outcome mappings are a **preview**, not a requirement to compile before Chapter 3 creates `ReservationOutcome`. The starter has no reservation server or aggregate yet. Keep the existing lookup service and tests intact throughout.

1. **Extend `src/main/proto/inventory.proto`** with `ReserveStock`. Put the `rpc` declaration inside the existing `InventoryService` braces and the two messages outside the service, alongside the lookup messages:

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

3. **Map at the boundary.** The following fragments are illustrative adapter code, not methods present in the cleanroom starter. `requestFor` and `commandFor` use the schema and command from steps 1–2; you can implement and test those conversions in your own adapter now. The two methods returning or accepting `ReservationOutcome` depend on the sealed type in Chapter 3: read them as a preview and implement them after creating that type, not as code the Chapter 2 checkpoint already requires. A server adapter itself is also a later addition.

   ```{.java .keep-together}
   private ReserveStockRequest requestFor(ReserveCommand command) {
       return ReserveStockRequest.newBuilder()
               .setIdempotencyKey(command.idempotencyKey())
               .setSku(command.sku())
               .setQuantity(command.quantity())
               .build();
   }

   private ReservationOutcome outcomeFor(ReserveCommand command, ReserveStockReply reply) {
       if (reply.getAccepted()) {
           return new ReservationOutcome.Reserved(command.sku(), reply.getRemainingQuantity());
       }
       return new ReservationOutcome.InsufficientStock(
               command.sku(), reply.getRemainingQuantity(), command.quantity());
   }

   private ReserveCommand commandFor(ReserveStockRequest request) {
       return new ReserveCommand(request.getIdempotencyKey(), request.getSku(), request.getQuantity());
   }

   private ReserveStockReply replyFor(ReservationOutcome outcome) {
       return switch (outcome) {
           case ReservationOutcome.Reserved reserved -> ReserveStockReply.newBuilder()
                   .setAccepted(true)
                   .setRemainingQuantity(reserved.remainingQuantity())
                   .build();
           case ReservationOutcome.InsufficientStock rejected -> ReserveStockReply.newBuilder()
                   .setAccepted(false)
                   .setRemainingQuantity(rejected.availableQuantity())
                   .setRejectionReason("insufficient stock")
                   .build();
       };
   }
   ```

   The request/reply classes are generated only after the schema is extended. A production adapter also needs to translate invalid request values into an appropriate gRPC status rather than allowing an unchecked exception to escape. Do not copy these fragments into `org.suiren.domain`.

   In this deliberately small schema, the client can interpret `accepted=false` as insufficient stock and combine the reply's remaining quantity with the command it sent. That is only sound because the example defines no other rejection. If validation errors, conflicts, or other outcomes are added, model them explicitly in the reply or use gRPC error details rather than mapping every `false` to `InsufficientStock`.

4. **Keep the mapping one-way at each seam:** `org.suiren.domain` must have zero `org.suiren.proto.v1.*` imports; client and server adapters may depend on both sides to translate.
5. **Run `mvn -B -fae clean verify`** from the starter root after completing the Chapter 2 checkpoint. Confirm protobuf generation, compilation, your mapping and validation tests, the unchanged lookup contracts, PMD, and your Chapter 1 coverage floor. Finish the outcome mappings after Chapter 3 introduces their type.

For this starter, the client adapter owns the outbound request construction and inbound reply mapping. A server-side gRPC adapter, when introduced by a later exercise, owns the reverse inbound request and outbound reply mapping. The domain owns neither generated messages nor `io.grpc.Status`; it receives a command and returns a business outcome. Keep this explicit even if the starter's first service is small enough that the mapping appears trivial.

### Compatibility and Validation Decisions

Suppose a future client adds `string warehouse_note = 4`. A server generated from an older schema can ignore that unknown field, and a new server can still read fields 1–3 from an old client. That is a useful wire-compatibility shape, not a promise that every semantic change is safe. Never reuse tag 4 after retiring it. If `quantity` is omitted, the generated request reads zero; the boundary must reject it before constructing a valid reservation command. If the business later needs to distinguish “quantity omitted” from “quantity explicitly zero,” change the schema to model presence rather than guessing from the default.

#### Worked Rollout: Old and New Messages

For this **proposed** change, call the original reservation schema V1 and a schema with optional `warehouse_note = 4` V2. Assume the note is advisory, never selects a warehouse or authorizes a reservation, and both versions retain the meanings of fields 1–3. “Reads” below means binary Protobuf decoding succeeds for these examples, not that the business operation is safe in every deployment.

| Writer → reader | Request or reply at the boundary | Required interpretation |
| :--- | :--- | :--- |
| V1 client → V1 server | Request contains only V1 fields | Existing validation and reservation behavior apply. |
| V1 client → V2 server | Request has no note | V2 must define absence as the legacy behavior; requiring the note would break this pairing despite successful decoding. |
| V2 client → V1 server | Request may contain tag 4 | V1 does not act on the note. The client must not rely on it being enforced; otherwise this pairing is semantically unsafe. |
| V2 client → V2 server | Request may contain tag 4 | V2 can interpret the advisory note under its documented validation policy. |

For replies, reverse the direction: a V1 reply has no V2-only field, and a V1 client cannot interpret one added to a V2 reply. A V2 reader must handle absence; an old reader must still make a safe decision without the new information. Proto3 binary parsing can preserve unknown fields when a message is parsed and serialized again, but conversion to JSON or rebuilding a message field by field can discard them. Do not depend on unknown-field preservation across such intermediaries without testing the actual path.

Roll out readers that tolerate old messages before writers depend on a new field; test both version pairs and any stored or relayed messages. During a server rollback, V2 clients may still send tag 4 to V1 servers, and old servers will not apply its meaning. Disable features that require the new behavior or prevent that pairing before rollback; parsing success alone is not a rollback plan. Renaming a field while retaining its number can preserve binary encoding yet change generated Java accessors and JSON names. A wire-unsafe type or tag change needs a separately coordinated migration, not the assumptions in this table.

These are separate checks. Protobuf parsing answers whether bytes form a message. Adapter validation answers whether the message can become a valid command. Aggregate logic answers whether the command is allowed against current state. Keeping those questions separate makes errors easier to locate and prevents a malformed wire default from becoming a domain invariant violation.

### Trade-Offs and Limits

An ACL adds mapping code and another type at each boundary. For a tiny service, that may feel ceremonial; it is useful when wire compatibility and business rules evolve at different rates. Do not copy every generated field mechanically into the domain. Map only the intent the domain needs, and make any lossy translation deliberate. Schema compatibility also does not replace deployment coordination: a new client can send a value that an old server ignores, which may be syntactically valid but semantically wrong for that client.

### Recap

- Protobuf field numbers, rather than field names, identify wire fields.
- Proto3 scalar defaults can hide omission unless the schema opts into presence.
- Additive fields can help rolling compatibility; tag reuse and semantic changes remain dangerous.
- Client and server adapters map in opposite directions around domain commands and outcomes.
- The domain should not import generated Protobuf or gRPC types.

### Check Your Intuition
*(Answers and reasoning appear in Appendix B.)*

1. Why is reusing tag `= 3` worse than renaming a local variable?
2. Which code smell appears when domain classes import `org.suiren.proto.v1.*` directly?
3. Why validate `idempotency_key` at the adapter edge instead of deep inside business logic?
4. Which adapter maps a domain command to a request, and which adapter maps an inbound request to a domain command?
5. A team proposes renaming a reservation field and exchanging the message as JSON as well as binary Protobuf. Why must it test both representations and their consumers?

### Further Reading & References
* Evans, E. (2003). *Domain-Driven Design: Tackling Complexity in the Heart of Software*. Addison-Wesley.
* Fowler, M. (2018). *Refactoring: Improving the Design of Existing Code* (2nd ed.). Addison-Wesley.
* Protocol Buffers Authors. (n.d.). *Language Guide (proto3)*. <https://protobuf.dev/programming-guides/proto3/>
* Protocol Buffers Authors. (n.d.). *ProtoJSON Format*. <https://protobuf.dev/programming-guides/json/>
:::

## Cleanroom Brief
Extend the starter's existing `inventory.proto` with the proposed `ReserveStock` request and reply, add a validated `ReserveCommand` in `org.suiren.domain`, and keep all protobuf imports strictly inside boundary adapters. Document one compatible additive field change and one change that would require a coordinated migration.

## Applied Exercise: Review a Schema Evolution

Evaluate these proposals against an old client/new server and a new client/old server: add an optional `warehouse_note` at tag 4; rename `quantity` while keeping tag 3 and type `int32`; change tag 3 from `int32` to `string`; and delete `rejection_reason` without reserving its tag and name. For each proposal, state whether the wire is readable, whether the generated Java source API changes, what semantic risk remains, and what you would reserve or test. Do not equate “protobuf can parse the bytes” with “both versions mean the same thing.” Finish by drawing the four mapping arrows for a request and reply, and identify which layer validates quantity and which layer enforces stock availability. Record both rollout directions. Include a before-and-after table for wire values and generated Java APIs.

## Verification Gate
Run `mvn -B -fae clean verify` after completing the exercise. Confirm protobuf generation and compilation, zero PMD violations, and zero protobuf imports in `org.suiren.domain`; do not change the grading tests to add the proposed reservation behavior.
