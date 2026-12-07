package com.github.fahad_charolia.pulseHook.outbox;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Backlog gauges for the outbox. In normal operation all three are about 0: rows are relayed within milliseconds.
 * <ul>
 *   <li>{@code pulsehook.outbox.size}: rows waiting to be published.</li>
 *   <li>{@code pulsehook.outbox.oldest.age.seconds}: how long the oldest row has been waiting.</li>
 *   <li>{@code pulsehook.outbox.failing}: rows whose publish failed at least once (Kafka down, poison row).</li>
 * </ul>
 * A growing size with a growing age means events are accepted but not leaving the system: alert on it.
 */
@Component
@Slf4j
public class OutboxMetrics {

    private final OutboxRepository repository;
    private final AtomicLong size = new AtomicLong();
    private final AtomicLong oldestAgeSeconds = new AtomicLong();
    private final AtomicLong failing = new AtomicLong();

    public OutboxMetrics(OutboxRepository repository, MeterRegistry registry) {
        this.repository = repository;
        // Gauges keep only a weak reference to what they read; the fields above hold the strong references.
        Gauge.builder("pulsehook.outbox.size", size, AtomicLong::doubleValue)
                .description("Messages waiting in the outbox").register(registry);
        Gauge.builder("pulsehook.outbox.oldest.age.seconds", oldestAgeSeconds, AtomicLong::doubleValue)
                .description("Age of the oldest message waiting in the outbox").baseUnit("seconds").register(registry);
        Gauge.builder("pulsehook.outbox.failing", failing, AtomicLong::doubleValue)
                .description("Outbox messages whose publish failed at least once").register(registry);
    }

    @Scheduled(fixedDelayString = "${pulsehook.outbox.metrics-refresh:10s}")
    public void refresh() {
        try {
            size.set(repository.count());
            failing.set(repository.countByAttemptsGreaterThan(0));
            OffsetDateTime oldest = repository.findOldestCreatedAt();
            oldestAgeSeconds.set(oldest == null ? 0 : Math.max(0, Duration.between(oldest, OffsetDateTime.now()).toSeconds()));
        } catch (Exception ex) {
            // Never let a metrics query break anything; the gauges just keep their last values.
            log.debug("Outbox metrics refresh failed: {}", ex.toString());
        }
    }
}
