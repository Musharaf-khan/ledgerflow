package dev.ledgerflow.activity;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

/** Sends dead letters back to the main topic once the cause is fixed. */
@Component
class DeadLetterReplayer {
    private final ConsumerFactory<String, String> consumers;
    private final KafkaTemplate<String, String> kafka;
    private final ActivityProperties properties;

    DeadLetterReplayer(ConsumerFactory<String, String> consumers, KafkaTemplate<String, String> kafka, ActivityProperties properties) {
        this.consumers = consumers;
        this.kafka = kafka;
        this.properties = properties;
    }

    /**
     * Replays what is there now and returns the count. An event that fails again comes back as a new
     * dead letter, which this run won't pick up, so it can't loop forever.
     */
    synchronized int replay() {
        try (var consumer = consumers.createConsumer("activity-dead-letter-replay", "")) {
            List<TopicPartition> partitions = consumer.partitionsFor(properties.deadLetterTopic()).stream()
                    .map(p -> new TopicPartition(p.topic(), p.partition())).toList();
            consumer.assign(partitions);
            Map<TopicPartition, Long> ends = consumer.endOffsets(partitions);
            int replayed = 0;
            while (partitions.stream().anyMatch(p -> consumer.position(p) < ends.get(p))) {
                for (ConsumerRecord<String, String> dead : consumer.poll(Duration.ofMillis(500))) {
                    if (dead.offset() >= ends.get(new TopicPartition(dead.topic(), dead.partition()))) continue;
                    kafka.send(properties.topic(), dead.key(), dead.value()).join();
                    replayed++;
                }
                // Record progress only after Kafka has the replayed copies. A crash here repeats some, which is harmless.
                consumer.commitSync(partitions.stream().collect(java.util.stream.Collectors.toMap(p -> p,
                        p -> new org.apache.kafka.clients.consumer.OffsetAndMetadata(Math.min(consumer.position(p), ends.get(p))))));
            }
            return replayed;
        }
    }
}
