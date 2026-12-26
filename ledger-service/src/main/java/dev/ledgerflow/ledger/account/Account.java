package dev.ledgerflow.ledger.account;

import dev.ledgerflow.ledger.common.LedgerException;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "accounts")
public class Account {
    @Id
    private UUID id;
    private String ownerId;
    private String name;
    private String currency;
    private long balanceMinor;
    private boolean systemAccount;
    private Instant createdAt;

    protected Account() {}

    Account(String ownerId, String name, String currency) {
        this.id = UUID.randomUUID();
        this.ownerId = ownerId;
        this.name = name;
        this.currency = currency;
        this.createdAt = Instant.now();
    }

    /** Only call while holding this account's row lock. */
    public void debit(long amountMinor) {
        if (!systemAccount && balanceMinor < amountMinor) {
            throw LedgerException.conflict("insufficient_funds", "The source account does not have enough money.");
        }
        try {
            balanceMinor = Math.subtractExact(balanceMinor, amountMinor);
        } catch (ArithmeticException e) {
            throw balanceOverflow();
        }
    }

    /** Only call while holding this account's row lock. */
    public void credit(long amountMinor) {
        try {
            balanceMinor = Math.addExact(balanceMinor, amountMinor);
        } catch (ArithmeticException e) {
            throw balanceOverflow();
        }
    }

    /**
     * A balance that no longer fits in a long is a refusal with a stable code,
     * not an unhandled ArithmeticException surfacing as HTTP 500. The
     * transaction rolls back, so neither balance nor entries change.
     */
    private static LedgerException balanceOverflow() {
        return LedgerException.conflict("balance_overflow",
                "This account's balance cannot represent a movement of this size.");
    }

    public boolean isOwnedBy(String callerId) {
        return !systemAccount && ownerId.equals(callerId);
    }

    public UUID getId() { return id; }
    public String getOwnerId() { return ownerId; }
    public String getName() { return name; }
    public String getCurrency() { return currency; }
    public long getBalanceMinor() { return balanceMinor; }
    public boolean isSystemAccount() { return systemAccount; }
    public Instant getCreatedAt() { return createdAt; }
}
