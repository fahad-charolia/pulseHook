package com.github.fahad_charolia.pulseHook.exception;

import lombok.Getter;

@Getter
public class DuplicateEventException extends RuntimeException {

    private final String existingEventId;

    public DuplicateEventException(String existingEventId) {
        super("Event with this idempotency key already exists: " + existingEventId);
        this.existingEventId = existingEventId;
    }
}