package com.workshop.inventory.server.domain;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.DateTimeException;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;

/**
 * Atomically replaces a local properties snapshot containing inventory and retry state.
 *
 * <p>One shard process must own a journal path. Each write is synchronously flushed and atomically
 * moved into place; this is local recovery storage, not a replicated or multi-writer database.</p>
 */
public final class InventorySnapshotJournal {

    private final Path file;
    private final InventorySnapshotPropertiesCodec codec;

    /**
     * Creates a journal bound to one shard-local snapshot path.
     *
     * @param file target file path
     */
    public InventorySnapshotJournal(final Path file) {
        Objects.requireNonNull(file, "file must not be null");
        if (file.toString().isBlank()) {
            throw new IllegalArgumentException("file must not be blank");
        }
        this.file = file.toAbsolutePath();
        if (this.file.getFileName() == null) {
            throw new IllegalArgumentException("file must identify a snapshot file");
        }
        this.codec = new InventorySnapshotPropertiesCodec();
    }

    /**
     * Loads and validates the last complete snapshot when one exists.
     *
     * @return optional restored shard state
     */
    public Optional<InventoryStoreState> load() {
        final Optional<InventoryStoreState> result;
        if (Files.notExists(file)) {
            result = Optional.empty();
        } else {
            result = Optional.of(readFile());
        }
        return result;
    }

    /**
     * Writes a complete state snapshot through a forced temporary file and atomic replacement.
     *
     * @param state complete product and idempotency state
     */
    public void write(final InventoryStoreState state) {
        Objects.requireNonNull(state, "state must not be null");
        final Path parent = file.getParent();
        try {
            Files.createDirectories(parent);
            final String fileName = file.getFileName().toString();
            final String temporaryPrefix = fileName.length() < 3
                    ? (fileName + "___").substring(0, 3)
                    : fileName;
            final Path temporary = Files.createTempFile(parent, temporaryPrefix, ".pending");
            try {
                final Properties properties = codec.encode(state);
                try (OutputStream output = Files.newOutputStream(
                        temporary, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
                    properties.store(output, "Inventory shard durable snapshot");
                }
                try (FileChannel channel = FileChannel.open(temporary, StandardOpenOption.WRITE)) {
                    channel.force(true);
                }
                Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } finally {
                deleteTemporary(temporary);
            }
        } catch (IOException | SecurityException exception) {
            throw new IllegalStateException("Unable to commit inventory snapshot to " + file, exception);
        }
    }

    private InventoryStoreState readFile() {
        try (InputStream input = Files.newInputStream(file)) {
            final Properties properties = new Properties();
            properties.load(input);
            return codec.decode(properties);
        } catch (IOException | IllegalArgumentException | DateTimeException | SecurityException exception) {
            throw new IllegalStateException("Unable to restore inventory snapshot from " + file, exception);
        }
    }
    private void deleteTemporary(final Path temporary) {
        try {
            Files.deleteIfExists(temporary);
        } catch (IOException | SecurityException exception) {
            throw new IllegalStateException("Unable to remove incomplete inventory snapshot " + temporary, exception);
        }
    }
}