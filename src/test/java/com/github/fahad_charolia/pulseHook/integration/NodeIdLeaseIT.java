package com.github.fahad_charolia.pulseHook.integration;

import com.github.fahad_charolia.pulseHook.common.util.NodeIdAllocator;
import com.github.fahad_charolia.pulseHook.config.PulseHookProperties;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

/** Real Redis: instances that start side by side get different node ids, and a released id is reusable. */
class NodeIdLeaseIT extends BaseIntegrationTest {

    @Autowired
    private PulseHookProperties properties;

    @Autowired
    private NodeIdAllocator runningInstance;

    @Test
    void theRunningApp_leasedItsNodeIdFromRedis_withoutAnyConfiguration() {
        assertThat(runningInstance.source()).isEqualTo(NodeIdAllocator.Source.REDIS_LEASE);
        assertThat(runningInstance.nodeId()).isBetween(0L, 1023L);
    }

    @Test
    void twoInstancesStartingAtTheSameTime_getDifferentIds_andAReleasedIdIsReused() {
        NodeIdAllocator a = new NodeIdAllocator(redisTemplate, properties, null);
        NodeIdAllocator b = new NodeIdAllocator(redisTemplate, properties, null);
        NodeIdAllocator c = new NodeIdAllocator(redisTemplate, properties, null);
        try {
            long idA = a.nodeId();
            long idB = b.nodeId();
            long idC = c.nodeId();
            assertThat(java.util.Set.of(idA, idB, idC)).hasSize(3);          // never the same number twice
            assertThat(redisTemplate.hasKey("pulsehook:node-id:" + idA)).isTrue();
            assertThat(redisTemplate.getExpire("pulsehook:node-id:" + idA)).isPositive(); // has a lease TTL

            a.release();                                                      // instance A shuts down
            assertThat(redisTemplate.hasKey("pulsehook:node-id:" + idA)).isFalse();

            NodeIdAllocator d = new NodeIdAllocator(redisTemplate, properties, null);
            try {
                assertThat(d.nodeId()).isEqualTo(idA);                        // its number is available again
            } finally {
                d.release();
            }
        } finally {
            a.release();
            b.release();
            c.release();
        }
    }
}
