package dev.ledgerflow.activity;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("ledgerflow.activity")
record ActivityProperties(String topic, String deadLetterTopic, int maxDebitsPerMinute) {}
