package com.workshop.inventory.server.domain;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;

/**
 * Encodes and validates the versioned properties representation of a complete inventory snapshot.
 */
public final class InventorySnapshotPropertiesCodec {

    private static final String FORMAT_VERSION = "1";
    private static final int MAX_ENTRIES = 1_000_000;

    /** Creates the stateless durable snapshot codec. */
    @SuppressWarnings("PMD.UnnecessaryConstructor")
    public InventorySnapshotPropertiesCodec() {
    }


    /**
     * Converts a complete inventory state to durable properties.
     *
     * @param state inventory and retry memento
     * @return encoded fields for one journal commit
     */
    public Properties encode(final InventoryStoreState state) {
        Objects.requireNonNull(state, "state must not be null");
        final Properties properties = new Properties();
        properties.setProperty("format", FORMAT_VERSION);
        properties.setProperty("products.count", Integer.toString(state.products().size()));
        for (int index = 0; index < state.products().size(); index++) {
            writeSnapshot(properties, "products." + index, state.products().get(index));
        }
        properties.setProperty("idempotency.count", Integer.toString(state.retryRecords().size()));
        for (int index = 0; index < state.retryRecords().size(); index++) {
            final IdempotencyTracker.RecordedMutation record = state.retryRecords().get(index);
            final String prefix = "idempotency." + index;
            properties.setProperty(prefix + ".key", record.idempotencyKey());
            properties.setProperty(prefix + ".recorded-at", record.recordedAt().toString());
            writeSnapshot(properties, prefix, record.snapshot());
        }
        return properties;
    }

    /**
     * Validates durable properties and rebuilds the immutable shard state memento.
     *
     * @param properties loaded properties
     * @return validated complete state
     */
    public InventoryStoreState decode(final Properties properties) {
        Objects.requireNonNull(properties, "properties must not be null");
        if (!FORMAT_VERSION.equals(required(properties, "format"))) {
            throw new IllegalArgumentException("Unsupported inventory snapshot format");
        }
        return new InventoryStoreState(readProducts(properties), readIdempotency(properties));
    }

    private List<InventorySnapshot> readProducts(final Properties properties) {
        final int count = readCount(properties, "products.count");
        final List<InventorySnapshot> products = new ArrayList<>(count);
        final Set<String> skus = new HashSet<>();
        for (int index = 0; index < count; index++) {
            final InventorySnapshot product = readSnapshot(properties, "products." + index);
            if (!skus.add(product.sku())) {
                throw new IllegalArgumentException("Duplicate product SKU in inventory snapshot");
            }
            products.add(product);
        }
        return List.copyOf(products);
    }

    private List<IdempotencyTracker.RecordedMutation> readIdempotency(final Properties properties) {
        final int count = readCount(properties, "idempotency.count");
        final List<IdempotencyTracker.RecordedMutation> records = new ArrayList<>(count);
        final Set<String> keys = new HashSet<>();
        for (int index = 0; index < count; index++) {
            final String prefix = "idempotency." + index;
            final String key = required(properties, prefix + ".key");
            if (!keys.add(key)) {
                throw new IllegalArgumentException("Duplicate idempotency key in inventory snapshot");
            }
            final Instant recordedAt = Instant.parse(required(properties, prefix + ".recorded-at"));
            records.add(new IdempotencyTracker.RecordedMutation(key, readSnapshot(properties, prefix), recordedAt));
        }
        return List.copyOf(records);
    }

    private void writeSnapshot(
            final Properties properties, final String prefix, final InventorySnapshot snapshot) {
        properties.setProperty(prefix + ".sku", snapshot.sku());
        properties.setProperty(prefix + ".name", snapshot.name());
        properties.setProperty(prefix + ".available", Integer.toString(snapshot.availableQuantity()));
        properties.setProperty(prefix + ".reserved", Integer.toString(snapshot.reservedQuantity()));
        properties.setProperty(prefix + ".allocated", Integer.toString(snapshot.allocatedQuantity()));
        properties.setProperty(prefix + ".version", Long.toString(snapshot.version()));
        properties.setProperty(prefix + ".updated-at", snapshot.updatedAt().toString());
    }

    private InventorySnapshot readSnapshot(final Properties properties, final String prefix) {
        return new InventorySnapshot(
                required(properties, prefix + ".sku"),
                required(properties, prefix + ".name"),
                Integer.parseInt(required(properties, prefix + ".available")),
                Integer.parseInt(required(properties, prefix + ".reserved")),
                Integer.parseInt(required(properties, prefix + ".allocated")),
                Long.parseLong(required(properties, prefix + ".version")),
                Instant.parse(required(properties, prefix + ".updated-at")));
    }

    private int readCount(final Properties properties, final String key) {
        final int count = Integer.parseInt(required(properties, key));
        if (count < 0 || count > MAX_ENTRIES) {
            throw new IllegalArgumentException("Invalid inventory snapshot entry count");
        }
        return count;
    }

    private String required(final Properties properties, final String key) {
        final String value = properties.getProperty(key);
        if (value == null) {
            throw new IllegalArgumentException("Missing inventory snapshot field: " + key);
        }
        return value;
    }
}