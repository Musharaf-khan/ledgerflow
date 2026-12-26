package dev.ledgerflow.ledger.outbox;

import java.sql.Timestamp;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** Saves events next to the data they describe, so neither can exist without the other. */
@Component
public class Outbox {
    private final JdbcClient jdbc;
    private final JsonMapper json;

    Outbox(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void add(AccountEntryPosted event) {
        jdbc.sql("INSERT INTO outbox_events (event_id, event_key, payload, created_at) VALUES (?, ?, ?, ?)")
                .params(event.eventId(), event.accountId().toString(), json.writeValueAsString(event),
                        Timestamp.from(event.occurredAt()))
                .update();
    }
}
