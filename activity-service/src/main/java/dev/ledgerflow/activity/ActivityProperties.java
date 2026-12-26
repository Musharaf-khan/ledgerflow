package dev.ledgerflow.activity;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Checked at startup so a bad value fails fast instead of misbehaving quietly. */
@ConfigurationProperties("ledgerflow.activity")
record ActivityProperties(String topic, String deadLetterTopic, int maxDebitsPerMinute) {
    ActivityProperties {
        if (topic == null || topic.isBlank()) {
            throw new IllegalArgumentException("ledgerflow.activity.topic must not be blank");
        }
        if (deadLetterTopic == null || deadLetterTopic.isBlank()) {
            throw new IllegalArgumentException("ledgerflow.activity.dead-letter-topic must not be blank");
        }
        if (deadLetterTopic.equals(topic)) {
            // Dead letters would be republished to the topic they failed on, looping forever.
            throw new IllegalArgumentException(
                    "ledgerflow.activity.dead-letter-topic must differ from ledgerflow.activity.topic");
        }
        if (maxDebitsPerMinute < 0) {
            throw new IllegalArgumentException("ledgerflow.activity.max-debits-per-minute must not be negative");
        }
    }
}
