package dev.ledgerflow.activity;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** This service's own view of the ledger's event. Fields it doesn't use are ignored. */
record AccountEntryPosted(UUID eventId, long entryId, UUID transferId, String transferType, UUID accountId, String ownerId,
                          String direction, long amountMinor, String currency, long balanceAfterMinor, String description,
                          Instant occurredAt) {
    AccountEntryPosted {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(transferId, "transferId");
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(ownerId, "ownerId");
        Objects.requireNonNull(direction, "direction");
        Objects.requireNonNull(occurredAt, "occurredAt");
    }
}
