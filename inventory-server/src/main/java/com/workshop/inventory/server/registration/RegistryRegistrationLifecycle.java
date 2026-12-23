package com.workshop.inventory.server.registration;

import com.workshop.grpc.registry.proto.RegistrationAck;
import com.workshop.grpc.registry.proto.RegistrationRequest;
import com.workshop.grpc.registry.proto.RegistryServiceGrpc;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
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
    private final long heartbeatMillis;
    private final AtomicBoolean running;
    private final AtomicReference<StreamObserver<RegistrationRequest>> activeStream;
    private final ReentrantLock connectionLock;
    private ScheduledExecutorService scheduler;
    private ScheduledFuture<?> heartbeatTask;

    /**
     * Creates the registration lifecycle from externally managed transport and shard properties.
     *
     * @param registryChannel shared channel to the registry service
     * @param identity validated instance registration data
     * @param heartbeatMillis heartbeat period in milliseconds
     */
    public RegistryRegistrationLifecycle(
            final ManagedChannel registryChannel,
            final ShardIdentity identity,
            @Value("${grpc.registration.heartbeat-interval-ms:2000}") final long heartbeatMillis) {
        this.registryChannel = Objects.requireNonNull(registryChannel, "registryChannel must not be null");
        this.identity = Objects.requireNonNull(identity, "identity must not be null");
        if (heartbeatMillis <= 0) {
            throw new IllegalArgumentException("heartbeatMillis must be positive");
        }
        this.heartbeatMillis = heartbeatMillis;
        this.running = new AtomicBoolean();
        this.activeStream = new AtomicReference<>();
        this.connectionLock = new ReentrantLock();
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
        if (running.compareAndSet(true, false)) {
            heartbeatTask.cancel(false);
            final StreamObserver<RegistrationRequest> stream = activeStream.getAndSet(null);
            if (stream != null) {
                stream.onCompleted();
            }
            scheduler.shutdownNow();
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
        connect();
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
            if (running.get() && activeStream.get() == null) {
                final AtomicReference<StreamObserver<RegistrationRequest>> callReference = new AtomicReference<>();
                final StreamObserver<RegistrationAck> responseObserver = new StreamObserver<>() {
                @Override
                public void onNext(final RegistrationAck acknowledgement) {
                    if (!acknowledgement.getAccepted()) {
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
            connect();
        } else {
            sendHeartbeat(stream);
        }
    }

    private void sendHeartbeat(final StreamObserver<RegistrationRequest> activeStream) {
        if (running.get()) {
            try {
                activeStream.onNext(RegistrationRequest.newBuilder()
                        .setInstanceId(identity.instanceId())
                        .setServiceName(identity.serviceName())
                        .setHost(identity.host())
                        .setPort(identity.port())
                        .setShardId(identity.shardId())
                        .setTotalShards(identity.totalShards())
                        .build());
            } catch (IllegalStateException exception) {
                clearAndReconnect(activeStream);
            }
        }
    }

    private void clearAndReconnect(final StreamObserver<RegistrationRequest> failedStream) {
        if (failedStream != null && activeStream.compareAndSet(failedStream, null) && running.get()) {
            try {
                scheduler.schedule(this::connect, heartbeatMillis, TimeUnit.MILLISECONDS);
            } catch (RejectedExecutionException exception) {
                running.set(false);
            }
        }
    }
}