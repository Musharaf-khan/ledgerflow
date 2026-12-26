package dev.ledgerflow.ledger.transfer;

import dev.ledgerflow.ledger.account.Account;
import dev.ledgerflow.ledger.account.AccountRepository;
import dev.ledgerflow.ledger.common.LedgerException;
import dev.ledgerflow.ledger.outbox.AccountEntryPosted;
import dev.ledgerflow.ledger.outbox.Outbox;
import dev.ledgerflow.ledger.transfer.LedgerEntry.Direction;
import dev.ledgerflow.ledger.transfer.Transfer.Type;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The only code that moves money. Each public method is one database transaction:
 * the balances, the ledger entries, the idempotency key and the outgoing events
 * are all saved together, or not at all.
 */
@Service
public class TransferService {
    /** One billion in major units. Keeps a typo from becoming a very bad day. */
    static final long MAX_AMOUNT_MINOR = 100_000_000_000L;

    public record Result(Transfer transfer, boolean replayed) {}

    private final AccountRepository accounts;
    private final TransferRepository transfers;
    private final IdempotencyStore idempotency;
    private final Outbox outbox;
    private final EntityManager entityManager;

    TransferService(AccountRepository accounts, TransferRepository transfers, IdempotencyStore idempotency,
                    Outbox outbox, EntityManager entityManager) {
        this.accounts = accounts;
        this.transfers = transfers;
        this.idempotency = idempotency;
        this.outbox = outbox;
        this.entityManager = entityManager;
    }

    @Transactional
    public Result transfer(String callerId, String key, UUID sourceId, UUID destinationId, long amountMinor,
                           String currency, String description) {
        checkAmount(amountMinor);
        if (sourceId.equals(destinationId)) {
            throw LedgerException.invalid("same_account", "Source and destination must be different accounts.");
        }
        UUID id = UUID.randomUUID();
        var existing = idempotency.claim(callerId, key,
                fingerprint(Type.TRANSFER, sourceId, destinationId, amountMinor, currency, description), id);
        if (existing.isPresent()) return replay(existing.get());

        var locked = lock(sourceId, destinationId);
        if (!locked.source().isOwnedBy(callerId) || locked.destination().isSystemAccount()) {
            throw LedgerException.notFound("account");
        }
        return post(new Transfer(id, Type.TRANSFER, sourceId, destinationId, amountMinor, currency, description,
                null, callerId, now()), locked);
    }

    /** Brings money in from outside. Operators only; see SecurityConfig. */
    @Transactional
    public Result deposit(String callerId, String key, UUID destinationId, long amountMinor, String currency,
                          String description) {
        checkAmount(amountMinor);
        UUID systemId = accounts.findSystemAccountId(currency).orElseThrow(() ->
                LedgerException.invalid("unsupported_currency", "Supported currencies are USD, EUR and GBP."));
        UUID id = UUID.randomUUID();
        var existing = idempotency.claim(callerId, key,
                fingerprint(Type.DEPOSIT, systemId, destinationId, amountMinor, currency, description), id);
        if (existing.isPresent()) return replay(existing.get());
        if (systemId.equals(destinationId)) throw LedgerException.notFound("account");

        var locked = lock(systemId, destinationId);
        return post(new Transfer(id, Type.DEPOSIT, systemId, destinationId, amountMinor, currency, description,
                null, callerId, now()), locked);
    }

    /** Undoes a transfer by posting its opposite. Operators only; see SecurityConfig. */
    @Transactional
    public Result reverse(String callerId, String key, UUID transferId) {
        var original = transfers.findById(transferId).orElseThrow(() -> LedgerException.notFound("transfer"));
        UUID id = UUID.randomUUID();
        var existing = idempotency.claim(callerId, key, Type.REVERSAL + "|" + transferId, id);
        if (existing.isPresent()) return replay(existing.get());
        if (original.getType() == Type.REVERSAL) {
            throw LedgerException.invalid("not_reversible", "A reversal can't be reversed.");
        }

        var locked = lock(original.getDestinationAccountId(), original.getSourceAccountId());
        // Checked after locking: a competing reversal has either committed or not started.
        if (transfers.existsByReversesTransferId(transferId)) {
            throw LedgerException.conflict("already_reversed", "This transfer was already reversed.");
        }
        return post(new Transfer(id, Type.REVERSAL, original.getDestinationAccountId(), original.getSourceAccountId(),
                original.getAmountMinor(), original.getCurrency(), "Reversal of " + transferId, transferId,
                callerId, now()), locked);
    }

    @Transactional(readOnly = true)
    public Transfer getVisibleTo(String callerId, UUID transferId) {
        return transfers.findVisibleTo(transferId, callerId).orElseThrow(() -> LedgerException.notFound("transfer"));
    }

    private Result post(Transfer transfer, Locked locked) {
        Account source = locked.source();
        Account destination = locked.destination();
        if (!source.getCurrency().equals(transfer.getCurrency()) || !destination.getCurrency().equals(transfer.getCurrency())) {
            throw LedgerException.invalid("currency_mismatch", "Both accounts must use the transfer's currency.");
        }
        source.debit(transfer.getAmountMinor());
        destination.credit(transfer.getAmountMinor());

        entityManager.persist(transfer);
        record(transfer, source, destination, Direction.DEBIT);
        record(transfer, destination, source, Direction.CREDIT);
        return new Result(transfer, false);
    }

    private void record(Transfer transfer, Account account, Account counterparty, Direction direction) {
        var entry = new LedgerEntry(transfer, account, direction);
        entityManager.persist(entry);
        outbox.add(new AccountEntryPosted(UUID.randomUUID(), entry.getId(), transfer.getId(), transfer.getType().name(),
                account.getId(), account.getOwnerId(), counterparty.getId(), direction.name(), entry.getAmountMinor(),
                transfer.getCurrency(), entry.getBalanceAfterMinor(), transfer.getDescription(), transfer.getCreatedAt()));
    }

    private record Locked(Account source, Account destination) {}

    private Locked lock(UUID sourceId, UUID destinationId) {
        Map<UUID, Account> byId = accounts.lockInOrder(List.of(sourceId, destinationId)).stream()
                .collect(Collectors.toMap(Account::getId, Function.identity()));
        if (byId.size() != 2) throw LedgerException.notFound("account");
        return new Locked(byId.get(sourceId), byId.get(destinationId));
    }

    private Result replay(UUID transferId) {
        return new Result(transfers.findById(transferId).orElseThrow(), true);
    }

    private static void checkAmount(long amountMinor) {
        if (amountMinor <= 0 || amountMinor > MAX_AMOUNT_MINOR) {
            throw LedgerException.invalid("invalid_amount", "Amount must be between 1 and " + MAX_AMOUNT_MINOR + " minor units.");
        }
    }

    private static String fingerprint(Type type, UUID source, UUID destination, long amount, String currency, String description) {
        return String.join("|", type.name(), source.toString(), destination.toString(), Long.toString(amount), currency,
                description == null ? "-" : "+" + description);
    }

    /** PostgreSQL keeps microseconds, so drop nanoseconds now and replays match exactly. */
    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MICROS);
    }
}
