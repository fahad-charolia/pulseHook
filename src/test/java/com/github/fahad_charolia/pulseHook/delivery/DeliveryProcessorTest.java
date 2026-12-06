package com.github.fahad_charolia.pulseHook.delivery;

import com.github.fahad_charolia.pulseHook.circuitbreaker.CircuitBreakerManager;
import com.github.fahad_charolia.pulseHook.delivery.dto.DeliveryResult;
import com.github.fahad_charolia.pulseHook.delivery.repository.DeliveryAttemptRepository;
import com.github.fahad_charolia.pulseHook.delivery.service.DeliveryAttemptService;
import com.github.fahad_charolia.pulseHook.delivery.service.DeliveryProcessor;
import com.github.fahad_charolia.pulseHook.delivery.service.WebhookDeliveryService;
import com.github.fahad_charolia.pulseHook.endpoint.domain.WebhookEndpoint;
import com.github.fahad_charolia.pulseHook.endpoint.repository.WebhookEndpointRepository;
import com.github.fahad_charolia.pulseHook.event.domain.enums.EventStatus;
import com.github.fahad_charolia.pulseHook.event.repository.WebhookEventRepository;
import com.github.fahad_charolia.pulseHook.messaging.EventPublisher;
import com.github.fahad_charolia.pulseHook.messaging.WebhookEventMessage;
import com.github.fahad_charolia.pulseHook.observability.MetricsService;
import com.github.fahad_charolia.pulseHook.retry.dto.BackoffStrategy;
import com.github.fahad_charolia.pulseHook.retry.service.BackoffCalculator;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class DeliveryProcessorTest {

    private DeliveryAttemptRepository attemptRepository;
    private WebhookEndpointRepository endpointRepository;
    private WebhookEventRepository eventRepository;
    private WebhookDeliveryService deliveryService;
    private DeliveryAttemptService attemptService;
    private EventPublisher eventPublisher;
    private BackoffCalculator backoff;
    private CircuitBreakerManager breakers;
    private MetricsService metrics;
    private DeliveryProcessor processor;

    private final AtomicInteger transactionsOpened = new AtomicInteger();
    private final Instant nextRetry = Instant.parse("2030-01-01T00:00:00Z");

    @BeforeEach
    void setUp() {
        attemptRepository = mock(DeliveryAttemptRepository.class);
        endpointRepository = mock(WebhookEndpointRepository.class);
        eventRepository = mock(WebhookEventRepository.class);
        deliveryService = mock(WebhookDeliveryService.class);
        attemptService = mock(DeliveryAttemptService.class);
        eventPublisher = mock(EventPublisher.class);
        backoff = mock(BackoffCalculator.class);
        breakers = mock(CircuitBreakerManager.class);
        metrics = mock(MetricsService.class);

        PlatformTransactionManager tm = mock(PlatformTransactionManager.class);
        when(tm.getTransaction(any())).thenAnswer(i -> { transactionsOpened.incrementAndGet(); return new SimpleTransactionStatus(); });

        when(breakers.getOrCreate(anyString())).thenReturn(CircuitBreaker.ofDefaults("test"));
        when(backoff.nextRetryAt(anyInt(), any(BackoffStrategy.class))).thenReturn(nextRetry);

        processor = new DeliveryProcessor(attemptRepository, endpointRepository, eventRepository, deliveryService,
                attemptService, eventPublisher, backoff, breakers, metrics, new TransactionTemplate(tm));
    }

    private WebhookEndpoint endpoint(String id, String retryPolicyJson) {
        WebhookEndpoint e = new WebhookEndpoint();
        e.setEndpointId(id);
        e.setUrl("https://example.com/" + id);
        e.setEventTypes(List.of("payment.succeeded"));
        e.setRetryPolicy(retryPolicyJson == null ? null : JsonMapper.builder().build().readTree(retryPolicyJson));
        return e;
    }

    private WebhookEventMessage message(int attempt, String targetEndpoint) {
        return WebhookEventMessage.builder().eventId("evt_1").tenantId("ten_1").eventType("payment.succeeded")
                .attemptNumber(attempt).targetEndpointId(targetEndpoint).build();
    }

    private void fanOutTo(WebhookEndpoint... endpoints) {
        when(endpointRepository.findByTenantTenantIdAndIsActiveTrue("ten_1")).thenReturn(List.of(endpoints));
    }

    private void deliveryReturns(String endpointId, DeliveryResult result) {
        when(deliveryService.deliver(any(), org.mockito.ArgumentMatchers.argThat(e -> e != null && e.getEndpointId().equals(endpointId)), any()))
                .thenReturn(result);
    }

    @Test
    void noSubscribedEndpoints_eventIsMarkedDelivered() {
        fanOutTo();
        processor.processDelivery(message(1, null));
        verify(eventRepository).updateStatus("evt_1", EventStatus.DELIVERED);
        verifyNoInteractions(deliveryService);
    }

    @Test
    void endpointNotSubscribedToEventType_isIgnored() {
        WebhookEndpoint other = endpoint("ep_1", "{}");
        other.setEventTypes(List.of("something.else"));
        fanOutTo(other);
        processor.processDelivery(message(1, null));
        verifyNoInteractions(deliveryService);
        verify(eventRepository).updateStatus("evt_1", EventStatus.DELIVERED);
    }

    @Test
    void success_recordsAttemptAndMarksDelivered() {
        fanOutTo(endpoint("ep_1", "{}"));
        deliveryReturns("ep_1", DeliveryResult.success(200, "{}", "ok", 12));

        processor.processDelivery(message(1, null));

        verify(attemptService).recordAttempt(any(), any(), eq(1), any());
        verify(eventRepository).updateStatus("evt_1", EventStatus.DELIVERED);
        verify(eventPublisher, never()).publishToDlq(any());
    }

    @Test
    void noDatabaseTransactionIsOpenWhileTheHttpCallRuns() {
        fanOutTo(endpoint("ep_1", "{}"));
        AtomicInteger transactionsDuringHttp = new AtomicInteger(-1);
        when(deliveryService.deliver(any(), any(), any())).thenAnswer(i -> {
            transactionsDuringHttp.set(transactionsOpened.get());
            return DeliveryResult.success(200, "{}", "ok", 1);
        });

        processor.processDelivery(message(1, null));

        assertThat(transactionsDuringHttp.get()).as("transactions opened before the HTTP call").isZero();
        assertThat(transactionsOpened.get()).as("one short transaction to record the result").isEqualTo(1);
    }

    @Test
    void transientFailure_schedulesRetry_andEventStaysFailedForRetryPipeline() {
        fanOutTo(endpoint("ep_1", "{\"max_attempts\":5,\"backoff\":\"LINEAR\"}"));
        deliveryReturns("ep_1", DeliveryResult.transientFailure(500, "{}", "boom", 30));

        processor.processDelivery(message(1, null));

        verify(backoff).nextRetryAt(1, BackoffStrategy.LINEAR);
        verify(attemptService).scheduleRetry(any(), any(), eq(1), any(), eq(nextRetry));
        verify(eventRepository).updateStatus("evt_1", EventStatus.FAILED);
        verify(eventPublisher, never()).publishToDlq(any());
    }

    @Test
    void retryMessage_targetsOnlyThatEndpoint_andLastAttemptIsDeadLettered() {
        when(endpointRepository.findByEndpointIdAndTenantTenantIdAndIsActiveTrue("ep_1", "ten_1"))
                .thenReturn(Optional.of(endpoint("ep_1", "{\"max_attempts\":3}")));
        deliveryReturns("ep_1", DeliveryResult.transientFailure(503, "{}", "down", 30));

        processor.processDelivery(message(3, "ep_1"));

        verify(attemptService).recordAttempt(any(), any(), eq(3), any());
        verify(eventPublisher).publishToDlq(org.mockito.ArgumentMatchers.argThat(m -> "ep_1".equals(m.getTargetEndpointId()) && "evt_1".equals(m.getEventId())));
        verify(attemptService, never()).scheduleRetry(any(), any(), anyInt(), any(), any());
        verify(eventRepository).updateStatus("evt_1", EventStatus.DEAD_LETTERED);
        verify(endpointRepository, never()).findByTenantTenantIdAndIsActiveTrue(any());
    }

    @Test
    void permanentFailure_goesStraightToDlq_withoutRetry() {
        fanOutTo(endpoint("ep_1", "{}"));
        deliveryReturns("ep_1", DeliveryResult.permanentFailure(404, "{}", "gone"));

        processor.processDelivery(message(1, null));

        verify(eventPublisher).publishToDlq(any());
        verify(attemptService, never()).scheduleRetry(any(), any(), anyInt(), any(), any());
        verify(eventRepository).updateStatus("evt_1", EventStatus.DEAD_LETTERED);
    }

    @Test
    void openCircuit_recordsFastFailAndSchedulesRetry_withoutHttpCall() {
        fanOutTo(endpoint("ep_1", "{}"));
        when(deliveryService.deliver(any(), any(), any()))
                .thenThrow(CallNotPermittedException.createCallNotPermittedException(CircuitBreaker.ofDefaults("x")));

        processor.processDelivery(message(2, null));

        verify(metrics).recordCircuitOpenFastFail("ep_1", "ten_1");
        verify(attemptService).scheduleRetryCircuitOpen(any(), any(), eq(2), eq(nextRetry));
        verify(eventRepository).updateStatus("evt_1", EventStatus.FAILED);
    }

    @Test
    void alreadyDeliveredEndpoint_isSkipped_soKafkaRedeliveryDoesNotDoubleSend() {
        fanOutTo(endpoint("ep_1", "{}"));
        when(attemptRepository.existsByEventEventIdAndEndpointEndpointIdAndStatus(eq("evt_1"), eq("ep_1"), any())).thenReturn(true);

        processor.processDelivery(message(1, null));

        verifyNoInteractions(deliveryService);
        verify(eventRepository).updateStatus("evt_1", EventStatus.DELIVERED);
    }

    @Test
    void mixedOutcomes_pendingRetryWinsOverDeadLetter() {
        fanOutTo(endpoint("ep_ok", "{}"), endpoint("ep_dead", "{}"), endpoint("ep_retry", "{}"));
        deliveryReturns("ep_ok", DeliveryResult.success(200, "{}", "ok", 1));
        deliveryReturns("ep_dead", DeliveryResult.permanentFailure(410, "{}", "gone"));
        deliveryReturns("ep_retry", DeliveryResult.transientFailure(500, "{}", "e", 1));

        processor.processDelivery(message(1, null));

        verify(eventRepository).updateStatus("evt_1", EventStatus.FAILED);
        verify(eventRepository, never()).updateStatus("evt_1", EventStatus.DEAD_LETTERED);
    }

    @Test
    void deliveredPlusDeadLettered_isDeadLettered() {
        fanOutTo(endpoint("ep_ok", "{}"), endpoint("ep_dead", "{}"));
        deliveryReturns("ep_ok", DeliveryResult.success(200, "{}", "ok", 1));
        deliveryReturns("ep_dead", DeliveryResult.permanentFailure(410, "{}", "gone"));

        processor.processDelivery(message(1, null));

        verify(eventRepository).updateStatus("evt_1", EventStatus.DEAD_LETTERED);
    }

    @Test
    void missingRetryPolicy_fallsBackToDefaults_insteadOfThrowing() {
        fanOutTo(endpoint("ep_1", null));
        deliveryReturns("ep_1", DeliveryResult.transientFailure(500, "{}", "e", 1));

        processor.processDelivery(message(1, null));

        verify(backoff).nextRetryAt(1, BackoffStrategy.EXPONENTIAL);
        verify(eventRepository).updateStatus("evt_1", EventStatus.FAILED);
    }

    @Test
    void unknownBackoffName_fallsBackToExponential() {
        fanOutTo(endpoint("ep_1", "{\"backoff\":\"WIGGLY\"}"));
        deliveryReturns("ep_1", DeliveryResult.timeout("{}", 10_000));

        processor.processDelivery(message(1, null));

        verify(backoff).nextRetryAt(1, BackoffStrategy.EXPONENTIAL);
    }

    @Test
    void deactivatedRetryTarget_deliversNothingAndCompletesTheEvent() {
        when(endpointRepository.findByEndpointIdAndTenantTenantIdAndIsActiveTrue("ep_1", "ten_1")).thenReturn(Optional.empty());
        processor.processDelivery(message(2, "ep_1"));
        verifyNoInteractions(deliveryService);
        verify(eventRepository).updateStatus("evt_1", EventStatus.DELIVERED);
    }
}
