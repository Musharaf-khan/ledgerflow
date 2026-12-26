package dev.ledgerflow.ledger;

import dev.ledgerflow.ledger.account.Account;
import dev.ledgerflow.ledger.account.AccountService;
import dev.ledgerflow.ledger.reconciliation.ReconciliationService;
import dev.ledgerflow.ledger.transfer.TransferService;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;

/** Runs against real PostgreSQL and Kafka. After every test the whole ledger must still reconcile. */
@SpringBootTest(properties = {"ledgerflow.outbox.enabled=false", "management.server.port="})
@AutoConfigureMockMvc
abstract class IntegrationTest {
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

    @Autowired AccountService accounts;
    @Autowired TransferService transfers;
    @Autowired ReconciliationService reconciliation;
    @Autowired JdbcClient jdbc;

    @AfterEach
    void ledgerStillReconciles() {
        assertThat(reconciliation.check().healthy()).isTrue();
    }

    static String newOwner() {
        return "user-" + UUID.randomUUID();
    }

    static String newKey() {
        return UUID.randomUUID().toString();
    }

    Account fundedAccount(String owner, long amountMinor) {
        Account account = accounts.open(owner, "Checking", "USD");
        if (amountMinor > 0) {
            transfers.deposit("ops-1", newKey(), account.getId(), amountMinor, "USD", "Test funds");
        }
        return account;
    }

    long balance(Account account) {
        return jdbc.sql("SELECT balance_minor FROM accounts WHERE id = ?").param(account.getId())
                .query(Long.class).single();
    }

    long count(String table) {
        return jdbc.sql("SELECT count(*) FROM " + table).query(Long.class).single();
    }
}
