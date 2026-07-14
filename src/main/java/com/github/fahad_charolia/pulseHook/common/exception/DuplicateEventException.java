package com.github.fahad_charolia.pulseHook.common.exception;

import com.github.fahad_charolia.pulseHook.event.domain.WebhookEvent;
import lombok.Getter;

@Getter
public class DuplicateEventException extends RuntimeException {

    private final WebhookEvent webhookEvent;

    public DuplicateEventException(WebhookEvent webhookEvent) {
        super("Event with this idempotency key already exists: " + webhookEvent.getEventId());
        this.webhookEvent = webhookEvent;
    }
}