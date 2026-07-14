package com.github.fahad_charolia.pulseHook.messaging;

import com.github.fahad_charolia.pulseHook.event.domain.WebhookEvent;
import lombok.Value;

@Value
public class StuckEvent {

    WebhookEvent event;
    int nextAttemptNumber;
    String targetEndpointId; // null for zero-attempt events (fan-out)
    String reason; // for structured logging only

    public static StuckEvent neverDelivered(WebhookEvent e) {
        return new StuckEvent(e, 1, null, "NEVER_REACHED_KAFKA");
    }

    public static StuckEvent retryStuck(WebhookEvent e, String endpointId, int existingAttemptCount) {
        return new StuckEvent(e, existingAttemptCount + 1, endpointId, "RETRY_PUBLISH_FAILED");
    }

}