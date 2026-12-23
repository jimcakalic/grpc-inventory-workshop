package com.workshop.grpc.registry;

import com.workshop.grpc.registry.proto.EndpointSnapshot;
import io.grpc.stub.StreamObserver;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Thread-safe in-memory catalog of active service endpoints and subscribed watch observers.
 *
 * <p>Follows the "Ask, Don't Tell" principle: callers ask the catalog to record heartbeats,
 * evict terminated instances, expire stale entries, or subscribe watchers rather than reading
 * and mutating underlying maps directly.</p>
 */
@Component
public final class EndpointCatalog {

    private static final Logger LOG = LoggerFactory.getLogger(EndpointCatalog.class);

    private final Map<String, RegisteredEndpoint> endpointsById;
    private final Map<String, Set<StreamObserver<EndpointSnapshot>>> watchersByService;
    private final AtomicLong revisionCounter;
    private final Clock clock;

    /**
     * Constructs an endpoint catalog wired to Micrometer gauges and a system UTC clock.
     *
     * @param meterRegistry Micrometer registry for tracking active endpoint counts
     */
    @Autowired
    public EndpointCatalog(final MeterRegistry meterRegistry) {
        this(meterRegistry, Clock.systemUTC());
    }

    /**
     * Package-private constructor allowing deterministic clock injection in unit tests.
     *
     * @param meterRegistry Micrometer registry
     * @param clock         time source for heartbeat expiration checks
     */
    @SuppressWarnings("PMD.CommentDefaultAccessModifier")
    EndpointCatalog(final MeterRegistry meterRegistry, final Clock clock) {
        Objects.requireNonNull(meterRegistry, "meterRegistry must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.endpointsById = new ConcurrentHashMap<>();
        this.watchersByService = new ConcurrentHashMap<>();
        this.revisionCounter = new AtomicLong(0L);
        Gauge.builder("workshop.registry.endpoints.active", endpointsById, Map::size)
                .description("Count of active inventory server endpoints registered")
                .register(meterRegistry);
    }

    /**
     * Records a registration or heartbeat and broadcasts a topology update if the endpoint set changed.
     *
     * @param endpoint latest endpoint memento
     */
    @SuppressWarnings("PMD.GuardLogStatement")
    public void recordHeartbeat(final RegisteredEndpoint endpoint) {
        Objects.requireNonNull(endpoint, "endpoint must not be null");
        final RegisteredEndpoint previous = endpointsById.put(endpoint.instanceId(), endpoint);
        if (hasTopologyChanged(previous, endpoint)) {
            LOG.info(
                    "Registered endpoint '{}' ({}:{}) for shard {}/{}",
                    endpoint.instanceId(),
                    endpoint.host(),
                    endpoint.port(),
                    endpoint.shardId(),
                    endpoint.totalShards());
            broadcastSnapshot(endpoint.serviceName());
        }
    }

    /**
     * Immediately removes an instance when its heartbeat stream closes or terminates.
     *
     * @param instanceId identifier of the terminated instance
     */
    @SuppressWarnings("PMD.GuardLogStatement")
    public void evictInstance(final String instanceId) {
        if (instanceId == null || instanceId.isBlank()) {
            return;
        }
        final RegisteredEndpoint removed = endpointsById.remove(instanceId);
        if (removed != null) {
            LOG.info("Evicted endpoint '{}' from service '{}'", instanceId, removed.serviceName());
            broadcastSnapshot(removed.serviceName());
        }
    }

    /**
     * Evicts any endpoint whose last heartbeat exceeds the configured timeout window.
     *
     * @param maxAge maximum allowed duration since last heartbeat
     */
    public void evictExpiredEndpoints(final Duration maxAge) {
        Objects.requireNonNull(maxAge, "maxAge must not be null");
        final Instant cutoff = clock.instant().minus(maxAge);
        final List<String> expiredIds = endpointsById.values().stream()
                .filter(ep -> ep.lastHeartbeatAt().isBefore(cutoff))
                .map(RegisteredEndpoint::instanceId)
                .toList();
        expiredIds.forEach(this::evictInstance);
    }

    /**
     * Registers a watch stream observer and immediately pushes the current topology snapshot.
     *
     * @param serviceName logical service name to observe
     * @param observer    gRPC response stream observer
     */
    public void subscribeWatcher(
            final String serviceName,
            final StreamObserver<EndpointSnapshot> observer) {
        Objects.requireNonNull(serviceName, "serviceName must not be null");
        Objects.requireNonNull(observer, "observer must not be null");
        watchersByService
                .computeIfAbsent(serviceName, key -> new CopyOnWriteArraySet<>())
                .add(observer);
        observer.onNext(buildSnapshot(serviceName, revisionCounter.get()));
    }

    /**
     * Unregisters a watch stream observer upon stream completion or cancellation.
     *
     * @param serviceName logical service name
     * @param observer    observer to remove
     */
    public void unsubscribeWatcher(
            final String serviceName,
            final StreamObserver<EndpointSnapshot> observer) {
        final Set<StreamObserver<EndpointSnapshot>> observers = watchersByService.get(serviceName);
        if (observers != null) {
            observers.remove(observer);
        }
    }

    private void broadcastSnapshot(final String serviceName) {
        final long nextRevision = revisionCounter.incrementAndGet();
        final EndpointSnapshot snapshot = buildSnapshot(serviceName, nextRevision);
        final Set<StreamObserver<EndpointSnapshot>> observers = watchersByService.get(serviceName);
        if (observers == null || observers.isEmpty()) {
            return;
        }
        for (final StreamObserver<EndpointSnapshot> observer : observers) {
            try {
                observer.onNext(snapshot);
            } catch (IllegalStateException | io.grpc.StatusRuntimeException ex) {
                LOG.debug("Removing inactive watch subscriber for '{}'", serviceName);
                observers.remove(observer);
            }
        }
    }

    private EndpointSnapshot buildSnapshot(final String serviceName, final long revision) {
        final EndpointSnapshot.Builder builder = EndpointSnapshot.newBuilder()
                .setServiceName(serviceName)
                .setRevision(revision);
        endpointsById.values().stream()
                .filter(ep -> ep.serviceName().equals(serviceName))
                .sorted(Comparator.comparingInt(RegisteredEndpoint::shardId)
                        .thenComparing(RegisteredEndpoint::instanceId))
                .map(RegisteredEndpoint::toProto)
                .forEach(builder::addEndpoints);
        return builder.build();
    }

    private static boolean hasTopologyChanged(
            final RegisteredEndpoint previous,
            final RegisteredEndpoint current) {
        final boolean changed;
        if (previous == null) {
            changed = true;
        } else {
            changed = !previous.host().equals(current.host())
                    || previous.port() != current.port()
                    || previous.shardId() != current.shardId()
                    || previous.totalShards() != current.totalShards();
        }
        return changed;
    }
}
