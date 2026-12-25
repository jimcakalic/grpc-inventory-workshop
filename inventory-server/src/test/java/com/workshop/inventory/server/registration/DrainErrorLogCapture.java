package com.workshop.inventory.server.registration;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;

/** Captures the expected shard-drain error event without changing logging outside the test scope. */
final class DrainErrorLogCapture implements AutoCloseable {

    private final Logger logger;
    private final Level originalLevel;
    private final boolean originalAdditive;
    private final CapturingAppender appender;

    /** Attaches an isolated appender to the shard drain logger and preserves its prior configuration. */
    DrainErrorLogCapture() {
        logger = (Logger) LogManager.getLogger(InventoryShardDrain.class);
        originalLevel = logger.getLevel();
        originalAdditive = logger.isAdditive();
        appender = new CapturingAppender();
        appender.start();
        logger.addAppender(appender);
        logger.setLevel(Level.ERROR);
        logger.setAdditive(false);
    }

    /**
     * Reports whether the drain emitted the expected error message with the expected persistence exception.
     *
     * @param expectedMessage formatted log message to find
     * @param expectedFailure rendered exception to find
     * @return true when one captured event matches both values
     */
    boolean recordsFailure(final String expectedMessage, final String expectedFailure) {
        return appender.events().stream().anyMatch(event -> expectedMessage.equals(event.getMessage().getFormattedMessage())
                && event.getThrown() != null
                && expectedFailure.equals(event.getThrown().toString()));
    }

    /** Restores the logger configuration and detaches the test appender. */
    @Override
    public void close() {
        logger.removeAppender(appender);
        logger.setLevel(originalLevel);
        logger.setAdditive(originalAdditive);
        appender.stop();
    }

    private static final class CapturingAppender extends AbstractAppender {

        private final List<LogEvent> events = new CopyOnWriteArrayList<>();

        private CapturingAppender() {
            super("drain-error-capture", null, null, true, new Property[0]);
        }

        @Override
        public void append(final LogEvent event) {
            events.add(event.toImmutable());
        }

        private List<LogEvent> events() {
            return events;
        }
    }
}