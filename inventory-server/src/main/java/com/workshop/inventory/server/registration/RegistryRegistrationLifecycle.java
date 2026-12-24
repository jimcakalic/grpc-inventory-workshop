package com.workshop.inventory.server.registration;

import com.workshop.grpc.registry.proto.RegistrationAck;
import com.workshop.grpc.registry.proto.RegistrationRequest;
import com.workshop.grpc.registry.proto.RegistryServiceGrpc;
import com.workshop.grpc.common.retry.JitteredExponentialBackoff;
import com.workshop.inventory.server.domain.InventoryMutationAdmission;
import com.workshop.inventory.server.domain.InventoryStore;
import io.grpc.ManagedChannel;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import java.util.Objects;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * Owns the client-streaming registration heartbeat and reconnect lifecycle for one inventory shard.
 */
@SuppressWarnings({"PMD.DoNotUseThreads", "PMD.GuardLogStatement"})
@Component
public final class RegistryRegistrationLifecycle implements SmartLifecycle {

    private static final Logger LOG = LoggerFactory.getLogger(RegistryRegistrationLifecycle.class);

    private final ManagedChannel registryChannel;
    private final ShardIdentity identity;
    private final JitteredExponentialBackoff backoff;
    private final InventoryShardDrain shardDrain;
    private final long heartbeatMillis;
    private final AtomicBoolean running;
    private final AtomicReference<StreamObserver<RegistrationRequest>> activeStream;
    private final AtomicReference<StreamObserver<RegistrationRequest>> stableStream;
    private final ReentrantLock connectionLock;
    private final AtomicBoolean reconnectPending;
    private final AtomicBoolean stopping;
    private ScheduledExecutorService scheduler;
    private ScheduledFuture<?> heartbeatTask;
    private final AtomicReference<ScheduledFuture<?>> reconnectTask;


    /**
     * Creates the registration lifecycle with shared mutation draining and persistence flushing.
     *
     * @param registryChannel shared channel to the registry service
     * @param identity validated instance registration data
     * @param heartbeatMillis heartbeat period in milliseconds
     * @param backoff registry reconnection retry policy
     * @param mutationAdmission shared admission gate for inventory commands
     * @param store inventory persistence boundary to flush before deregistration
     * @param drainWaitMillis maximum wait for admitted mutations
     */
    @Autowired
    public RegistryRegistrationLifecycle(
            final ManagedChannel registryChannel,
            final ShardIdentity identity,
            @Value("${grpc.registration.heartbeat-interval-ms:2000}") final long heartbeatMillis,
            final JitteredExponentialBackoff backoff,
            final InventoryMutationAdmission mutationAdmission,
            final InventoryStore store,
            @Value("${grpc.server.shutdown-wait-ms:5000}") final long drainWaitMillis) {
        this.registryChannel = Objects.requireNonNull(registryChannel, "registryChannel must not be null");
        this.identity = Objects.requireNonNull(identity, "identity must not be null");
        this.backoff = Objects.requireNonNull(backoff, "backoff must not be null");
        this.shardDrain = new InventoryShardDrain(mutationAdmission, store, identity, drainWaitMillis);
        if (heartbeatMillis <= 0) {
            throw new IllegalArgumentException("heartbeatMillis must be positive");
        }
        this.heartbeatMillis = heartbeatMillis;
        this.running = new AtomicBoolean();
        this.activeStream = new AtomicReference<>();
        this.stableStream = new AtomicReference<>();
        this.connectionLock = new ReentrantLock();
        this.reconnectPending = new AtomicBoolean();
        this.stopping = new AtomicBoolean();
        this.reconnectTask = new AtomicReference<>();
    }

    /**
     * Starts the virtual-thread scheduler, opens the registration stream, and sends an immediate heartbeat.
     */
    @Override
    public void start() {
        if (running.compareAndSet(false, true)) {
            scheduler = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(
                    Thread.ofVirtual().name("inventory-registry-heartbeat-", 0).factory());
            connect();
            heartbeatTask = scheduler.scheduleAtFixedRate(
                    this::sendHeartbeat,
                    heartbeatMillis,
                    heartbeatMillis,
                    TimeUnit.MILLISECONDS);
        }
    }

    /**
     * Completes the registration stream and stops heartbeat scheduling.
     */
    @Override
    public void stop() {
        if (running.get() && stopping.compareAndSet(false, true)) {
            shardDrain.prepareForDeregistration();
            running.set(false);
            Optional.ofNullable(heartbeatTask).ifPresent(task -> task.cancel(false));
            reconnectPending.set(false);
            Optional.ofNullable(reconnectTask.getAndSet(null)).ifPresent(task -> task.cancel(false));
            Optional.ofNullable(activeStream.getAndSet(null)).ifPresent(StreamObserver::onCompleted);
            Optional.ofNullable(scheduler).ifPresent(ScheduledExecutorService::shutdownNow);
        }
    }

