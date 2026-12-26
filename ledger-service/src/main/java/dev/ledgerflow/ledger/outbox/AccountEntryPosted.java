package dev.ledgerflow.ledger.outbox;

import java.time.Instant;
import java.util.UUID;

/**
 * Published once per ledger entry, so each transfer produces two. This is a public
 * contract: add optional fields freely, but renaming or removing one needs a new topic version.
 */
public record AccountEntryPosted(UUID eventId, long entryId, UUID transferId, String transferType, UUID accountId,
                                 String ownerId, UUID counterpartyAccountId, String direction, long amountMinor,
                                 String currency, long balanceAfterMinor, String description, Instant occurredAt) {}
