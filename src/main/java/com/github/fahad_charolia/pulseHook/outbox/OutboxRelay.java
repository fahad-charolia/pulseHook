package com.github.fahad_charolia.pulseHook.outbox;

import com.github.fahad_charolia.pulseHook.config.PulseHookProperties;
import com.github.fahad_charolia.pulseHook.messaging.WebhookEventMessage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Publishes {@code outbox_messages} rows to Kafka and deletes them once the broker has acknowledged them.
 * <p>
 * Delivery is at-least-once: a crash after the broker acknowledged but before the row is deleted publishes it
 * again. That is safe because the worker skips endpoints that already have a SUCCESS attempt.
 * <p>
 * Each batch runs in one transaction using {@code FOR UPDATE SKIP LOCKED}, so any number of instances can relay
 * at the same time without publishing the same row twice or waiting on each other.
 * <p>
 * Runs from {@code @Scheduled} (safety net, also after restarts) and from {@link #wake()} (right after a commit).
 */
@Component
@Slf4j
public class OutboxRelay {

    private static final int MAX_ERROR_LENGTH = 1000;

    private final OutboxRepository repository;
    private final KafkaTemplate<String, WebhookEventMessage> kafkaTemplate;
    private final TransactionTemplate transactionTemplate;
    private final ObjectMapper objectMapper;
    private final PulseHookProperties properties;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean rerun = new AtomicBoolean(false);
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "outbox-relay");
        t.setDaemon(true);
        return t;
    });

    public OutboxRelay(OutboxRepository repository, KafkaTemplate<String, WebhookEventMessage> kafkaTemplate,
                       TransactionTemplate transactionTemplate, ObjectMapper objectMapper,
                       PulseHookProperties properties) {
        this.repository = repository;
        this.kafkaTemplate = kafkaTemplate;
        this.transactionTemplate = transactionTemplate;
        this.objectMapper = objectMapper;
        this.properties = properties;
    }

    /** Ask for an immediate relay run on the relay thread. Cheap and safe to call from any thread. */
    public void wake() {
        rerun.set(true);
        try {
            executor.execute(this::relayPending);
        } catch (RuntimeException ex) {
            // Executor shut down: the scheduled poll (or the next start) will pick the rows up.
            log.debug("Outbox relay wake ignored: {}", ex.getMessage());
        }
    }

    /** Safety net: picks up rows left by a crash, a Kafka outage, or another instance. */
    @Scheduled(fixedDelayString = "${pulsehook.outbox.poll-interval:500ms}")
    public void poll() {
        relayPending();
    }

    /** Relays until the outbox is empty (bounded per run). Only one run per instance at a time. */
    public void relayPending() {
        if (!running.compareAndSet(false, true)) {
            return;                       // a run is active; it will see the rerun flag
        }
        try {
            do {
                rerun.set(false);
                int batches = 0;
                while (batches++ < properties.getOutbox().getMaxBatchesPerRun()) {
                    Integer sent = transactionTemplate.execute(tx -> relayBatch());
                    if (sent == null || sent < properties.getOutbox().getBatchSize()) break;
                }
            } while (rerun.get());
        } catch (Exception ex) {
            // Kafka or the database is unavailable. Rows stay in the outbox; the next poll retries.
            log.warn("Outbox relay run failed, will retry: {}", ex.toString());
        } finally {
            running.set(false);
        }
    }

    /** One transaction: lock rows, publish, delete the acknowledged ones. Returns the number of rows handled. */
    private int relayBatch() {
        PulseHookProperties.Outbox cfg = properties.getOutbox();
        List<OutboxMessage> batch = repository.lockBatch(cfg.getBatchSize());
        if (batch.isEmpty()) return 0;

        List<OutboxMessage> sent = new ArrayList<>(batch.size());
        List<CompletableFuture<SendResult<String, WebhookEventMessage>>> futures = new ArrayList<>(batch.size());
        List<OutboxMessage> inFlight = new ArrayList<>(batch.size());

        for (OutboxMessage row : batch) {
            WebhookEventMessage message;
            try {
                message = objectMapper.readValue(row.getPayload(), WebhookEventMessage.class);
            } catch (Exception ex) {
                // Can never succeed. Drop it; the recovery job republishes the event if it is really stuck.
                log.error("Dropping unreadable outbox row id={} event={}", row.getId(), row.getEventId(), ex);
                repository.delete(row);
                continue;
            }
            try {
                futures.add(kafkaTemplate.send(row.getTopic(), row.getMessageKey(), message));
                inFlight.add(row);
            } catch (Exception ex) {
                fail(row, ex);
            }
        }

        // Wait for all acknowledgements together, bounded as a whole.
        long deadline = System.nanoTime() + cfg.getSendTimeout().toNanos();
        for (int i = 0; i < futures.size(); i++) {
            OutboxMessage row = inFlight.get(i);
            try {
                futures.get(i).get(Math.max(1, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
                sent.add(row);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                fail(row, ex);
            } catch (Exception ex) {
                fail(row, ex);
            }
        }

        repository.deleteAll(sent);
        if (!sent.isEmpty()) log.debug("Outbox relayed {} message(s)", sent.size());
        // Rows that failed stay (attempts incremented). If NOTHING was sent, stop looping this run so a Kafka
        // outage does not spin; the next poll tries again.
        return sent.isEmpty() ? 0 : batch.size();
    }

    private void fail(OutboxMessage row, Exception ex) {
        row.setAttempts(row.getAttempts() + 1);
        String err = ex.toString();
        row.setLastError(err.length() > MAX_ERROR_LENGTH ? err.substring(0, MAX_ERROR_LENGTH) : err);
        repository.save(row);
        log.warn("Outbox publish failed id={} event={} attempts={}: {}", row.getId(), row.getEventId(), row.getAttempts(), ex.toString());
    }
}
