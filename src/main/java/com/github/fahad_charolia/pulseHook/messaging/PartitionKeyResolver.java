package com.github.fahad_charolia.pulseHook.messaging;

import com.github.fahad_charolia.pulseHook.config.PulseHookProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Chooses the Kafka record key, which decides the partition and therefore how much parallelism a tenant gets.
 * See {@link PulseHookProperties.Kafka#getPartitionKey()}.
 */
@Component
@RequiredArgsConstructor
public class PartitionKeyResolver {

    private final PulseHookProperties properties;

    public String keyFor(String tenantId, String eventId) {
        PulseHookProperties.Kafka kafka = properties.getKafka();
        return switch (kafka.getPartitionKey()) {
            case TENANT -> tenantId;
            case EVENT -> eventId;
            // The bucket depends only on the event id, so every retry of an event keeps the same key.
            case TENANT_SPREAD -> tenantId + "#" + bucket(eventId, kafka.getSpreadBuckets());
        };
    }

    static int bucket(String eventId, int buckets) {
        int h = eventId.hashCode();
        h ^= (h >>> 16);                 // mix the high bits in; ids are nearly sequential numbers
        h *= 0x9E3779B1;
        return Math.floorMod(h, buckets);
    }
}
