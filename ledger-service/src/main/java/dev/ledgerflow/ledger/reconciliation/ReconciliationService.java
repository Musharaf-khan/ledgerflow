package dev.ledgerflow.ledger.reconciliation;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Recomputes every balance from the ledger entries and compares it with the stored one. */
@Service
public class ReconciliationService {
    public record Report(boolean healthy, long accountsChecked, long accountsWithWrongBalance, long currenciesOutOfBalance) {}

    private final JdbcClient jdbc;

    ReconciliationService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** One statement, so it sees a single consistent snapshot while transfers keep running. */
    @Transactional(readOnly = true)
    public Report check() {
        return jdbc.sql("""
                WITH computed AS (
                    SELECT a.currency, a.balance_minor,
                           COALESCE((SELECT sum(CASE e.direction WHEN 'CREDIT' THEN e.amount_minor ELSE -e.amount_minor END)
                                       FROM ledger_entries e WHERE e.account_id = a.id), 0) AS from_entries
                      FROM accounts a)
                SELECT count(*) AS checked,
                       count(*) FILTER (WHERE balance_minor <> from_entries) AS wrong,
                       (SELECT count(*) FROM (SELECT 1 FROM computed GROUP BY currency HAVING sum(balance_minor) <> 0) c) AS off
                  FROM computed""")
                .query((rs, n) -> new Report(rs.getLong("wrong") == 0 && rs.getLong("off") == 0,
                        rs.getLong("checked"), rs.getLong("wrong"), rs.getLong("off")))
                .single();
    }
}
