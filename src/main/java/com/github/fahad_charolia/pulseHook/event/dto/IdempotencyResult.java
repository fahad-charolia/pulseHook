package com.github.fahad_charolia.pulseHook.event.dto;

import lombok.Value;

@Value
public class IdempotencyResult {

    boolean isNew;
    String  newEventId;      // set when isNew = true
    String  existingEventId; // set when isNew = false

    public static IdempotencyResult newEvent(String id) {
        return new IdempotencyResult(true, id, null);
    }
    public static IdempotencyResult duplicate(String id) {
        return new IdempotencyResult(false, null, id);
    }

}
