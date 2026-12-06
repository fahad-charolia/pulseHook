package com.github.fahad_charolia.pulseHook.common.util;

import com.github.fahad_charolia.pulseHook.config.PulseHookProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class NodeIdAllocatorTest {

    private StringRedisTemplate redis;
    private ValueOperations<String, String> ops;
    private PulseHookProperties props;
    private final int start = (int) NodeIdAllocator.hostnameHash();

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        redis = mock(StringRedisTemplate.class);
        ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        props = new PulseHookProperties();
    }

    private NodeIdAllocator allocator(Long configured) {
        return new NodeIdAllocator(redis, props, configured);
    }

    @Test
    void explicitNodeId_winsAndRedisIsNeverUsed() {
        NodeIdAllocator a = allocator(42L);
        assertThat(a.nodeId()).isEqualTo(42);
        assertThat(a.source()).isEqualTo(NodeIdAllocator.Source.CONFIGURED);
        verifyNoInteractions(redis);
    }

    @Test
    void explicitNodeIdOutOfRange_isRejected() {
        assertThatThrownBy(() -> allocator(1024L).nodeId()).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> allocator(-1L).nodeId()).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void freeNumber_isLeasedWithTtl() {
        when(ops.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(true);
        NodeIdAllocator a = allocator(null);
        assertThat(a.nodeId()).isEqualTo(start);
        assertThat(a.source()).isEqualTo(NodeIdAllocator.Source.REDIS_LEASE);
        verify(ops).setIfAbsent(eq(NodeIdAllocator.key(start)), anyString(), eq(Duration.ofSeconds(30)));
        a.release();
    }

    @Test
    void takenNumbers_areSkipped_untilAFreeOneIsFound() {
        when(ops.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(false);
        when(ops.setIfAbsent(eq(NodeIdAllocator.key((start + 2) % 1024)), anyString(), any(Duration.class))).thenReturn(true);
        NodeIdAllocator a = allocator(null);
        assertThat(a.nodeId()).isEqualTo((start + 2) % 1024);
        a.release();
    }

    @Test
    void numbersWrapAroundAtTheEndOfTheRange() {
        when(ops.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(false);
        when(ops.setIfAbsent(eq(NodeIdAllocator.key(0)), anyString(), any(Duration.class))).thenReturn(true);
        NodeIdAllocator a = allocator(null);
        assertThat(a.nodeId()).isEqualTo(0);
        a.release();
    }

    @Test
    void redisDownAtStartup_fallsBackToHostnameHash_insteadOfFailingTheBoot() {
        when(ops.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenThrow(new RedisConnectionFailureException("down"));
        NodeIdAllocator a = allocator(null);
        assertThat(a.nodeId()).isEqualTo(start);
        assertThat(a.source()).isEqualTo(NodeIdAllocator.Source.HOSTNAME_HASH);
    }

    @Test
    void allNumbersLeased_fallsBackToHostnameHash() {
        when(ops.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(false);
        assertThat(allocator(null).source()).isEqualTo(NodeIdAllocator.Source.HOSTNAME_HASH);
    }

    @Test
    void hostnameStrategy_skipsRedisEntirely() {
        props.getNodeId().setStrategy(PulseHookProperties.NodeId.Strategy.HOSTNAME);
        NodeIdAllocator a = allocator(null);
        assertThat(a.source()).isEqualTo(NodeIdAllocator.Source.HOSTNAME_HASH);
        verifyNoInteractions(redis);
    }

    @Test
    void nodeIdIsStableOnceResolved() {
        when(ops.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(true);
        NodeIdAllocator a = allocator(null);
        long first = a.nodeId();
        assertThat(a.nodeId()).isEqualTo(first);
        verify(ops).setIfAbsent(anyString(), anyString(), any(Duration.class)); // claimed exactly once
        a.release();
    }

    @Test
    void release_givesTheNumberBack_onlyWhenItWasLeased() {
        when(ops.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(true);
        NodeIdAllocator leased = allocator(null);
        leased.nodeId();
        leased.release();
        verify(redis).execute(any(RedisScript.class), eq(List.of(NodeIdAllocator.key(start))), any());

        StringRedisTemplate other = mock(StringRedisTemplate.class);
        NodeIdAllocator configured = new NodeIdAllocator(other, props, 5L);
        configured.nodeId();
        configured.release();
        verify(other, never()).execute(any(RedisScript.class), anyList(), any());
    }

    @Test
    void renewal_keepsTheLeaseAlive_andReclaimsAfterExpiry() {
        when(ops.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(true);
        NodeIdAllocator a = allocator(null);
        a.nodeId();

        when(redis.execute(any(RedisScript.class), anyList(), any(Object[].class))).thenReturn(1L);
        a.renew(start, 30_000);                                  // still ours: nothing else happens
        verify(ops).setIfAbsent(anyString(), anyString(), any(Duration.class)); // only the initial claim

        when(redis.execute(any(RedisScript.class), anyList(), any(Object[].class))).thenReturn(0L); // expired (Redis flushed)
        a.renew(start, 30_000);                                  // free again -> re-claimed
        verify(ops, org.mockito.Mockito.times(2)).setIfAbsent(anyString(), anyString(), any(Duration.class));
        a.release();
    }

    @Test
    void renewalErrors_neverEscape() {
        when(ops.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(true);
        NodeIdAllocator a = allocator(null);
        a.nodeId();
        when(redis.execute(any(RedisScript.class), anyList(), any(Object[].class))).thenThrow(new RedisConnectionFailureException("down"));
        a.renew(start, 30_000); // must not throw (it runs on a background thread)
        a.release();
    }
}
