package dev.ledgerflow.ledger.outbox;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty("ledgerflow.outbox.enabled")
class OutboxScheduler {
    private static final Logger log = LoggerFactory.getLogger(OutboxScheduler.class);

    private final OutboxPublisher publisher;
    private final OutboxProperties properties;
    private final JdbcClient jdbc;

    OutboxScheduler(OutboxPublisher publisher, OutboxProperties properties, JdbcClient jdbc, MeterRegistry metrics) {
        this.publisher = publisher;
        this.properties = properties;
        this.jdbc = jdbc;
        // The number to alert on: it climbs when Kafka is down and returns to zero after recovery.
        Gauge.builder("ledger.outbox.unpublished", this, OutboxScheduler::unpublished).register(metrics);
    }

    @Scheduled(fixedDelayString = "${ledgerflow.outbox.poll-interval}")
    void publish() {
        try {
            while (publisher.publishBatch() == properties.batchSize()) { /* keep going until caught up */ }
        } catch (RuntimeException e) {
            log.warn("Outbox poll failed; will retry", e);
        }
    }

    @Scheduled(cron = "0 0 3 * * *")
    void deleteOldEvents() {
        jdbc.sql("DELETE FROM outbox_events WHERE published_at < now() - INTERVAL '7 days'").update();
    }

    private double unpublished() {
        return jdbc.sql("SELECT count(*) FROM outbox_events WHERE published_at IS NULL").query(Long.class).single();
    }
}
