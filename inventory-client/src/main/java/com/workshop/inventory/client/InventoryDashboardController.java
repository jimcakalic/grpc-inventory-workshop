package com.workshop.inventory.client;

import com.workshop.grpc.inventory.proto.ProductRecord;
import java.io.IOException;
import java.util.Objects;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import org.springframework.web.util.HtmlUtils;

/**
 * Serves the workshop dashboard and translates shard product snapshots into named SSE events.
 */
@Controller
public final class InventoryDashboardController {

    private final InventorySnapshotFeed snapshotFeed;

    /**
     * Creates the dashboard controller backed by the client snapshot feed.
     *
     * @param snapshotFeed subscription source for live product mementos
     */
    public InventoryDashboardController(final InventorySnapshotFeed snapshotFeed) {
        this.snapshotFeed = Objects.requireNonNull(snapshotFeed, "snapshotFeed must not be null");
    }

    /**
     * Renders the htmx dashboard template.
     *
     * @return Thymeleaf template name
     */
    @GetMapping("/")
    public String dashboard() {
        return "dashboard";
    }

    /**
     * Opens a long-lived SSE response and registers cleanup for all terminal emitter callbacks.
     *
     * @return inventory snapshot event stream
     */
    @GetMapping(value = "/events/inventory", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @SuppressWarnings("PMD.CloseResource")
    public SseEmitter inventoryEvents() {
        final SseEmitter emitter = new SseEmitter(0L);
        final InventorySnapshotFeed.Subscription subscription = snapshotFeed.subscribe(
                snapshot -> sendSnapshot(emitter, snapshot));
        emitter.onCompletion(subscription::close);
        emitter.onTimeout(subscription::close);
        emitter.onError(throwable -> subscription.close());
        return emitter;
    }

    private void sendSnapshot(final SseEmitter emitter, final ProductRecord snapshot) {
        try {
            emitter.send(SseEmitter.event()
                    .name("snapshot")
                    .data(render(snapshot), MediaType.TEXT_HTML));
        } catch (IOException | IllegalStateException exception) {
            emitter.completeWithError(exception);
        }
    }

    private String render(final ProductRecord snapshot) {
        return "<article class=\"snapshot\"><strong>"
                + HtmlUtils.htmlEscape(snapshot.getSku())
                + "</strong><span>"
                + HtmlUtils.htmlEscape(snapshot.getName())
                + "</span><span>available: "
                + snapshot.getAvailable()
                + "</span><span>reserved: "
                + snapshot.getReserved()
                + "</span><span>allocated: "
                + snapshot.getAllocated()
                + "</span><span>version: "
                + snapshot.getVersion()
                + "</span><small>"
                + HtmlUtils.htmlEscape(snapshot.getServedByPod())
                + "</small></article>";
    }
}