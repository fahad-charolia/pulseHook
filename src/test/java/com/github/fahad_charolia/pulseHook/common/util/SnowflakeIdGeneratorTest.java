package com.github.fahad_charolia.pulseHook.common.util;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.ArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SnowflakeIdGeneratorTest {

    private static final long EPOCH = 1782864000000L;

    @Test
    void ids_areStrictlyIncreasingAndUnique() {
        SnowflakeIdGenerator gen = new SnowflakeIdGenerator(7L, EPOCH);
        Set<Long> seen = new HashSet<>();
        long previous = -1;
        for (int i = 0; i < 20_000; i++) {
            long id = gen.nextId();
            assertThat(id).isGreaterThan(previous);
            assertThat(seen.add(id)).isTrue();
            previous = id;
        }
    }

    @Test
    void ids_areUniqueAcrossThreads() throws Exception {
        SnowflakeIdGenerator gen = new SnowflakeIdGenerator(1L, EPOCH);
        Set<Long> ids = ConcurrentHashMap.newKeySet();
        ExecutorService pool = Executors.newFixedThreadPool(8);
        List<Future<?>> futures = new ArrayList<>();
        for (int t = 0; t < 8; t++) {
            futures.add(pool.submit(() -> { for (int i = 0; i < 5_000; i++) ids.add(gen.nextId()); }));
        }
        for (Future<?> f : futures) f.get();
        pool.shutdown();
        assertThat(ids).hasSize(8 * 5_000);
    }

    @Test
    void parse_returnsTheConfiguredNodeId() {
        SnowflakeIdGenerator gen = new SnowflakeIdGenerator(513L, EPOCH);
        List<Long> parts = gen.parse(gen.nextId());
        assertThat(parts.get(1)).isEqualTo(513L);
        assertThat(parts.get(0)).isBetween(System.currentTimeMillis() - 5_000, System.currentTimeMillis() + 5_000);
    }

    @Test
    void differentNodes_neverProduceTheSameId() {
        SnowflakeIdGenerator a = new SnowflakeIdGenerator(1L, EPOCH);
        SnowflakeIdGenerator b = new SnowflakeIdGenerator(2L, EPOCH);
        Set<Long> ids = new HashSet<>();
        for (int i = 0; i < 5_000; i++) {
            assertThat(ids.add(a.nextId())).isTrue();
            assertThat(ids.add(b.nextId())).isTrue();
        }
    }

    @Test
    void nodeIdOutOfRange_isRejected() {
        assertThatThrownBy(() -> new SnowflakeIdGenerator(1024L, EPOCH)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SnowflakeIdGenerator(-1L, EPOCH)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void unconfiguredNodeId_isDerivedFromHostWithinRange() {
        SnowflakeIdGenerator gen = new SnowflakeIdGenerator((Long) null, EPOCH);
        long node = gen.parse(gen.nextId()).get(1);
        assertThat(node).isBetween(0L, 1023L);
    }
}
