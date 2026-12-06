package com.github.fahad_charolia.pulseHook.retry;

import com.github.fahad_charolia.pulseHook.common.lock.DbAdvisoryLock;
import com.github.fahad_charolia.pulseHook.config.PulseHookProperties;
import com.github.fahad_charolia.pulseHook.delivery.domain.DeliveryAttempt;
import com.github.fahad_charolia.pulseHook.delivery.repository.DeliveryAttemptRepository;
import com.github.fahad_charolia.pulseHook.delivery.worker.RecoveryCooldown;
import com.github.fahad_charolia.pulseHook.delivery.worker.StuckEventDetector;
import com.github.fahad_charolia.pulseHook.endpoint.domain.WebhookEndpoint;
import com.github.fahad_charolia.pulseHook.event.domain.WebhookEvent;
import com.github.fahad_charolia.pulseHook.event.domain.enums.EventStatus;
import com.github.fahad_charolia.pulseHook.event.repository.WebhookEventRepository;
import com.github.fahad_charolia.pulseHook.messaging.EventPublisher;
import com.github.fahad_charolia.pulseHook.messaging.StuckEvent;
import com.github.fahad_charolia.pulseHook.retry.worker.RetryScheduler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class RetrySchedulerTest {

    private WebhookEventRepository events;
    private DeliveryAttemptRepository attempts;
    private EventPublisher publisher;
    private StuckEventDetector detector;
    private DbAdvisoryLock lock;
    private RecoveryCooldown cooldown;
    private RetryScheduler scheduler;

    @BeforeEach
    void setUp() {
        events = mock(WebhookEventRepository.class);
        attempts = mock(DeliveryAttemptRepository.class);
        publisher = mock(EventPublisher.class);
        detector = mock(StuckEventDetector.class);
        lock = mock(DbAdvisoryLock.class);
        cooldown = mock(RecoveryCooldown.class);
        scheduler = new RetryScheduler(events, attempts, publisher, detector, lock, cooldown, new PulseHookProperties());
    }

    private DeliveryAttempt dueAttempt() {
        WebhookEvent event = new WebhookEvent();
        event.setEventId("evt_1");
        WebhookEndpoint endpoint = new WebhookEndpoint();
        endpoint.setEndpointId("ep_1");
        DeliveryAttempt a = new DeliveryAttempt();
        a.setAttemptId("att_1");
        a.setEvent(event);
        a.setEndpoint(endpoint);
        a.setAttemptNumber(2);
        a.setNextRetryAt(OffsetDateTime.now().minusMinutes(1));
        return a;
    }

    @Test
    void processRetries_whenAnotherInstanceHoldsTheLock_doesNothing() {
        when(lock.tryLock(anyLong())).thenReturn(false);
        scheduler.processRetries();
        verifyNoInteractions(attempts, events, publisher);
    }

    @Test
    void processRetries_republishesDueAttemptAsNextAttempt_andClearsItsRetryPointer() {
        DeliveryAttempt due = dueAttempt();
        when(lock.tryLock(anyLong())).thenReturn(true);
        when(attempts.findRetriableAttempts(any(), any())).thenReturn(List.of(due));

        scheduler.processRetries();

        verify(events).updateStatus("evt_1", EventStatus.PENDING);
        assertThat(due.getNextRetryAt()).isNull();
        verify(publisher).publishEvent(due.getEvent(), 3, "ep_1");
    }

    @Test
    void processRetries_usesDifferentLockKeysForTheTwoJobs() {
        when(lock.tryLock(anyLong())).thenReturn(false);
        scheduler.processRetries();
        scheduler.recoverStuckEvents();
        org.mockito.ArgumentCaptor<Long> keys = org.mockito.ArgumentCaptor.forClass(Long.class);
        verify(lock, org.mockito.Mockito.times(2)).tryLock(keys.capture());
        assertThat(keys.getAllValues().get(0)).isNotEqualTo(keys.getAllValues().get(1));
    }

    @Test
    void recoverStuckEvents_whenAnotherInstanceHoldsTheLock_doesNothing() {
        when(lock.tryLock(anyLong())).thenReturn(false);
        scheduler.recoverStuckEvents();
        verifyNoInteractions(detector, publisher);
    }

    @Test
    void recoverStuckEvents_republishesEventsOutsideTheirCooldown() {
        WebhookEvent event = new WebhookEvent();
        event.setEventId("evt_1");
        when(lock.tryLock(anyLong())).thenReturn(true);
        when(detector.detect()).thenReturn(List.of(StuckEvent.neverDelivered(event)));
        when(cooldown.tryAcquire("evt_1", 1, null)).thenReturn(true);

        scheduler.recoverStuckEvents();

        verify(publisher).publishEvent(event, 1, null);
    }

    @Test
    void recoverStuckEvents_skipsEventsStillInCooldown_soKafkaBacklogIsNotMultiplied() {
        WebhookEvent event = new WebhookEvent();
        event.setEventId("evt_1");
        when(lock.tryLock(anyLong())).thenReturn(true);
        when(detector.detect()).thenReturn(List.of(StuckEvent.neverDelivered(event)));
        when(cooldown.tryAcquire(anyString(), anyInt(), any())).thenReturn(false);

        scheduler.recoverStuckEvents();

        verify(publisher, never()).publishEvent(any(), anyInt(), any());
    }
}
