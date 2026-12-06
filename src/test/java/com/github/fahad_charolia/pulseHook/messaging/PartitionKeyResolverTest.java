package com.github.fahad_charolia.pulseHook.messaging;

import com.github.fahad_charolia.pulseHook.config.PulseHookProperties;
import com.github.fahad_charolia.pulseHook.config.PulseHookProperties.Kafka.PartitionKey;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class PartitionKeyResolverTest {

    private final PulseHookProperties props = new PulseHookProperties();
    private final PartitionKeyResolver resolver = new PartitionKeyResolver(props);

    @Test
    void tenantMode_usesTheTenantId() {
        props.getKafka().setPartitionKey(PartitionKey.TENANT);
        assertThat(resolver.keyFor("ten_1", "evt_1")).isEqualTo("ten_1");
        assertThat(resolver.keyFor("ten_1", "evt_2")).isEqualTo("ten_1");
    }

    @Test
    void eventMode_usesTheEventId() {
        props.getKafka().setPartitionKey(PartitionKey.EVENT);
        assertThat(resolver.keyFor("ten_1", "evt_1")).isEqualTo("evt_1");
    }

    @Test
    void spreadMode_isStablePerEvent_soRetriesKeepTheirPartition() {
        props.getKafka().setPartitionKey(PartitionKey.TENANT_SPREAD);
        assertThat(resolver.keyFor("ten_1", "evt_42")).isEqualTo(resolver.keyFor("ten_1", "evt_42"));
    }

    @Test
    void spreadMode_usesAllBucketsForOneTenant() {
        props.getKafka().setPartitionKey(PartitionKey.TENANT_SPREAD);
        props.getKafka().setSpreadBuckets(4);
        Set<String> keys = new HashSet<>();
        for (long i = 0; i < 2000; i++) keys.add(resolver.keyFor("ten_1", "evt_" + (7_000_000_000L + i)));
        assertThat(keys).hasSize(4).allMatch(k -> k.startsWith("ten_1#"));
    }

    @Test
    void spreadMode_isReasonablyEven() {
        props.getKafka().setSpreadBuckets(4);
        int[] counts = new int[4];
        for (long i = 0; i < 4000; i++) counts[PartitionKeyResolver.bucket("evt_" + (7_000_000_000L + i), 4)]++;
        for (int c : counts) assertThat(c).isBetween(800, 1200);
    }

    @Test
    void oneBucket_behavesLikeTenantMode() {
        props.getKafka().setSpreadBuckets(1);
        assertThat(resolver.keyFor("ten_1", "evt_1")).isEqualTo(resolver.keyFor("ten_1", "evt_2"));
    }

    @Test
    void differentTenants_neverShareAKey() {
        assertThat(resolver.keyFor("ten_1", "evt_1")).isNotEqualTo(resolver.keyFor("ten_2", "evt_1"));
    }
}
