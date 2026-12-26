package dev.ledgerflow.ledger;

import dev.ledgerflow.ledger.outbox.OutboxProperties;
import dev.ledgerflow.ledger.outbox.OutboxPublisher;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OutboxPublisherTest extends IntegrationTest {
    @Autowired OutboxPublisher publisher;

    @Test
    void invalidOutboxConfigurationIsRefusedAtStartup() {
        // Batch size 0 would spin the scheduler loop publishing nothing.
        assertThatThrownBy(() -> new OutboxProperties(true, "entries", Duration.ofMillis(200), 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new OutboxProperties(true, "entries", Duration.ofMillis(200), -1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new OutboxProperties(true, " ", Duration.ofMillis(200), 200))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new OutboxProperties(true, "entries", Duration.ZERO, 200))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void publishesEveryEventOnceInAccountOrder() {
        String alice = newOwner();
        var source = fundedAccount(alice, 1_000);
        var destination = fundedAccount(newOwner(), 0);
        for (int i = 0; i < 5; i++) {
            transfers.transfer(alice, newKey(), source.getId(), destination.getId(), 10, "USD", null);
        }

        while (publisher.publishBatch() > 0) { /* drain */ }

        assertThat(unpublished()).isZero();
        assertThat(publisher.publishBatch()).isZero();
        var balances = read(source.getId()).stream().map(r -> r.value().replaceAll(".*\"balanceAfterMinor\":(-?\\d+).*", "$1")).toList();
        assertThat(balances).containsExactly("1000", "990", "980", "970", "960", "950");
    }

    @Test
    void keepsEventsWhileKafkaIsDownAndSendsThemAfterwards() {
        while (publisher.publishBatch() > 0) { /* start clean */ }
        var docker = KAFKA.getDockerClient();
        docker.pauseContainerCmd(KAFKA.getContainerId()).exec();
        UUID accountId;
        try {
            accountId = fundedAccount(newOwner(), 500).getId(); // money still moves
            assertThat(publisher.publishBatch()).isZero();
            assertThat(unpublished()).isEqualTo(2);
        } finally {
            docker.unpauseContainerCmd(KAFKA.getContainerId()).exec();
        }
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (unpublished() > 0 && System.nanoTime() < deadline) publisher.publishBatch();

        assertThat(unpublished()).isZero();
        assertThat(read(accountId)).isNotEmpty();
    }

    private long unpublished() {
        return jdbc.sql("SELECT count(*) FROM outbox_events WHERE published_at IS NULL").query(Long.class).single();
    }

    private static List<ConsumerRecord<String, String>> read(UUID accountId) {
        try (var consumer = new KafkaConsumer<>(Map.of("bootstrap.servers", KAFKA.getBootstrapServers()),
                new StringDeserializer(), new StringDeserializer())) {
            var partitions = consumer.partitionsFor("ledger.account-entries.v1").stream()
                    .map(p -> new org.apache.kafka.common.TopicPartition(p.topic(), p.partition())).toList();
            consumer.assign(partitions);
            consumer.seekToBeginning(partitions);
            var ends = consumer.endOffsets(partitions);
            List<ConsumerRecord<String, String>> found = new ArrayList<>();
            while (partitions.stream().anyMatch(p -> consumer.position(p) < ends.get(p))) {
                consumer.poll(Duration.ofMillis(200)).forEach(r -> { if (r.key().equals(accountId.toString())) found.add(r); });
            }
            return found;
        }
    }
}
