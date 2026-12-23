/**
 * Encapsulated domain objects and immutable record mementos for shard-local inventory state.
 *
 * <p>Follows "Ask, Don't Tell": state mutations execute atomically inside domain objects using
 * compare-and-set semantics rather than exposing JavaBean getters or setters.
 */
package com.workshop.inventory.server.domain;
