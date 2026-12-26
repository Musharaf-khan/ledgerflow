package dev.ledgerflow.activity;

import io.micrometer.core.instrument.MeterRegistry;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.TopicPartition;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.ExponentialBackOff;
import tools.jackson.core.JacksonException;

@Configuration
class KafkaConfig {

    /**
     * Retries problems that may pass, such as a database restart. After that, or straight away
     * for an unreadable message, the event moves to the dead-letter topic so the ones behind it can continue.
     */
    @Bean
    DefaultErrorHandler errorHandler(KafkaTemplate<String, String> kafka, ActivityProperties properties, MeterRegistry metrics) {
        // Created now, not on first use: Prometheus must see it at 0 to notice the first dead letter.
        var deadLetters = metrics.counter("activity.dead_letters");
        var recoverer = new DeadLetterPublishingRecoverer(kafka, (record, error) -> {
            deadLetters.increment();
            return new TopicPartition(properties.deadLetterTopic(), record.partition());
        });
        var backOff = new ExponentialBackOff(200, 2.0);
        backOff.setMaxAttempts(4);
        var handler = new DefaultErrorHandler(recoverer, backOff);
        // JacksonException covers malformed JSON. IllegalArgumentException is what
        // AccountEntryPosted throws for well-formed JSON with impossible values
        // (negative amount, unknown direction); retrying either can never succeed.
        handler.addNotRetryableExceptions(JacksonException.class, IllegalArgumentException.class);
        return handler;
    }

    @Bean
    NewTopic accountEntries(ActivityProperties properties) {
        return TopicBuilder.name(properties.topic()).partitions(3).replicas(1).build();
    }

    /** Same partition count as the main topic, because dead letters keep their partition number. */
    @Bean
    NewTopic deadLetters(ActivityProperties properties) {
        return TopicBuilder.name(properties.deadLetterTopic()).partitions(3).replicas(1).build();
    }
}
