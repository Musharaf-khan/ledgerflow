package dev.ledgerflow.ledger.outbox;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Checked at startup so a bad value fails fast with a clear message. In
 * particular batchSize must be positive: the scheduler loops while a batch
 * comes back full, so a batch size of 0 would spin it forever publishing
 * nothing, and a negative one would fail every poll's SQL LIMIT.
 */
@ConfigurationProperties("ledgerflow.outbox")
public record OutboxProperties(boolean enabled, String topic, Duration pollInterval, int batchSize) {
    public OutboxProperties {
        if (topic == null || topic.isBlank()) {
            throw new IllegalArgumentException("ledgerflow.outbox.topic must not be blank");
        }
        if (pollInterval == null || pollInterval.isZero() || pollInterval.isNegative()) {
            throw new IllegalArgumentException("ledgerflow.outbox.poll-interval must be positive");
        }
        if (batchSize < 1 || batchSize > 10_000) {
            throw new IllegalArgumentException("ledgerflow.outbox.batch-size must be between 1 and 10000");
        }
    }
}
