package com.github.fahad_charolia.pulseHook.outbox;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.OffsetDateTime;

/**
 * One Kafka message waiting to be published. Written in the SAME database transaction as the business change that
 * caused it (event insert, retry scheduling, attempt recording), so "the change happened" and "the message will be
 * sent" are atomic. The {@link OutboxRelay} publishes the row and then deletes it.
 */
@Entity
@Table(name = "outbox_messages")
@Getter
@Setter
@NoArgsConstructor
public class OutboxMessage {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "topic", nullable = false)
    private String topic;

    /** Kafka record key (decides the partition). */
    @Column(name = "message_key", nullable = false)
    private String messageKey;

    /** Lets the recovery job see that an event already has a message on its way. */
    @Column(name = "event_id", nullable = false)
    private String eventId;

    /** The WebhookEventMessage serialised as JSON. */
    @Column(name = "payload", nullable = false, columnDefinition = "TEXT")
    private String payload;

    /** How many times the relay failed to publish this row. */
    @Column(name = "attempts", nullable = false)
    private int attempts;

    @Column(name = "last_error", length = 1000)
    private String lastError;

    @Column(name = "created_at", insertable = false, updatable = false)
    private OffsetDateTime createdAt;
}
