package com.github.fahad_charolia.pulseHook.outbox;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OutboxMetricsTest {

    private OutboxRepository repository;
    private SimpleMeterRegistry registry;
    private OutboxMetrics metrics;

    @BeforeEach
    void setUp() {
        repository = mock(OutboxRepository.class);
        registry = new SimpleMeterRegistry();
        metrics = new OutboxMetrics(repository, registry);
    }

    private double gauge(String name) {
        return registry.get(name).gauge().value();
    }

    @Test
    void emptyOutbox_reportsZeros() {
        when(repository.count()).thenReturn(0L);
        when(repository.countByAttemptsGreaterThan(0)).thenReturn(0L);
        when(repository.findOldestCreatedAt()).thenReturn(null);

        metrics.refresh();

        assertThat(gauge("pulsehook.outbox.size")).isZero();
        assertThat(gauge("pulsehook.outbox.failing")).isZero();
        assertThat(gauge("pulsehook.outbox.oldest.age.seconds")).isZero();
    }

    @Test
    void backlog_isReportedWithTheAgeOfTheOldestRow() {
        when(repository.count()).thenReturn(42L);
        when(repository.countByAttemptsGreaterThan(0)).thenReturn(7L);
        when(repository.findOldestCreatedAt()).thenReturn(OffsetDateTime.now().minusSeconds(90));

        metrics.refresh();

        assertThat(gauge("pulsehook.outbox.size")).isEqualTo(42);
        assertThat(gauge("pulsehook.outbox.failing")).isEqualTo(7);
        assertThat(gauge("pulsehook.outbox.oldest.age.seconds")).isCloseTo(90, within(3.0));
    }

    @Test
    void databaseError_keepsTheLastValues() {
        when(repository.count()).thenReturn(5L).thenThrow(new RuntimeException("db down"));
        when(repository.countByAttemptsGreaterThan(0)).thenReturn(0L);
        when(repository.findOldestCreatedAt()).thenReturn(null);
        metrics.refresh();

        metrics.refresh();                     // must not throw

        assertThat(gauge("pulsehook.outbox.size")).isEqualTo(5);
    }
}
