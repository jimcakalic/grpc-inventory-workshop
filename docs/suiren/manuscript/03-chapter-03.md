# Chapter 3: Objects, Not Bags of Data

*Part I: From Procedural Java to Wire Contracts*

::: lecture
## Learning Objectives

After this chapter, you should be able to identify the invariant owner in an inventory aggregate, distinguish a command from a snapshot and an outcome, validate command identity before mutation, and state what sealed Java types do—and do not—make the compiler check.

## Lecture Notes: Encapsulation, "Ask, Don't Tell," and Sealed Outcomes

In introductory Java, it is common to create a class with private fields, public getters, and public setters (`getStock()`, `setStock()`), and put all `if` statements in a separate service. That **Anemic Domain Model** lets any caller create illegal state (such as `stock = -5`). The field is private, but the object does not own the rule that makes its value valid.

For inventory, define the rule before the class: one `InventoryItem` represents one SKU, available quantity never becomes negative, and a reservation either subtracts the requested positive quantity or leaves the quantity unchanged. A `ReserveCommand` is an immutable request to perform that action. An `ItemSnapshot` is a read-only memento of the state after an action. A `ReservationOutcome` tells the caller which business result occurred. These types answer different questions and should not be collapsed into a boolean or a bag of mutable fields.

The aggregate is the consistency boundary for the item's invariant. It checks that the command belongs to its SKU, checks available stock, performs the subtraction, and returns a value describing the result. A transport adapter may reject an empty SKU before it reaches the aggregate, but the aggregate still protects its own identity and stock rules. Otherwise a routing mistake could send a valid command for `SKU-99` to the object that owns `SKU-42` and silently mutate the wrong item.

### The Object-Oriented Core: Patterns, Principles, and Consequences

* **Encapsulation & Information Hiding (Parnas, 1972):** Remove public setters so the object alone protects its invariants.
* **Tell, Don't Ask:** Send a command into the aggregate (`reserve(command)`) and let it return a typed outcome.
* **Feature Envy (Fowler, 2018):** Move stock arithmetic out of service/helper classes and into `InventoryItem`.
* **Memento Pattern (Gamma et al., 1994):** Return an immutable `record` snapshot (`ItemSnapshot`) rather than exposing mutable fields.

### Worked Scenario: Reserve Three Units

Start with `InventoryItem("SKU-42", 8)`. A validated `ReserveCommand("order-17", "SKU-42", 3)` belongs to this item and requests a positive amount. The item owns the comparison `3 <= 8`, changes its state once to five, and returns `Reserved("SKU-42", 5)`. The caller does not read eight, subtract three, and set five; that would split the invariant across a caller and the aggregate.

If the same command asks for nine, the aggregate returns `InsufficientStock("SKU-42", 8, 9)` and leaves state at eight. If the command names another SKU, this aggregate throws an argument error before touching stock: the command was routed to the wrong owner, not rejected because the customer requested too much. A zero quantity is invalid when `ReserveCommand` is constructed, so the aggregate does not need to invent a third interpretation for it.

The result records can validate their own data too. `Reserved` must not report a negative remainder; `InsufficientStock` must describe a non-negative available amount and a larger requested amount. `ItemSnapshot` should reject a blank SKU and negative quantity. These checks make invalid mementos fail close to their creation rather than becoming corrupted state later.

### Architecture Seam Sketch

![Figure 3.1: Encapsulated InventoryItem aggregate emitting sealed outcomes and immutable mementos.](../figures/ch03-ask-dont-tell.svg)

### Step-by-Step Implementation Guide

1. **Create the sealed outcome** in `org.suiren.domain.ReservationOutcome`:

```java
package org.suiren.domain;

public sealed interface ReservationOutcome
        permits ReservationOutcome.Reserved, ReservationOutcome.InsufficientStock {

    record Reserved(String sku, int remainingQuantity) implements ReservationOutcome {
        public Reserved {
            if (sku == null || sku.isBlank() || remainingQuantity < 0) {
                throw new IllegalArgumentException("reserved result must contain a SKU and non-negative remainder");
            }
        }
    }

    record InsufficientStock(String sku, int availableQuantity, int requestedQuantity) implements ReservationOutcome {
        public InsufficientStock {
            if (sku == null || sku.isBlank() || availableQuantity < 0 || requestedQuantity <= availableQuantity) {
                throw new IllegalArgumentException("insufficient-stock result values are inconsistent");
            }
        }
    }
}
```

2. **Create the immutable memento** `org.suiren.domain.ItemSnapshot`:

```java
package org.suiren.domain;

public record ItemSnapshot(String sku, int availableQuantity) {
    public ItemSnapshot {
        if (sku == null || sku.isBlank()) {
            throw new IllegalArgumentException("sku must not be blank");
        }
        if (availableQuantity < 0) {
            throw new IllegalArgumentException("availableQuantity must not be negative");
        }
    }
}
```

3. **Implement `org.suiren.domain.InventoryItem`** with **zero public setters**:

