package com.workshop.transport.telemetry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.grpc.Status;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class GrpcTransportMetricsTest {

    @Test
    void recordsRpcCallsMessagesOutcomesLatencyAndActiveCallsExactlyOnce() {
        final SimpleMeterRegistry registry = new SimpleMeterRegistry();
        final GrpcTransportMetrics metrics = new GrpcTransportMetrics(registry, 100);
        final GrpcTransportMetrics.RpcMeasurement measurement = metrics.startRpc("server", "demo.Service/Unary");

        measurement.recordRequest();
        measurement.recordResponse();
        assertEquals(1.0, registry.get("grpc.transport.rpc.active")
                .tags("side", "server", "method", "demo.Service/Unary").gauge().value());
        measurement.complete(Status.Code.OK);
        measurement.complete(Status.Code.INTERNAL);

        assertEquals(1.0, registry.get("grpc.transport.rpc.calls")
                .tags("side", "server", "method", "demo.Service/Unary").counter().count());
        assertEquals(1.0, registry.get("grpc.transport.rpc.messages")
                .tags("side", "server", "method", "demo.Service/Unary", "direction", "request")
                .counter().count());
        assertEquals(1.0, registry.get("grpc.transport.rpc.messages")
                .tags("side", "server", "method", "demo.Service/Unary", "direction", "response")
                .counter().count());
        assertEquals(1.0, registry.get("grpc.transport.rpc.outcomes")
                .tags("side", "server", "method", "demo.Service/Unary", "status", "ok")
                .counter().count());
        assertEquals(1L, registry.get("grpc.transport.rpc.duration")
                .tags("side", "server", "method", "demo.Service/Unary", "status", "ok")
                .timer().count());
        assertEquals(0.0, registry.get("grpc.transport.rpc.active")
                .tags("side", "server", "method", "demo.Service/Unary").gauge().value());
        assertEquals(2, registry.getMeters().stream()
                .filter(meter -> meter.getId().getName().equals("grpc.transport.rpc.calls"))
                .findFirst().orElseThrow().getId().getTags().size());
        registry.close();
    }

    @Test
    void recordsActiveFramesAndDeadlineTimeoutWithOnlyFixedTags() {
        final SimpleMeterRegistry registry = new SimpleMeterRegistry();
        final GrpcTransportMetrics metrics = new GrpcTransportMetrics(registry, 100);

        metrics.frameStarted();
        assertEquals(1.0, registry.get("grpc.transport.frames.active").tags("side", "client").gauge().value());
        metrics.frameTimedOut();
        metrics.frameFinished();

        assertEquals(0.0, registry.get("grpc.transport.frames.active").tags("side", "client").gauge().value());
        assertEquals(1.0, registry.get("grpc.transport.frames.timeouts").tags("side", "client").counter().count());
        assertEquals(1, registry.getMeters().stream()
                .filter(meter -> meter.getId().getName().equals("grpc.transport.frames.timeouts"))
                .findFirst().orElseThrow().getId().getTags().size());
        registry.close();
    }

    @Test
    void tracksStreamingCallsSeparatelyFromUnaryRpcActivity() {
        final SimpleMeterRegistry registry = new SimpleMeterRegistry();
        final GrpcTransportMetrics metrics = new GrpcTransportMetrics(registry, 100);
        final GrpcTransportMetrics.RpcMeasurement measurement = metrics.startRpc("client", "demo.Service/Bidi", true);

        assertEquals(1.0, registry.get("grpc.transport.streams.active")
                .tags("side", "client", "method", "demo.Service/Bidi").gauge().value());
        measurement.complete(Status.Code.OK);
        assertEquals(0.0, registry.get("grpc.transport.streams.active")
                .tags("side", "client", "method", "demo.Service/Bidi").gauge().value());
        registry.close();
    }

    @Test
    void rejectsUnsupportedMetricDimensionsAndNullCompletionStatus() {
        final SimpleMeterRegistry registry = new SimpleMeterRegistry();
        final GrpcTransportMetrics metrics = new GrpcTransportMetrics(registry, 100);
        final GrpcTransportMetrics.RpcMeasurement measurement = metrics.startRpc("client", "demo.Service/Stream");

        assertThrows(NullPointerException.class, () -> new GrpcTransportMetrics(null, 100));
        assertThrows(IllegalArgumentException.class, () -> metrics.startRpc("unknown", "demo.Service/Stream"));
        assertThrows(IllegalArgumentException.class, () -> metrics.startRpc("client", null));
        assertThrows(IllegalArgumentException.class, () -> metrics.startRpc("client", " "));
        assertThrows(NullPointerException.class, () -> measurement.complete(null));
        measurement.complete(Status.Code.CANCELLED);
        registry.close();
    }

    @Test
    void aggregatesMethodsBeyondTheConfiguredCardinalityBudget() {
        final SimpleMeterRegistry registry = new SimpleMeterRegistry();
        final GrpcTransportMetrics metrics = new GrpcTransportMetrics(registry, 2);

        complete(metrics, "service/First");
        complete(metrics, "service/First");
        complete(metrics, "__overflow__");
        complete(metrics, "service/Second");
        complete(metrics, "service/Third");
        complete(metrics, "service/Fourth");
        complete(metrics, "service/Third");

        assertEquals(2.0, registry.get("grpc.transport.rpc.calls")
                .tags("side", "client", "method", "service/First").counter().count());
        assertEquals(1.0, registry.get("grpc.transport.rpc.calls")
                .tags("side", "client", "method", "service/Second").counter().count());
        assertEquals(4.0, registry.get("grpc.transport.rpc.calls")
                .tags("side", "client", "method", "__overflow__").counter().count());
        assertEquals(3, registry.getMeters().stream()
                .filter(meter -> meter.getId().getName().equals("grpc.transport.rpc.calls"))
                .map(meter -> meter.getId().getTag("method"))
                .distinct()
                .count());
        registry.close();
    }

    @Test
    void rejectsNonPositiveMethodTagBudgets() {
        final SimpleMeterRegistry registry = new SimpleMeterRegistry();
        assertThrows(IllegalArgumentException.class, () -> new GrpcTransportMetrics(registry, 0));
        registry.close();
    }

    @Test
    void boundsMethodLabelsWhenManyRpcMethodsAreRegisteredConcurrently() throws Exception {
        final int methodBudget = 8;
        final int rpcCount = 64;
        final SimpleMeterRegistry registry = new SimpleMeterRegistry();
        final GrpcTransportMetrics metrics = new GrpcTransportMetrics(registry, methodBudget);
        final ExecutorService workers = Executors.newFixedThreadPool(methodBudget);
        final CountDownLatch workersReady = new CountDownLatch(methodBudget);
        final CountDownLatch beginRpcRegistration = new CountDownLatch(1);
        final List<Future<?>> registrations = new ArrayList<>();

        try {
            for (int index = 0; index < rpcCount; index++) {
                final int methodIndex = index;
                registrations.add(workers.submit(() -> {
                    workersReady.countDown();
                    beginRpcRegistration.await();
                    metrics.startRpc("client", "service/Method" + methodIndex).complete(Status.Code.OK);
                    return null;
                }));
            }
            assertTrue(workersReady.await(5, TimeUnit.SECONDS));
            beginRpcRegistration.countDown();
            for (final Future<?> registration : registrations) {
                registration.get(5, TimeUnit.SECONDS);
            }

            final HashSet<String> methodLabels = new HashSet<>();
            registry.getMeters().stream()
                    .filter(meter -> meter.getId().getName().equals("grpc.transport.rpc.calls"))
                    .map(meter -> meter.getId().getTag("method"))
                    .forEach(methodLabels::add);
            assertEquals(methodBudget + 1, methodLabels.size());
            assertTrue(methodLabels.contains("__overflow__"));
        } finally {
            beginRpcRegistration.countDown();
            workers.shutdownNow();
            assertTrue(workers.awaitTermination(5, TimeUnit.SECONDS));
            registry.close();
        }
    }

    private static void complete(final GrpcTransportMetrics metrics, final String method) {
        metrics.startRpc("client", method).complete(Status.Code.OK);
    }
}