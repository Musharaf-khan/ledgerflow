package dev.ledgerflow.activity;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class ActivityService {
    record Entry(long entryId, UUID transferId, String transferType, String direction, long amountMinor, String currency,
                 long balanceAfterMinor, String description, Instant occurredAt) {}

    record Alert(UUID accountId, Instant minute, int debitCount) {}

    private final JdbcClient jdbc;
    private final ActivityProperties properties;

    ActivityService(JdbcClient jdbc, ActivityProperties properties) {
        this.jdbc = jdbc;
        this.properties = properties;
    }

    /**
     * Returns false when this entry was already recorded. The conflict target is
     * deliberately not named: a redelivery repeats the event id, but the same
     * ledger entry republished under a fresh event id is the same duplicate,
     * and either unique key (event_id, entry_id) should make it harmless
     * instead of failing retries and landing in the dead-letter topic.
     */
    @Transactional
    boolean record(AccountEntryPosted e) {
        int inserted = jdbc.sql("""
                INSERT INTO activity_entries (event_id, entry_id, transfer_id, transfer_type, account_id, owner_id, direction,
                                              amount_minor, currency, balance_after_minor, description, occurred_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT DO NOTHING""")
                .params(e.eventId(), e.entryId(), e.transferId(), e.transferType(), e.accountId(), e.ownerId(), e.direction(),
                        e.amountMinor(), e.currency(), e.balanceAfterMinor(), e.description(), Timestamp.from(e.occurredAt()))
                .update();
        if (inserted == 0) return false;
        if (e.direction().equals("DEBIT") && e.transferType().equals("TRANSFER")) checkVelocity(e);
        return true;
    }

    /** Counts by when the transfer happened, not when the event arrived, so a backlog doesn't raise false alerts. */
    private void checkVelocity(AccountEntryPosted e) {
        Instant minute = e.occurredAt().truncatedTo(ChronoUnit.MINUTES);
        int debits = jdbc.sql("""
                SELECT count(*) FROM activity_entries
                 WHERE account_id = ? AND direction = 'DEBIT' AND transfer_type = 'TRANSFER' AND occurred_at >= ? AND occurred_at < ?""")
                .params(e.accountId(), Timestamp.from(minute), Timestamp.from(minute.plus(1, ChronoUnit.MINUTES)))
                .query(Integer.class).single();
        if (debits > properties.maxDebitsPerMinute()) {
            // GREATEST, not a plain overwrite: two events for the same minute can be
            // counted concurrently, and the later upsert must not lower the alert.
            jdbc.sql("""
                    INSERT INTO velocity_alerts (account_id, owner_id, minute, debit_count) VALUES (?, ?, ?, ?)
                    ON CONFLICT (account_id, minute) DO UPDATE
                       SET debit_count = GREATEST(velocity_alerts.debit_count, EXCLUDED.debit_count)""")
                    .params(e.accountId(), e.ownerId(), Timestamp.from(minute), debits).update();
        }
    }

    /** Sorted by ledger entry id, so the order is right even if events arrived out of order. */
    @Transactional(readOnly = true)
    List<Entry> history(String ownerId, UUID accountId, long before, int limit) {
        return jdbc.sql("""
                SELECT entry_id, transfer_id, transfer_type, direction, amount_minor, currency, balance_after_minor, description, occurred_at
                  FROM activity_entries WHERE owner_id = ? AND account_id = ? AND entry_id < ? ORDER BY entry_id DESC LIMIT ?""")
                .params(ownerId, accountId, before, limit)
                .query((rs, n) -> new Entry(rs.getLong(1), rs.getObject(2, UUID.class), rs.getString(3), rs.getString(4),
                        rs.getLong(5), rs.getString(6), rs.getLong(7), rs.getString(8), rs.getTimestamp(9).toInstant()))
                .list();
    }

    @Transactional(readOnly = true)
    List<Alert> alerts(String ownerId) {
        return jdbc.sql("SELECT account_id, minute, debit_count FROM velocity_alerts WHERE owner_id = ? ORDER BY minute DESC LIMIT 100")
                .param(ownerId)
                .query((rs, n) -> new Alert(rs.getObject(1, UUID.class), rs.getTimestamp(2).toInstant(), rs.getInt(3)))
                .list();
    }
}
