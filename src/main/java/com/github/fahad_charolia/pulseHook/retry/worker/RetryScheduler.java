package com.github.fahad_charolia.pulseHook.retry.worker;

import com.github.fahad_charolia.pulseHook.common.lock.DbAdvisoryLock;
import com.github.fahad_charolia.pulseHook.delivery.domain.DeliveryAttempt;
import com.github.fahad_charolia.pulseHook.config.PulseHookProperties;
import com.github.fahad_charolia.pulseHook.delivery.worker.RecoveryCooldown;
import com.github.fahad_charolia.pulseHook.delivery.worker.StuckEventDetector;
import com.github.fahad_charolia.pulseHook.event.domain.WebhookEvent;
import com.github.fahad_charolia.pulseHook.event.domain.enums.EventStatus;
import com.github.fahad_charolia.pulseHook.messaging.EventPublisher;
import com.github.fahad_charolia.pulseHook.messaging.StuckEvent;
import com.github.fahad_charolia.pulseHook.delivery.repository.DeliveryAttemptRepository;
import com.github.fahad_charolia.pulseHook.event.repository.WebhookEventRepository;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

@Component
@RequiredArgsConstructor
@Slf4j
public class RetryScheduler {

    // Advisory-lock keys: only one instance in the cluster runs each job per tick.
    private static final long LOCK_PROCESS_RETRIES = 7_001L;
    private static final long LOCK_RECOVER_STUCK   = 7_002L;

    private final WebhookEventRepository eventRepository;
    private final DeliveryAttemptRepository attemptRepository;
    private final EventPublisher eventPublisher;
    private final StuckEventDetector stuckEventDetector;
    private final DbAdvisoryLock advisoryLock;
    private final RecoveryCooldown recoveryCooldown;
    private final PulseHookProperties properties;

    // Runs every 30 seconds. fixedDelay (not fixedRate) ensures no overlap:
    //      next execution starts 30s AFTER the previous one completes.
    @Scheduled(fixedDelayString = "${pulsehook.retry.poll-interval:30s}")
    @Transactional
    public void processRetries(){
        // With several instances every one of them runs this method. Without the lock they would
        // select the same due rows and republish duplicates. Held until this transaction ends.
        if (!advisoryLock.tryLock(LOCK_PROCESS_RETRIES)) {
            log.debug("Retry scheduler: another instance holds the lock, skipping tick");
            return;
        }

        OffsetDateTime now =  OffsetDateTime.now(ZoneOffset.UTC);

        List<DeliveryAttempt> due = attemptRepository.findRetriableAttempts(now, PageRequest.of(0, properties.getRetry().getBatchSize()));

        if (due.isEmpty()) return;

        log.info("Retry scheduler: {} events due for retry", due.size());

        for (DeliveryAttempt attempt : due) {
            WebhookEvent event = attempt.getEvent();

            if (event == null) {
                // Clear nextRetryAt so this attempt doesn't re-appear on next tick.
                log.warn("Event not found for attempt={}, clearing retry pointer", attempt.getAttemptId());
                attempt.setNextRetryAt(null);
                attemptRepository.save(attempt);
                continue;
            }

            int nextAttemptNumber = attempt.getAttemptNumber() + 1;
            log.info("Republishing event={} attempt={}", event.getEventId(), nextAttemptNumber);

            // Set PENDING before publish so the event isn't picked up
            // by another worker while this publish is in-flight.
            // If Kafka rejects send, EventPublisher rolls it back to FAILED
            eventRepository.updateStatus(event.getEventId(), EventStatus.PENDING);

            // Clear nextRetryAt after status update but before publish.
            // If publish fails → EventPublisher sets status=FAILED.
            // On next tick, findRetriableAttempts won't find this row
            // (nextRetryAt is null) but findStuckRetryingEvents will,
            // via StuckEventDetector. Recovery happens within 60 seconds.
            attempt.setNextRetryAt(null);
            attemptRepository.save(attempt);

            eventPublisher.publishEvent(event, nextAttemptNumber, attempt.getEndpoint().getEndpointId());
        }

    }

    // Recovery path: events that are stuck PENDING and not in the normal retry pipeline.
    // These are events where Kafka publish failed silently (fire-and-forget).
    // StuckEventDetector handles both sub-cases:
    //   1. Zero attempt rows  → first Kafka publish never confirmed
    //   2. Has attempt rows, no future nextRetryAt → retry publish failed
    // Runs every 60 seconds.
    @Scheduled(fixedDelayString = "${pulsehook.recovery.poll-interval:60s}")
    @Transactional
    public void recoverStuckEvents () {
        if (!advisoryLock.tryLock(LOCK_RECOVER_STUCK)) {
            log.debug("Recovery scheduler: another instance holds the lock, skipping tick");
            return;
        }

        List<StuckEvent> stuck = stuckEventDetector.detect();

        if (stuck.isEmpty()) return;

        log.warn("Recovery scheduler: {} stuck events found", stuck.size());

        stuck.forEach(se -> {
            // Skip events republished recently: they are probably just waiting in Kafka, not stuck.
            if (!recoveryCooldown.tryAcquire(se.getEvent().getEventId(), se.getNextAttemptNumber(), se.getTargetEndpointId())) {
                log.debug("Recovery cooldown active for event={}, skipping", se.getEvent().getEventId());
                return;
            }
            log.warn("Recovering event={} endpoint={} attempt={} reason={}",
                    se.getEvent().getEventId(),
                    se.getTargetEndpointId(),
                    se.getNextAttemptNumber(),
                    se.getReason()
            );

            if (se.getTargetEndpointId() == null) {
                // Case 1: first delivery never reached Kafka — fan-out
                eventPublisher.publishEvent(se.getEvent(), se.getNextAttemptNumber(), null);
            } else {
                // Case 2: retry publish failed — targeted to specific endpoint
                eventPublisher.publishEvent(se.getEvent(), se.getNextAttemptNumber(), se.getTargetEndpointId());
            }
        });
    }

}
