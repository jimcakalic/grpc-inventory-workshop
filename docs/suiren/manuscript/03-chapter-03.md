# Chapter 3: Objects, Not Bags of Data

*Part I: From Procedural Java to Wire Contracts*

::: lecture
## Lecture Notes: Encapsulation, "Ask, Don't Tell," and Sealed Outcomes

In introductory Java, it is common to create a class with private fields, public getters, and public setters (`getStock()`, `setStock()`), and put all `if` statements in a separate `*Helper` class. That **Anemic Domain Model** lets any caller create illegal state (such as `stock = -5`).

### The Object-Oriented Core: Patterns, Principles, and Consequences

* **Encapsulation & Information Hiding (Parnas, 1972):** Remove public setters so the object alone protects its invariants.
* **Tell, Don't Ask:** Send a command into the aggregate (`reserve(command)`) and let it return a typed outcome.
* **Feature Envy (Fowler, 2018):** Move stock arithmetic out of service/helper classes and into `InventoryItem`.
* **Memento Pattern (Gamma et al., 1994):** Return an immutable `record` snapshot (`ItemSnapshot`) rather than exposing mutable fields.

### Architecture Seam Sketch

![Figure 3.1: Encapsulated InventoryItem aggregate emitting sealed outcomes and immutable mementos.](../figures/ch03-ask-dont-tell.svg)

### Step-by-Step Implementation Guide

1. **Create the sealed outcome** in `org.suiren.domain.ReservationOutcome`:

```java
package org.suiren.domain;

public sealed interface ReservationOutcome
        permits ReservationOutcome.Reserved, ReservationOutcome.InsufficientStock {

    record Reserved(String sku, int remainingQuantity) implements ReservationOutcome {}
    record InsufficientStock(String sku, int availableQuantity, int requestedQuantity) implements ReservationOutcome {}
}
```

2. **Create the immutable memento** `org.suiren.domain.ItemSnapshot`:

```java
package org.suiren.domain;

public record ItemSnapshot(String sku, int availableQuantity) {}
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

4. **Write focused JUnit 5 tests** in `org.suiren.domain.InventoryItemTest` verifying exact deduction, rejected over-reservation, and immutable snapshots.

### Check Your Intuition
*(Answers and reasoning appear in Appendix B.)*
1. How does removing `setStock(int)` protect invariants when an AI coding agent edits a caller?
2. Which code smell appears when a `ReservationService` reads `item.getStock()`, subtracts `qty`, and calls `item.setStock(...)`?
3. What advantage does a `sealed interface` give you at compile time over returning a plain `boolean` or `String` status?

### Note on Gradual Release
Starting in **Chapter 4**, the book relaxes step-by-step code walkthroughs. You will receive clear invariants, architectural guidance, and contract expectations—letting you design and verify the implementation yourself (or in controlled pairing with an AI agent).

### Further Reading & References
* Fowler, M. (2018). *Refactoring: Improving the Design of Existing Code* (2nd ed.). Addison-Wesley.
* Gamma, E., Helm, R., Johnson, R., & Vlissides, J. (1994). *Design Patterns: Elements of Reusable Object-Oriented Software*. Addison-Wesley.
* Oracle. (n.d.). *Java Language Updates: Records and Sealed Classes*. <https://docs.oracle.com/en/java/javase/21/language/>
:::

## Cleanroom Brief
Implement `ReservationOutcome`, `ItemSnapshot`, and `InventoryItem` in `org.suiren.domain` with zero public setters and full JUnit 5 test coverage.

## Verification Gate
Run `mvn -B -fae clean verify` and confirm all tests pass and PMD reports zero violations.
