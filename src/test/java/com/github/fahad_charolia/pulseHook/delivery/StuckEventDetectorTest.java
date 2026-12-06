package com.github.fahad_charolia.pulseHook.delivery;

import com.github.fahad_charolia.pulseHook.config.PulseHookProperties;
import com.github.fahad_charolia.pulseHook.delivery.domain.DeliveryAttempt;
import com.github.fahad_charolia.pulseHook.delivery.repository.DeliveryAttemptRepository;
import com.github.fahad_charolia.pulseHook.delivery.worker.StuckEventDetector;
import com.github.fahad_charolia.pulseHook.endpoint.domain.WebhookEndpoint;
import com.github.fahad_charolia.pulseHook.event.domain.WebhookEvent;
import com.github.fahad_charolia.pulseHook.event.repository.WebhookEventRepository;
import com.github.fahad_charolia.pulseHook.messaging.StuckEvent;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Pageable;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class StuckEventDetectorTest {

    private final WebhookEventRepository events = mock(WebhookEventRepository.class);
    private final DeliveryAttemptRepository attempts = mock(DeliveryAttemptRepository.class);
    private final PulseHookProperties props = new PulseHookProperties();

    @Test
    void usesTheConfiguredStuckWindowAndBatchSize() {
        props.getRecovery().setStuckAfter(Duration.ofMinutes(10));
        props.getRecovery().setBatchSize(7);
        when(events.findNeverDeliveredEvents(any(), any())).thenReturn(List.of());
        when(events.findStuckRetryingEvents(any(), any(), any())).thenReturn(List.of());

        OffsetDateTime before = OffsetDateTime.now();
        new StuckEventDetector(events, attempts, props).detect();

        ArgumentCaptor<OffsetDateTime> cutoff = ArgumentCaptor.forClass(OffsetDateTime.class);
        ArgumentCaptor<Pageable> page = ArgumentCaptor.forClass(Pageable.class);
        verify(events).findNeverDeliveredEvents(cutoff.capture(), page.capture());
        assertThat(Duration.between(cutoff.getValue(), before).toMinutes()).isBetween(9L, 10L);
        assertThat(page.getValue().getPageSize()).isEqualTo(7);
    }

    @Test
    void neverDeliveredEvents_areRepublishedAsFirstAttemptFanOut() {
        WebhookEvent e = new WebhookEvent();
        e.setEventId("evt_1");
        when(events.findNeverDeliveredEvents(any(), any())).thenReturn(List.of(e));
        when(events.findStuckRetryingEvents(any(), any(), any())).thenReturn(List.of());

        List<StuckEvent> stuck = new StuckEventDetector(events, attempts, props).detect();

        assertThat(stuck).hasSize(1);
        assertThat(stuck.get(0).getNextAttemptNumber()).isEqualTo(1);
        assertThat(stuck.get(0).getTargetEndpointId()).isNull();
    }

    @Test
    void stuckRetries_areTargetedAtTheFailedEndpoint_withTheNextAttemptNumber() {
        WebhookEvent e = new WebhookEvent();
        e.setEventId("evt_2");
        WebhookEndpoint ep = new WebhookEndpoint();
        ep.setEndpointId("ep_7");
        DeliveryAttempt a = new DeliveryAttempt();
        a.setEndpoint(ep);
        a.setAttemptNumber(2);
        when(events.findNeverDeliveredEvents(any(), any())).thenReturn(List.of());
        when(events.findStuckRetryingEvents(any(), any(), any())).thenReturn(List.of(e));
        when(attempts.findFailedAttemptsWithNoRetryScheduled("evt_2")).thenReturn(List.of(a));

        List<StuckEvent> stuck = new StuckEventDetector(events, attempts, props).detect();

        assertThat(stuck).hasSize(1);
        assertThat(stuck.get(0).getTargetEndpointId()).isEqualTo("ep_7");
        assertThat(stuck.get(0).getNextAttemptNumber()).isEqualTo(3);
    }
}
