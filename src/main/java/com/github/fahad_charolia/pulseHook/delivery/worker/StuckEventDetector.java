package com.github.fahad_charolia.pulseHook.delivery.worker;

import com.github.fahad_charolia.pulseHook.config.PulseHookProperties;
import com.github.fahad_charolia.pulseHook.delivery.repository.DeliveryAttemptRepository;
import com.github.fahad_charolia.pulseHook.event.repository.WebhookEventRepository;
import com.github.fahad_charolia.pulseHook.messaging.StuckEvent;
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
    private final PulseHookProperties properties;

    public List<StuckEvent> detect() {
        PulseHookProperties.Recovery cfg = properties.getRecovery();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        OffsetDateTime cutoff = now.minus(cfg.getStuckAfter());
        PageRequest page = PageRequest.of(0, cfg.getBatchSize());

        List<StuckEvent> stuck = new ArrayList<>();

        // Case 1 — no delivery ever happened (zero attempt rows, no outbox row)
        eventRepository.findNeverDeliveredEvents(cutoff, page)
                .stream()
                .map(StuckEvent::neverDelivered)
                .forEach(stuck::add);

        // Case 2 — the retry never happened (worker died before recording, or the outbox row was dropped)
        // (PENDING/FAILED + has attempt rows + no future nextRetryAt)
        eventRepository.findStuckRetryingEvents(cutoff, now, page)
                .forEach(event -> attemptRepository.findFailedAttemptsWithNoRetryScheduled(event.getEventId())
                        .forEach(attempt -> stuck.add(StuckEvent.retryStuck(
                                event,
                                attempt.getEndpoint().getEndpointId(),   // targeted
                                attempt.getAttemptNumber()               // next = this + 1
                        ))));

        return stuck;
    }
}
