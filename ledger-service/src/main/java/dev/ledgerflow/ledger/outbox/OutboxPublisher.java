package dev.ledgerflow.ledger.outbox;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Sends saved events to Kafka, oldest first. Delivery is at-least-once: a crash after Kafka
 * accepts an event but before we record it means the event is sent again.
 */
@Component
public class OutboxPublisher {
    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);
    private static final long PUBLISHER_LOCK = 727_274L;

    private record Pending(long id, String eventKey, String payload) {}

    private final JdbcClient jdbc;
    private final KafkaTemplate<String, String> kafka;
    private final TransactionTemplate transaction;
    private final OutboxProperties properties;

    OutboxPublisher(JdbcClient jdbc, KafkaTemplate<String, String> kafka, TransactionTemplate transaction,
                    OutboxProperties properties) {
        this.jdbc = jdbc;
        this.kafka = kafka;
        this.transaction = transaction;
        this.properties = properties;
    }

    /** Returns how many events Kafka confirmed. */
    public int publishBatch() {
        return transaction.execute(status -> {
            // One publisher at a time across all instances, which keeps each account's events in order.
            // PostgreSQL releases the lock when the transaction ends, even if this process dies.
            boolean mine = jdbc.sql("SELECT pg_try_advisory_xact_lock(?)").param(PUBLISHER_LOCK).query(Boolean.class).single();
            if (!mine) return 0;

            List<Pending> batch = jdbc.sql("""
                    SELECT id, event_key, payload FROM outbox_events
                     WHERE published_at IS NULL ORDER BY id LIMIT ?""")
                    .param(properties.batchSize()).query(Pending.class).list();
            List<Long> confirmed = send(batch);
            if (!confirmed.isEmpty()) {
                jdbc.sql("UPDATE outbox_events SET published_at = now() WHERE id IN (:ids)").param("ids", confirmed).update();
            }
            return confirmed.size();
        });
    }

    /** Stops at the first failure. Everything from there on stays in the outbox for the next poll. */
    private List<Long> send(List<Pending> batch) {
        List<CompletableFuture<?>> sends = new ArrayList<>();
        try {
            for (Pending event : batch) sends.add(kafka.send(properties.topic(), event.eventKey(), event.payload()));
        } catch (RuntimeException e) {
            log.warn("Kafka is not accepting events; will retry: {}", e.getMessage());
        }
        List<Long> confirmed = new ArrayList<>();
        try {
            for (int i = 0; i < sends.size(); i++) {
                sends.get(i).get();
                confirmed.add(batch.get(i).id());
            }
        } catch (ExecutionException e) {
            log.warn("Kafka did not confirm an event; will retry: {}", e.getCause().getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return confirmed;
    }
}
