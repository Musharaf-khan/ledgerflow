package dev.ledgerflow.ledger;

import dev.ledgerflow.ledger.common.LedgerException;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TransferServiceTest extends IntegrationTest {

    @Test
    void movesMoneyWithOneDebitAndOneCredit() {
        String alice = newOwner();
        var source = fundedAccount(alice, 10_000);
        var destination = fundedAccount(newOwner(), 0);

        var result = transfers.transfer(alice, newKey(), source.getId(), destination.getId(), 2_500, "USD", "Rent");

        assertThat(result.replayed()).isFalse();
        assertThat(balance(source)).isEqualTo(7_500);
        assertThat(balance(destination)).isEqualTo(2_500);
        var entries = jdbc.sql("SELECT direction || ':' || amount_minor || ':' || balance_after_minor FROM ledger_entries "
                + "WHERE transfer_id = ? ORDER BY id").param(result.transfer().getId()).query(String.class).list();
        assertThat(entries).containsExactly("DEBIT:2500:7500", "CREDIT:2500:2500");
    }

    @Test
    void insufficientFundsChangesNothing() {
        String alice = newOwner();
        var source = fundedAccount(alice, 100);
        var destination = fundedAccount(newOwner(), 0);
        long transfersBefore = count("transfers");
        long eventsBefore = count("outbox_events");
        String key = newKey();

        assertCode("insufficient_funds", () ->
                transfers.transfer(alice, key, source.getId(), destination.getId(), 101, "USD", null));

        assertThat(balance(source)).isEqualTo(100);
        assertThat(count("transfers")).isEqualTo(transfersBefore);
        assertThat(count("outbox_events")).isEqualTo(eventsBefore);
        // A failed attempt does not burn the key: the client can add funds and retry.
        transfers.deposit("ops-1", newKey(), source.getId(), 1, "USD", null);
        assertThat(transfers.transfer(alice, key, source.getId(), destination.getId(), 101, "USD", null).replayed()).isFalse();
    }

    @Test
    void sameKeyReturnsTheOriginalTransfer() {
        String alice = newOwner();
        var source = fundedAccount(alice, 1_000);
        var destination = fundedAccount(newOwner(), 0);
        String key = newKey();

        var first = transfers.transfer(alice, key, source.getId(), destination.getId(), 400, "USD", "Once");
        var second = transfers.transfer(alice, key, source.getId(), destination.getId(), 400, "USD", "Once");

        assertThat(second.replayed()).isTrue();
        assertThat(second.transfer().getId()).isEqualTo(first.transfer().getId());
        assertThat(balance(source)).isEqualTo(600);
    }

    @Test
    void sameKeyWithDifferentRequestIsRefused() {
        String alice = newOwner();
        var source = fundedAccount(alice, 1_000);
        var destination = fundedAccount(newOwner(), 0);
        String key = newKey();
        transfers.transfer(alice, key, source.getId(), destination.getId(), 400, "USD", null);

        assertCode("idempotency_key_reused", () ->
                transfers.transfer(alice, key, source.getId(), destination.getId(), 401, "USD", null));
        assertThat(balance(source)).isEqualTo(600);
    }

    @Test
    void keysBelongToTheCallerWhoUsedThem() {
        String alice = newOwner();
        String bob = newOwner();
        var a = fundedAccount(alice, 1_000);
        var b = fundedAccount(bob, 1_000);
        String key = newKey();

        transfers.transfer(alice, key, a.getId(), b.getId(), 100, "USD", null);
        var bobs = transfers.transfer(bob, key, b.getId(), a.getId(), 50, "USD", null);

        assertThat(bobs.replayed()).isFalse();
        assertThat(balance(a)).isEqualTo(950);
    }

    @Test
    void refusesInvalidTransfers() {
        String alice = newOwner();
        var usd = fundedAccount(alice, 1_000);
        var eur = accounts.open(alice, "Euro", "EUR");
        var other = fundedAccount(newOwner(), 1_000);
        UUID system = UUID.fromString("00000000-0000-0000-0000-000000000001");

        assertCode("same_account", () -> transfers.transfer(alice, newKey(), usd.getId(), usd.getId(), 1, "USD", null));
        assertCode("currency_mismatch", () -> transfers.transfer(alice, newKey(), usd.getId(), eur.getId(), 1, "USD", null));
        assertCode("account_not_found", () -> transfers.transfer(alice, newKey(), other.getId(), usd.getId(), 1, "USD", null));
        assertCode("account_not_found", () -> transfers.transfer(alice, newKey(), usd.getId(), UUID.randomUUID(), 1, "USD", null));
        assertCode("account_not_found", () -> transfers.transfer(alice, newKey(), usd.getId(), system, 1, "USD", null));
        assertCode("invalid_amount", () -> transfers.transfer(alice, newKey(), usd.getId(), other.getId(), 0, "USD", null));
        assertCode("invalid_amount", () -> transfers.transfer(alice, newKey(), usd.getId(), other.getId(), -5, "USD", null));
        assertCode("unsupported_currency", () -> accounts.open(alice, "Yen", "JPY"));
        assertThat(balance(usd)).isEqualTo(1_000);
    }

    @Test
    void refusesABalanceThatWouldOverflow() {
        var account = fundedAccount(newOwner(), 0);
        assertCode("invalid_amount", () ->
                transfers.deposit("ops-1", newKey(), account.getId(), Long.MAX_VALUE, "USD", null));
        assertThat(balance(account)).isZero();
    }

    @Test
    void aBalanceThatWouldOverflowIsRefusedWithAStableCode() {
        var account = fundedAccount(newOwner(), 0);
        long transfersBefore = count("transfers");
        // Park the balance near Long.MAX_VALUE directly: reaching it through
        // deposits would take tens of millions of maximum-size deposits.
        jdbc.sql("UPDATE accounts SET balance_minor = ? WHERE id = ?")
                .params(Long.MAX_VALUE - 10, account.getId()).update();
        try {
            assertCode("balance_overflow", () ->
                    transfers.deposit("ops-1", newKey(), account.getId(), 100, "USD", null));
            // Rolled back: no transfer, no entries, balance untouched. The
            // system account was debited first in the same transaction, so
            // this also proves that debit did not survive on its own.
            assertThat(balance(account)).isEqualTo(Long.MAX_VALUE - 10);
            assertThat(count("transfers")).isEqualTo(transfersBefore);
        } finally {
            // Restore the real balance so the after-test reconciliation holds.
            jdbc.sql("UPDATE accounts SET balance_minor = 0 WHERE id = ?").param(account.getId()).update();
        }
    }

    @Test
    void reversalRestoresBalancesAndHappensOnlyOnce() {
        String alice = newOwner();
        var source = fundedAccount(alice, 1_000);
        var destination = fundedAccount(newOwner(), 0);
        var original = transfers.transfer(alice, newKey(), source.getId(), destination.getId(), 300, "USD", null).transfer();

        var reversal = transfers.reverse("ops-1", newKey(), original.getId()).transfer();

        assertThat(reversal.getReversesTransferId()).isEqualTo(original.getId());
        assertThat(balance(source)).isEqualTo(1_000);
        assertThat(balance(destination)).isZero();
        assertCode("already_reversed", () -> transfers.reverse("ops-1", newKey(), original.getId()));
        assertCode("not_reversible", () -> transfers.reverse("ops-1", newKey(), reversal.getId()));
        assertCode("transfer_not_found", () -> transfers.reverse("ops-1", newKey(), UUID.randomUUID()));
    }

    @Test
    void databaseRefusesToRewriteHistory() {
        var account = fundedAccount(newOwner(), 500);
        assertThatThrownBy(() -> jdbc.sql("UPDATE ledger_entries SET amount_minor = 1 WHERE account_id = ?")
                .param(account.getId()).update()).hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.sql("DELETE FROM transfers WHERE destination_account_id = ?")
                .param(account.getId()).update()).hasMessageContaining("append-only");
    }

    @Test
    void databaseRefusesATransferWithoutEntries() {
        var a = fundedAccount(newOwner(), 500);
        var b = fundedAccount(newOwner(), 500);
        assertThatThrownBy(() -> jdbc.sql("INSERT INTO transfers (id, type, source_account_id, destination_account_id, "
                + "amount_minor, currency, created_by, created_at) VALUES (gen_random_uuid(), 'TRANSFER', ?, ?, 5, 'USD', 'x', now())")
                .params(a.getId(), b.getId()).update()).hasMessageContaining("not balanced");
    }

    static void assertCode(String code, org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(LedgerException.class,
                e -> assertThat(e.code()).isEqualTo(code));
    }
}
