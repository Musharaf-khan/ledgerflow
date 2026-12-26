package dev.ledgerflow.ledger.transfer;

import dev.ledgerflow.ledger.common.LedgerException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Remembers which transfer each caller's key produced. Must run inside the transfer's transaction. */
@Component
class IdempotencyStore {
    private final JdbcClient jdbc;

    IdempotencyStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Claims the key for a new transfer, or returns the transfer that already used it.
     *
     * <p>If another transaction holds the same key, the INSERT waits for it. A commit means
     * we find its transfer. A rollback means the key is free and we claim it.
     */
    Optional<UUID> claim(String callerId, String key, String request, UUID newTransferId) {
        String hash = sha256(request);
        int inserted = jdbc.sql("""
                INSERT INTO idempotency_records (caller_id, idem_key, request_hash, transfer_id)
                VALUES (?, ?, ?, ?) ON CONFLICT DO NOTHING""")
                .params(callerId, key, hash, newTransferId).update();
        if (inserted == 1) return Optional.empty();

        record Existing(String requestHash, UUID transferId) {}
        var existing = jdbc.sql("SELECT request_hash, transfer_id FROM idempotency_records WHERE caller_id = ? AND idem_key = ?")
                .params(callerId, key).query(Existing.class).single();
        if (!existing.requestHash().equals(hash)) {
            throw LedgerException.invalid("idempotency_key_reused", "This Idempotency-Key was used for a different request.");
        }
        return Optional.of(existing.transferId());
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
