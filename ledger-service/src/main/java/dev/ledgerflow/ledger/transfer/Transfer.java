package dev.ledgerflow.ledger.transfer;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.Immutable;

@Entity
@Immutable
@Table(name = "transfers")
public class Transfer {
    public enum Type { TRANSFER, DEPOSIT, REVERSAL }

    @Id
    private UUID id;
    @Enumerated(EnumType.STRING)
    private Type type;
    private UUID sourceAccountId;
    private UUID destinationAccountId;
    private long amountMinor;
    private String currency;
    private String description;
    private UUID reversesTransferId;
    private String createdBy;
    private Instant createdAt;

    protected Transfer() {}

    Transfer(UUID id, Type type, UUID sourceAccountId, UUID destinationAccountId, long amountMinor, String currency,
             String description, UUID reversesTransferId, String createdBy, Instant createdAt) {
        this.id = id;
        this.type = type;
        this.sourceAccountId = sourceAccountId;
        this.destinationAccountId = destinationAccountId;
        this.amountMinor = amountMinor;
        this.currency = currency;
        this.description = description;
        this.reversesTransferId = reversesTransferId;
        this.createdBy = createdBy;
        this.createdAt = createdAt;
    }

    public UUID getId() { return id; }
    public Type getType() { return type; }
    public UUID getSourceAccountId() { return sourceAccountId; }
    public UUID getDestinationAccountId() { return destinationAccountId; }
    public long getAmountMinor() { return amountMinor; }
    public String getCurrency() { return currency; }
    public String getDescription() { return description; }
    public UUID getReversesTransferId() { return reversesTransferId; }
    public String getCreatedBy() { return createdBy; }
    public Instant getCreatedAt() { return createdAt; }
}
