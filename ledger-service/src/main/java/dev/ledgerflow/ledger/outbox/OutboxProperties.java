package dev.ledgerflow.ledger.outbox;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("ledgerflow.outbox")
public record OutboxProperties(boolean enabled, String topic, Duration pollInterval, int batchSize) {}
