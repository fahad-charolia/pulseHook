package com.github.fahad_charolia.pulseHook.messaging;

import com.github.fahad_charolia.pulseHook.config.PulseHookProperties;
import com.github.fahad_charolia.pulseHook.event.domain.WebhookEvent;
import com.github.fahad_charolia.pulseHook.outbox.OutboxMessage;
import com.github.fahad_charolia.pulseHook.outbox.OutboxRelay;
import com.github.fahad_charolia.pulseHook.outbox.OutboxRepository;
import com.github.fahad_charolia.pulseHook.tenant.domain.Tenant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/** The publisher must only write outbox rows (same transaction) and never talk to Kafka itself. */
class EventPublisherTest {

    private OutboxRepository outbox;
    private OutboxRelay relay;
    private PulseHookProperties props;
    private EventPublisher publisher;
    private WebhookEvent event;
    private final JsonMapper mapper = JsonMapper.builder().build();

    @BeforeEach
    void setUp() {
        outbox = mock(OutboxRepository.class);
        relay = mock(OutboxRelay.class);
        props = new PulseHookProperties();
        publisher = new EventPublisher(outbox, relay, new PartitionKeyResolver(props), mapper, props);

        Tenant tenant = new Tenant();
        tenant.setTenantId("ten_1");
        event = new WebhookEvent();
        event.setEventId("evt_1");
        event.setTenant(tenant);
        event.setEventType("payment.succeeded");
        event.setPayload(mapper.readTree("{\"a\":1}"));
        event.setIdempotencyKey("k1");
    }

    @AfterEach
    void clearTransaction() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) TransactionSynchronizationManager.clearSynchronization();
    }

    private OutboxMessage saved() {
        ArgumentCaptor<OutboxMessage> c = ArgumentCaptor.forClass(OutboxMessage.class);
        verify(outbox).save(c.capture());
        return c.getValue();
    }

    @Test
    void publishEvent_storesARowForTheMainTopic() {
        publisher.publishEvent(event, 3, "ep_9");

        OutboxMessage row = saved();
        assertThat(row.getTopic()).isEqualTo("webhook-events");
        assertThat(row.getEventId()).isEqualTo("evt_1");
        WebhookEventMessage m = mapper.readValue(row.getPayload(), WebhookEventMessage.class);
        assertThat(m.getAttemptNumber()).isEqualTo(3);
        assertThat(m.getTargetEndpointId()).isEqualTo("ep_9");
        assertThat(m.getPayload().get("a").asInt()).isEqualTo(1);
    }

    @Test
    void publishToDlq_storesARowForTheDlqTopic() {
        publisher.publishToDlq(WebhookEventMessage.from(event, 2, "ep_1"));
        assertThat(saved().getTopic()).isEqualTo("webhook-events.DLQ");
    }

    @Test
    void customTopicIsHonoured() {
        props.getKafka().setTopic("acme.events");
        publisher.publishEvent(event, 1, null);
        assertThat(saved().getTopic()).isEqualTo("acme.events");
    }

    @Test
    void keyComesFromThePartitionStrategy() {
        props.getKafka().setPartitionKey(PulseHookProperties.Kafka.PartitionKey.TENANT);
        publisher.publishEvent(event, 1, null);
        assertThat(saved().getMessageKey()).isEqualTo("ten_1");
    }

    @Test
    void relayIsWokenOnlyAfterCommit() {
        TransactionSynchronizationManager.initSynchronization();
        publisher.publishEvent(event, 1, null);

        verify(outbox).save(any(OutboxMessage.class));      // row written inside the transaction
        verify(relay, never()).wake();                      // but nothing is relayed before it commits
        for (TransactionSynchronization s : TransactionSynchronizationManager.getSynchronizations()) s.afterCommit();
        verify(relay).wake();
    }

    @Test
    void rolledBackTransaction_neverWakesTheRelay() {
        TransactionSynchronizationManager.initSynchronization();
        publisher.publishEvent(event, 1, null);
        for (TransactionSynchronization s : TransactionSynchronizationManager.getSynchronizations())
            s.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
        verify(relay, never()).wake();
    }

    @Test
    void withoutTransaction_wakesTheRelayImmediately() {
        publisher.publishEvent(event, 1, null);
        verify(relay).wake();
    }
}
