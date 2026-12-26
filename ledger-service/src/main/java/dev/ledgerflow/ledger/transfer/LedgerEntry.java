package dev.ledgerflow.ledger.transfer;

import dev.ledgerflow.ledger.account.Account;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.Immutable;

@Entity
@Immutable
@Table(name = "ledger_entries")
public class LedgerEntry {
    public enum Direction { DEBIT, CREDIT }

    /**
     * Ids are taken one at a time while the account is locked, so within one
     * account a higher id always means a later entry. Batching them
     * (allocationSize > 1) would break that.
     */
    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "ledger_entries_seq")
    @SequenceGenerator(name = "ledger_entries_seq", sequenceName = "ledger_entries_seq", allocationSize = 1)
    private Long id;
    private UUID transferId;
    private UUID accountId;
    @Enumerated(EnumType.STRING)
    private Direction direction;
    private long amountMinor;
    private long balanceAfterMinor;
    private Instant createdAt;

    protected LedgerEntry() {}

    LedgerEntry(Transfer transfer, Account account, Direction direction) {
        this.transferId = transfer.getId();
        this.accountId = account.getId();
        this.direction = direction;
        this.amountMinor = transfer.getAmountMinor();
        this.balanceAfterMinor = account.getBalanceMinor();
        this.createdAt = transfer.getCreatedAt();
    }

    public Long getId() { return id; }
    public UUID getAccountId() { return accountId; }
    public Direction getDirection() { return direction; }
    public long getAmountMinor() { return amountMinor; }
    public long getBalanceAfterMinor() { return balanceAfterMinor; }
}
