package dev.ledgerflow.activity;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "management.server.port=")
@AutoConfigureMockMvc
class ActivityServiceTest {
    static final String TOPIC = "ledger.account-entries.v1";
    static final Instant NOON = Instant.parse("2026-01-01T12:00:00Z");
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18-alpine");
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.4.0");

    static {
        POSTGRES.start();
        KAFKA.start();
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        registry.add("ledgerflow.security.public-key-location", TestTokens::publicKeyLocation);
    }

    static long nextEntryId = 1;

    @Autowired KafkaTemplate<String, String> kafka;
    @Autowired JdbcClient jdbc;
    @Autowired MockMvc mvc;
    @Autowired ActivityService activity;

    final UUID account = UUID.randomUUID();
    final String owner = "user-" + UUID.randomUUID();

    @Test
    void recordsARepeatedEventOnce() {
        String event = event(nextEntryId++, "DEBIT", 900, NOON);
        String last = event(nextEntryId++, "DEBIT", 800, NOON);
        send(event);
        send(event);
        send(last);
        waitUntil(() -> entries() >= 2);
        assertThat(entries()).isEqualTo(2);
    }

    @Test
    void showsTheRightOrderWhenEventsArriveOutOfOrder() throws Exception {
        long first = nextEntryId++;
        long second = nextEntryId++;
        send(event(second, "DEBIT", 800, NOON));
        send(event(first, "DEBIT", 900, NOON));
        waitUntil(() -> entries() == 2);
        mvc.perform(get("/api/v1/activity/{id}", account).header("Authorization", "Bearer " + TestTokens.customer(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].balanceAfterMinor").value(800))
                .andExpect(jsonPath("$[1].balanceAfterMinor").value(900));
    }

    @Test
    void hidesOtherPeoplesActivity() throws Exception {
        send(event(nextEntryId++, "DEBIT", 900, NOON));
        waitUntil(() -> entries() == 1);
        mvc.perform(get("/api/v1/activity/{id}", account).header("Authorization", "Bearer " + TestTokens.customer("eve")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get("/api/v1/activity/{id}", account)).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/admin/dead-letters/replay").header("Authorization", "Bearer " + TestTokens.customer(owner)))
                .andExpect(status().isForbidden());
    }

    @Test
    void alertsOnlyAboveTheLimitWithinOneMinute() {
        for (int i = 0; i < 5; i++) send(event(nextEntryId++, "DEBIT", 900, NOON.plusSeconds(i)));
        send(event(nextEntryId++, "DEBIT", 900, NOON.plusSeconds(60)));
        waitUntil(() -> entries() == 6);
        assertThat(activity.alerts(owner)).isEmpty();

        send(event(nextEntryId++, "DEBIT", 900, NOON.plusSeconds(59)));
        waitUntil(() -> entries() == 7);
        assertThat(activity.alerts(owner)).singleElement().satisfies(a -> assertThat(a.debitCount()).isEqualTo(6));
    }

    @Test
    void anUnreadableEventDoesNotBlockTheNextOne() {
        send("this is not json");
        send("{\"eventId\":null}");
        send(event(nextEntryId++, "CREDIT", 100, NOON));
        waitUntil(() -> entries() == 1);
    }

    @Test
    void semanticallyInvalidEventsGoToTheDeadLetterTopicUnrecorded() {
        // Well-formed JSON, impossible values. These must not land in the
        // account's history, and must not block the valid event behind them.
        send(event(nextEntryId++, "SIDEWAYS", 900, NOON));
        send(event(nextEntryId++, "DEBIT", 900, NOON).replace("\"amountMinor\":100", "\"amountMinor\":-5"));
        send(event(nextEntryId++, "DEBIT", 900, NOON).replace("\"TRANSFER\"", "\"WIRE\""));
        send(event(nextEntryId++, "CREDIT", 100, NOON));

        waitUntil(() -> entries() == 1);
        waitUntil(() -> deadLettersFor(account) == 3);
        assertThat(entries()).isEqualTo(1);
    }

    @Test
    void sameEntryUnderAFreshEventIdIsStillADuplicate() {
        long entryId = nextEntryId++;
        send(event(entryId, "CREDIT", 100, NOON));
        // Same ledger entry republished with a new event id (event() always
        // mints one): harmless, not a unique-key failure headed for the DLT.
        send(event(entryId, "CREDIT", 100, NOON));
        send(event(nextEntryId++, "CREDIT", 200, NOON));

        waitUntil(() -> entries() == 2);
        assertThat(deadLettersFor(account)).isZero();
    }

    @Test
    void eventValidationRejectsImpossibleValues() {
        UUID id = UUID.randomUUID();
        assertThatThrownBy(() -> new AccountEntryPosted(id, 0, id, "TRANSFER", account, owner,
                "DEBIT", 100, "USD", 900, null, NOON)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AccountEntryPosted(id, 1, id, null, account, owner,
                "DEBIT", 100, "USD", 900, null, NOON)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AccountEntryPosted(id, 1, id, "TRANSFER", account, " ",
                "DEBIT", 100, "USD", 900, null, NOON)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AccountEntryPosted(id, 1, id, "TRANSFER", account, owner,
                "DEBIT", 100, "usd", 900, null, NOON)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AccountEntryPosted(id, 1, id, "TRANSFER", account, owner,
                "DEBIT", 100, "USD", 900, "x".repeat(201), NOON)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void invalidActivityConfigurationIsRefused() {
        assertThatThrownBy(() -> new ActivityProperties("entries", "entries", 5))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ActivityProperties("entries", "entries.dlt", -1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ActivityProperties(" ", "entries.dlt", 5))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void replayRecoversEventsAfterTheCauseIsFixed() throws Exception {
        // Break the database in a way that outlasts the retries, then repair it.
        jdbc.sql("ALTER TABLE activity_entries RENAME TO broken").update();
        send(event(nextEntryId++, "CREDIT", 100, NOON));
        try {
            waitUntil(() -> deadLettersFor(account) == 1);
        } finally {
            jdbc.sql("ALTER TABLE broken RENAME TO activity_entries").update();
        }
        assertThat(entries()).isZero();

        mvc.perform(post("/api/v1/admin/dead-letters/replay").header("Authorization", "Bearer " + TestTokens.operator()))
                .andExpect(status().isOk());
        waitUntil(() -> entries() == 1);
    }

    private long deadLettersFor(UUID key) {
        try (var consumer = new org.apache.kafka.clients.consumer.KafkaConsumer<>(
                java.util.Map.<String, Object>of("bootstrap.servers", KAFKA.getBootstrapServers()),
                new org.apache.kafka.common.serialization.StringDeserializer(),
                new org.apache.kafka.common.serialization.StringDeserializer())) {
            var partitions = consumer.partitionsFor(TOPIC + ".dlt").stream()
                    .map(p -> new org.apache.kafka.common.TopicPartition(p.topic(), p.partition())).toList();
            consumer.assign(partitions);
            consumer.seekToBeginning(partitions);
            var ends = consumer.endOffsets(partitions);
            long found = 0;
            while (partitions.stream().anyMatch(p -> consumer.position(p) < ends.get(p))) {
                for (var r : consumer.poll(Duration.ofMillis(200))) if (key.toString().equals(r.key())) found++;
            }
            return found;
        }
    }

    private long entries() {
        return jdbc.sql("SELECT count(*) FROM activity_entries WHERE account_id = ?").param(account).query(Long.class).single();
    }

    private void send(String payload) {
        kafka.send(TOPIC, account.toString(), payload).join();
    }

    private String event(long entryId, String direction, long balance, Instant at) {
        return """
                {"eventId":"%s","entryId":%d,"transferId":"%s","transferType":"TRANSFER","accountId":"%s","ownerId":"%s",
                 "counterpartyAccountId":"%s","direction":"%s","amountMinor":100,"currency":"USD","balanceAfterMinor":%d,
                 "description":null,"occurredAt":"%s","addedLater":"ignored"}"""
                .formatted(UUID.randomUUID(), entryId, UUID.randomUUID(), account, owner, UUID.randomUUID(), direction, balance, at);
    }

    private static void waitUntil(BooleanSupplier condition) {
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (!condition.getAsBoolean()) {
            assertThat(System.nanoTime()).as("timed out").isLessThan(deadline);
            try { Thread.sleep(100); } catch (InterruptedException e) { throw new IllegalStateException(e); }
        }
    }
}
