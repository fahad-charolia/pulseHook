package com.github.fahad_charolia.pulseHook.messaging;

import com.github.fahad_charolia.pulseHook.config.PulseHookProperties;
import com.github.fahad_charolia.pulseHook.event.domain.WebhookEvent;
import com.github.fahad_charolia.pulseHook.event.domain.enums.EventStatus;
import com.github.fahad_charolia.pulseHook.event.repository.WebhookEventRepository;
import com.github.fahad_charolia.pulseHook.tenant.domain.Tenant;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.util.concurrent.CompletableFuture;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Verifies the "send to Kafka only after the DB transaction commits" behaviour. */
class EventPublisherTest {

    private KafkaTemplate<String, WebhookEventMessage> kafka;
    private WebhookEventRepository eventRepository;
    private EventPublisher publisher;
    private WebhookEvent event;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        kafka = mock(KafkaTemplate.class);
        eventRepository = mock(WebhookEventRepository.class);
        PlatformTransactionManager tm = mock(PlatformTransactionManager.class);
        when(tm.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        publisher = new EventPublisher(kafka, eventRepository, new TransactionTemplate(tm), new PulseHookProperties());

        Tenant tenant = new Tenant();
        tenant.setTenantId("ten_1");
        event = new WebhookEvent();
        event.setEventId("evt_1");
        event.setTenant(tenant);
        event.setEventType("payment.succeeded");
        event.setPayload(JsonMapper.builder().build().readTree("{\"a\":1}"));
        event.setIdempotencyKey("k1");

        when(kafka.send(any(String.class), any(String.class), any(WebhookEventMessage.class)))
                .thenReturn(CompletableFuture.completedFuture(
                        new SendResult<>(null, new RecordMetadata(new TopicPartition("webhook-events", 0), 0, 0, 0, 0, 0))));
    }

    @AfterEach
    void clearTransaction() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) TransactionSynchronizationManager.clearSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(false);
    }

    private void beginTransaction() {
        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
    }

    private void commit() {
        for (TransactionSynchronization s : TransactionSynchronizationManager.getSynchronizations()) s.afterCommit();
        for (TransactionSynchronization s : TransactionSynchronizationManager.getSynchronizations()) s.afterCompletion(TransactionSynchronization.STATUS_COMMITTED);
    }

    private void rollback() {
        for (TransactionSynchronization s : TransactionSynchronizationManager.getSynchronizations()) s.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
    }

    @Test
    void insideTransaction_nothingIsSentUntilCommit() {
        beginTransaction();
        publisher.publishEvent(event, 1, null);

        verifyNoInteractions(kafka);   // the row is not visible to other connections yet
        commit();

        verify(kafka).send(eq("webhook-events"), eq("ten_1"), any(WebhookEventMessage.class));
    }

    @Test
    void rolledBackTransaction_neverSends() {
        beginTransaction();
        publisher.publishEvent(event, 1, null);
        rollback();
        verifyNoInteractions(kafka);
    }

    @Test
    void messageIsBuiltBeforeCommit_soLaterEntityChangesDoNotLeakIn() {
        beginTransaction();
        publisher.publishEvent(event, 3, "ep_9");
        event.setEventType("changed.after.publish");
        commit();

        verify(kafka).send(eq("webhook-events"), eq("ten_1"), org.mockito.ArgumentMatchers.argThat((WebhookEventMessage m) ->
                m.getEventType().equals("payment.succeeded") && m.getAttemptNumber() == 3
                        && "ep_9".equals(m.getTargetEndpointId()) && m.isRetry()));
    }

    @Test
    void withoutTransaction_sendsImmediately() {
        publisher.publishEvent(event, 1, null);
        verify(kafka).send(eq("webhook-events"), eq("ten_1"), any(WebhookEventMessage.class));
    }

    @Test
    void kafkaRejectsAsynchronously_eventIsMarkedFailedForRecovery() {
        when(kafka.send(any(String.class), any(String.class), any(WebhookEventMessage.class)))
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("broker down")));
        publisher.publishEvent(event, 1, null);
        verify(eventRepository).updateStatus("evt_1", EventStatus.FAILED);
    }

    @Test
    void kafkaThrowsSynchronously_eventIsMarkedFailedForRecovery() {
        when(kafka.send(any(String.class), any(String.class), any(WebhookEventMessage.class)))
                .thenThrow(new IllegalStateException("metadata timeout"));
        publisher.publishEvent(event, 1, null);
        verify(eventRepository).updateStatus("evt_1", EventStatus.FAILED);
    }

    @Test
    void successfulSend_doesNotTouchEventStatus() {
        publisher.publishEvent(event, 1, null);
        verify(eventRepository, never()).updateStatus(any(), any());
    }

    @Test
    void dlqMessage_goesToDlqTopicAfterCommit() {
        beginTransaction();
        publisher.publishToDlq(WebhookEventMessage.from(event, 2, "ep_1"));
        verifyNoInteractions(kafka);
        commit();
        verify(kafka).send(eq("webhook-events.DLQ"), eq("ten_1"), any(WebhookEventMessage.class));
    }

    @Test
    void customTopicNamesAreHonoured() {
        PulseHookProperties props = new PulseHookProperties();
        props.getKafka().setTopic("acme.events");
        PlatformTransactionManager tm = mock(PlatformTransactionManager.class);
        EventPublisher custom = new EventPublisher(kafka, eventRepository, new TransactionTemplate(tm), props);
        custom.publishEvent(event, 1, null);
        verify(kafka).send(eq("acme.events"), eq("ten_1"), any(WebhookEventMessage.class));
    }
}
