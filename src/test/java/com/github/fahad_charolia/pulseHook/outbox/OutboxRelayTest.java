package com.github.fahad_charolia.pulseHook.outbox;

import com.github.fahad_charolia.pulseHook.config.PulseHookProperties;
import com.github.fahad_charolia.pulseHook.messaging.WebhookEventMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OutboxRelayTest {

    private OutboxRepository repository;
    private KafkaTemplate<String, WebhookEventMessage> kafka;
    private OutboxRelay relay;
    private final JsonMapper mapper = JsonMapper.builder().build();

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        repository = mock(OutboxRepository.class);
        kafka = mock(KafkaTemplate.class);
        PlatformTransactionManager tm = mock(PlatformTransactionManager.class);
        when(tm.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        PulseHookProperties props = new PulseHookProperties();
        props.getOutbox().setBatchSize(10);
        relay = new OutboxRelay(repository, kafka, new TransactionTemplate(tm), mapper, props);
    }

    private OutboxMessage row(long id, String topic) {
        OutboxMessage m = new OutboxMessage();
        m.setId(id);
        m.setTopic(topic);
        m.setMessageKey("ten_1#2");
        m.setEventId("evt_" + id);
        m.setPayload(mapper.writeValueAsString(WebhookEventMessage.builder()
                .eventId("evt_" + id).tenantId("ten_1").eventType("t").idempotencyKey("k")
                .payload(mapper.readTree("{}")).attemptNumber(1).build()));
        return m;
    }

    private CompletableFuture<SendResult<String, WebhookEventMessage>> ok() {
        return CompletableFuture.completedFuture(null);
    }

    @Test
    void sentRowsAreDeleted_usingTheStoredTopicAndKey() {
        OutboxMessage a = row(1, "webhook-events"), b = row(2, "webhook-events.DLQ");
        when(repository.lockBatch(anyInt())).thenReturn(List.of(a, b)).thenReturn(List.of());
        when(kafka.send(any(String.class), any(String.class), any(WebhookEventMessage.class))).thenReturn(ok());

        relay.relayPending();

        verify(kafka).send(eq("webhook-events"), eq("ten_1#2"), any(WebhookEventMessage.class));
        verify(kafka).send(eq("webhook-events.DLQ"), eq("ten_1#2"), any(WebhookEventMessage.class));
        verify(repository).deleteAll(List.of(a, b));
    }

    @Test
    void failedRowIsKeptAndCounted_whileTheOthersAreDeleted() {
        OutboxMessage good = row(1, "webhook-events"), bad = row(2, "webhook-events");
        when(repository.lockBatch(anyInt())).thenReturn(List.of(good, bad)).thenReturn(List.of());
        when(kafka.send(any(String.class), any(String.class), any(WebhookEventMessage.class)))
                .thenReturn(ok())
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("broker down")));

        relay.relayPending();

        verify(repository).deleteAll(List.of(good));
        verify(repository).save(bad);
        assertThat(bad.getAttempts()).isEqualTo(1);
        assertThat(bad.getLastError()).contains("broker down");
        verify(repository, never()).delete(bad);
    }

    @Test
    void synchronousSendFailure_keepsTheRow() {
        OutboxMessage r = row(1, "webhook-events");
        when(repository.lockBatch(anyInt())).thenReturn(List.of(r));
        when(kafka.send(any(String.class), any(String.class), any(WebhookEventMessage.class)))
                .thenThrow(new IllegalStateException("metadata timeout"));

        relay.relayPending();

        verify(repository).save(r);
        assertThat(r.getAttempts()).isEqualTo(1);
        verify(repository).deleteAll(List.of());
    }

    @Test
    void kafkaDown_stopsTheRunInsteadOfSpinning() {
        OutboxMessage r = row(1, "webhook-events");
        when(repository.lockBatch(anyInt())).thenReturn(List.of(r));
        when(kafka.send(any(String.class), any(String.class), any(WebhookEventMessage.class)))
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("down")));

        relay.relayPending();

        verify(repository).lockBatch(anyInt());   // one batch only, then wait for the next poll
    }

    @Test
    void unreadableRow_isDroppedSoItCannotBlockTheQueue() {
        OutboxMessage junk = row(1, "webhook-events");
        junk.setPayload("{not json");
        OutboxMessage good = row(2, "webhook-events");
        when(repository.lockBatch(anyInt())).thenReturn(List.of(junk, good)).thenReturn(List.of());
        when(kafka.send(any(String.class), any(String.class), any(WebhookEventMessage.class))).thenReturn(ok());

        relay.relayPending();

        verify(repository).delete(junk);
        verify(repository).deleteAll(List.of(good));
    }

    @Test
    void fullBatch_triggersAnotherBatchInTheSameRun() {
        List<OutboxMessage> full = java.util.stream.LongStream.rangeClosed(1, 10).mapToObj(i -> row(i, "webhook-events")).toList();
        when(repository.lockBatch(anyInt())).thenReturn(full).thenReturn(List.of());
        when(kafka.send(any(String.class), any(String.class), any(WebhookEventMessage.class))).thenReturn(ok());

        relay.relayPending();

        verify(repository, org.mockito.Mockito.times(2)).lockBatch(10);
    }

    @Test
    void emptyOutbox_doesNothing() {
        when(repository.lockBatch(anyInt())).thenReturn(List.of());
        relay.relayPending();
        verify(kafka, never()).send(any(String.class), any(String.class), any(WebhookEventMessage.class));
        verify(repository, never()).deleteAll(anyList());
    }
}