    /**
     * Stops registration before signaling Spring that shutdown is complete.
     *
     * @param callback Spring lifecycle completion callback
     */
    @Override
    public void stop(final Runnable callback) {
        stop();
        callback.run();
    }

    /**
     * Reports whether this registration lifecycle is active.
     *
     * @return true while heartbeats are scheduled
     */
    @Override
    public boolean isRunning() {
        return running.get();
    }

    /**
     * Starts this lifecycle automatically with the application context.
     *
     * @return true
     */
    @Override
    public boolean isAutoStartup() {
        return true;
    }

    /**
     * Orders registration after the gRPC server lifecycle.
     *
     * @return lifecycle phase value
     */
    @Override
    public int getPhase() {
        return 10;
    }

    /**
     * Requests an immediate registration attempt when the lifecycle is active.
     */
    public void refreshRegistration() {
        if (!reconnectPending.get()) {
            connect();
        }
    }

    /**
     * Sends an immediate heartbeat on the active registry stream, or reconnects when it is absent.
     */
    public void sendHeartbeat() {
        sendHeartbeatForActiveStream();
    }

    private void connect() {
        connectionLock.lock();
        try {
            if (running.get() && !reconnectPending.get() && activeStream.get() == null) {
                final AtomicReference<StreamObserver<RegistrationRequest>> callReference = new AtomicReference<>();
                final StreamObserver<RegistrationAck> responseObserver = new StreamObserver<>() {
                @Override
                public void onNext(final RegistrationAck acknowledgement) {
                    if (acknowledgement.getAccepted()) {
                        backoff.reset();
                    } else {
                        LOG.warn("Registry rejected instance '{}': {}", identity.instanceId(), acknowledgement.getMessage());
                    }
                }

                @Override
                public void onError(final Throwable throwable) {
                    LOG.warn("Registry registration stream interrupted for instance '{}': {}",
                            identity.instanceId(), Status.fromThrowable(throwable).getDescription());
                    clearAndReconnect(callReference.get());
                }

                @Override
                public void onCompleted() {
                    clearAndReconnect(callReference.get());
                }
                };
                final StreamObserver<RegistrationRequest> newStream =
                        RegistryServiceGrpc.newStub(registryChannel).registerAndHeartbeat(responseObserver);
                callReference.set(newStream);
                if (running.get()) {
                    activeStream.set(newStream);
                    sendHeartbeat(newStream);
                } else {
                    newStream.onCompleted();
                }
            }
        } finally {
            connectionLock.unlock();
        }
    }

    private void sendHeartbeatForActiveStream() {
        final StreamObserver<RegistrationRequest> stream = activeStream.get();
        if (stream == null) {
            if (!reconnectPending.get()) {
                connect();
            }
        } else {
            sendHeartbeat(stream);
        }
    }

    private void sendHeartbeat(final StreamObserver<RegistrationRequest> stream) {
        if (running.get()) {
            try {
                stream.onNext(RegistrationRequest.newBuilder()
                        .setInstanceId(identity.instanceId())
                        .setServiceName(identity.serviceName())
                        .setHost(identity.host())
                        .setPort(identity.port())
                        .setShardId(identity.shardId())
                        .setTotalShards(identity.totalShards())
                        .build());
                if (this.activeStream.compareAndSet(stream, stream)) {
                    if (stableStream.compareAndSet(stream, stream)) {
                        backoff.reset();
                    } else {
                        stableStream.set(stream);
                    }
                }
            } catch (IllegalStateException exception) {
                clearAndReconnect(stream);
            }
        }
    }

    private void clearAndReconnect(final StreamObserver<RegistrationRequest> failedStream) {
        if (failedStream != null && activeStream.compareAndSet(failedStream, null) && running.get()) {
            scheduleReconnect();
        }
    }

    private void scheduleReconnect() {
        if (reconnectPending.compareAndSet(false, true)) {
            try {
                final ScheduledFuture<?> task = scheduler.schedule(() -> {
                    reconnectTask.set(null);
                    reconnectPending.set(false);
                    connect();
                }, backoff.nextDelay().toNanos(), TimeUnit.NANOSECONDS);
                reconnectTask.set(task);
            } catch (RejectedExecutionException exception) {
                reconnectPending.set(false);
                running.set(false);
            }
        }
    }
}