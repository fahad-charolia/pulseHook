package com.github.fahad_charolia.pulseHook.messaging;

import com.github.fahad_charolia.pulseHook.domain.WebhookEvent;
import lombok.Value;

@Value
public class StuckEvent {

    WebhookEvent event;
    int nextAttemptNumber;
    String reason; // for structured logging only

    public static StuckEvent neverDelivered(WebhookEvent e) {
        return new StuckEvent(e, 1, "NEVER_REACHED_KAFKA");
    }

    public static StuckEvent retryStuck(WebhookEvent e, int existingAttemptCount) {
        return new StuckEvent(e, existingAttemptCount + 1, "RETRY_PUBLISH_FAILED");
    }

}