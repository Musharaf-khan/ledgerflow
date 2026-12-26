package dev.ledgerflow.activity;

import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * This service's own view of the ledger's event. Fields it doesn't use are ignored.
 *
 * <p>Values are checked here, not just presence: a well-formed JSON event with a
 * negative amount or an unknown direction is still unreadable to this service.
 * Rejecting it while parsing sends it straight to the dead-letter topic instead
 * of recording it in an account's history or retrying a database constraint.
 */
record AccountEntryPosted(UUID eventId, long entryId, UUID transferId, String transferType, UUID accountId, String ownerId,
                          String direction, long amountMinor, String currency, long balanceAfterMinor, String description,
                          Instant occurredAt) {
    private static final Set<String> TRANSFER_TYPES = Set.of("TRANSFER", "DEPOSIT", "REVERSAL");
    private static final Set<String> DIRECTIONS = Set.of("DEBIT", "CREDIT");

    AccountEntryPosted {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(transferId, "transferId");
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(ownerId, "ownerId");
        Objects.requireNonNull(occurredAt, "occurredAt");
        if (entryId <= 0) throw new IllegalArgumentException("entryId must be positive");
        if (transferType == null || !TRANSFER_TYPES.contains(transferType)) {
            throw new IllegalArgumentException("transferType must be one of " + TRANSFER_TYPES);
        }
        if (ownerId.isBlank() || ownerId.length() > 100) {
            throw new IllegalArgumentException("ownerId must be 1 to 100 characters");
        }
        if (direction == null || !DIRECTIONS.contains(direction)) {
            throw new IllegalArgumentException("direction must be DEBIT or CREDIT");
        }
        if (amountMinor <= 0) throw new IllegalArgumentException("amountMinor must be positive");
        if (currency == null || !currency.matches("[A-Z]{3}")) {
            throw new IllegalArgumentException("currency must be a three-letter code");
        }
        if (description != null && description.length() > 200) {
            throw new IllegalArgumentException("description must be at most 200 characters");
        }
    }
}
