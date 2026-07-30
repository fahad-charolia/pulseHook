package com.github.fahad_charolia.pulseHook.delivery.worker;

import com.github.fahad_charolia.pulseHook.messaging.StuckEvent;
import com.github.fahad_charolia.pulseHook.delivery.repository.DeliveryAttemptRepository;
import com.github.fahad_charolia.pulseHook.event.repository.WebhookEventRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

@Component
@RequiredArgsConstructor
public class StuckEventDetector {

    private final WebhookEventRepository eventRepository;
    private final DeliveryAttemptRepository attemptRepository;

    private static final int BATCH_SIZE = 50;
    private static final int STUCK_EVENT_LOOKBACK_WINDOW_SECS = 60;

    public List<StuckEvent> detect() {
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        OffsetDateTime cutoff = now.minusSeconds(STUCK_EVENT_LOOKBACK_WINDOW_SECS);

        List<StuckEvent> stuck = new ArrayList<>();

        // Case 1 — first publish never reached Kafka (zero attempt rows)
        eventRepository.findNeverDeliveredEvents(cutoff, PageRequest.of(0, BATCH_SIZE))
                .stream()
                .map(StuckEvent::neverDelivered)
                .forEach(stuck::add);

        // Case 2 — retry republish failed or scheduler crashed mid-flight
        // (PENDING/FAILED + has attempt rows + no future nextRetryAt)
        eventRepository.findStuckRetryingEvents(cutoff, now, PageRequest.of(0, BATCH_SIZE))
                .forEach(event -> {
                    attemptRepository.findFailedAttemptsWithNoRetryScheduled(event.getEventId())
                            .forEach(attempt ->
                                    stuck.add(StuckEvent.retryStuck(
                                            event,
                                            attempt.getEndpoint().getEndpointId(),         // targeted
                                            attempt.getAttemptNumber()                     // next = this + 1
                                            )
                                    )
                    );
                });

        return stuck;
    }
}