```java
package org.suiren.domain;

public final class InventoryItem {
    private final String sku;
    private int availableQuantity;

    public InventoryItem(String sku, int initialQuantity) {
        if (sku == null || sku.isBlank()) {
            throw new IllegalArgumentException("sku must not be blank");
        }
        if (initialQuantity < 0) {
            throw new IllegalArgumentException("initialQuantity must not be negative");
        }
        this.sku = sku;
        this.availableQuantity = initialQuantity;
    }

    public ReservationOutcome reserve(ReserveCommand command) {
        if (command == null) {
            throw new IllegalArgumentException("command must not be null");
        }
        if (!sku.equals(command.sku())) {
            throw new IllegalArgumentException("command SKU does not match this item");
        }
        if (command.quantity() > availableQuantity) {
            return new ReservationOutcome.InsufficientStock(sku, availableQuantity, command.quantity());
        }
        availableQuantity -= command.quantity();
        return new ReservationOutcome.Reserved(sku, availableQuantity);
    }

    public ItemSnapshot snapshot() {
        return new ItemSnapshot(sku, availableQuantity);
    }
}
```

The listing makes the item the sole writer of `availableQuantity`; `snapshot()` copies only a `String` and primitive `int`, so this particular record is deeply immutable in practice. A record is not automatically deeply immutable if one of its components is a mutable `List`, `Map`, or domain object; those values need an immutable representation or defensive copy. This chapter's object is not yet a concurrency solution: Chapter 5 introduces the lock/ownership discipline required when several threads can call it at once.

### Sealed Outcomes and Exhaustive Switching

The sealed declaration limits which types can implement `ReservationOutcome`. A caller is not forced to inspect the outcome: it can ignore a return value or use a permissive `default`. The compiler helps when code chooses an exhaustive `switch` expression over the sealed hierarchy and lists all permitted variants. If Chapter 4 adds a `Conflict` outcome, such a switch expression must be updated or compilation fails. That is a useful local check, not proof that every caller considered business meaning.

Expected business results belong in the outcome hierarchy; malformed command construction and wrong-SKU ownership are invalid arguments and may be rejected before mutation. This distinction keeps ordinary stock insufficiency from being confused with a programming or routing defect. Do not use exceptions for every expected result, and do not use a boolean that erases which result occurred.

### Trade-Offs and Limits

An aggregate can look verbose beside a mutable bean with setters, but the extra command, memento, and outcome types mark where intent enters, state leaves, and decisions are reported. This makes changes reviewable and tests precise. The cost is real: every new outcome requires mapping at adapters and updating exhaustive switch expressions. A single-SKU object also does not by itself provide atomicity across multiple SKUs or thread safety; later chapters add concurrency and idempotency at the appropriate boundaries.

### Recap

- Commands carry intent; aggregates enforce invariants; snapshots carry state; outcomes carry decisions.
- Check command ownership and positive quantity before mutation.
- Mementos validate their own values and must not expose mutable components accidentally.
- Sealed types constrain implementations; exhaustive switches—not every caller—get compile-time completeness checks.
- A well-encapsulated object still needs a concurrency policy when multiple threads share it.

### Check Your Intuition
*(Answers and reasoning appear in Appendix B.)*

1. How does removing `setStock(int)` protect invariants when an AI coding agent edits a caller?
2. Which code smell appears when a `ReservationService` reads `item.getStock()`, subtracts `qty`, and calls `item.setStock(...)`?
3. When does a sealed `ReservationOutcome` let the compiler detect a missing result case, and why does that not force every caller to handle it?
4. What must `InventoryItem` do when a valid `ReserveCommand` names a different SKU, and why should stock remain unchanged?

### Note on Gradual Release
Starting in **Chapter 4**, the book relaxes step-by-step code walkthroughs. You will receive clear invariants, architectural guidance, and contract expectations—letting you design and verify the implementation yourself (or in controlled pairing with an AI agent).

### Further Reading & References
* Fowler, M. (2018). *Refactoring: Improving the Design of Existing Code* (2nd ed.). Addison-Wesley.
* Gamma, E., Helm, R., Johnson, R., & Vlissides, J. (1994). *Design Patterns: Elements of Reusable Object-Oriented Software*. Addison-Wesley.
* Oracle. (n.d.). *Java Language Updates: Records and Sealed Classes*. <https://docs.oracle.com/en/java/javase/21/language/>
:::

## Cleanroom Brief
Implement `ReservationOutcome`, `ItemSnapshot`, and `InventoryItem` in `org.suiren.domain` with zero public setters and focused JUnit 5 tests. Verify exact deduction, insufficient stock without mutation, invalid command quantity, command/SKU mismatch without mutation, and snapshot invariants. Keep `org.suiren.domain` free of generated Protobuf and gRPC imports.

## Applied Exercise: Audit the Mutation Boundary

For `SKU-42` with eight units, record the resulting snapshot and outcome for quantities 3 and 9. Then route a valid command for `SKU-99` to the `SKU-42` item and explain why this is an ownership error rather than insufficient stock. Identify one test that proves stock was unchanged after each rejected operation. Finally, place a mutable list inside a hypothetical snapshot record and describe what defensive-copy rule would make that memento safe to share.

## Verification Gate
Run `mvn -B -fae clean verify` and confirm all tests pass and PMD reports zero violations.
