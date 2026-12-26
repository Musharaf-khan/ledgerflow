package dev.ledgerflow.ledger.account;

import dev.ledgerflow.ledger.common.LedgerException;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AccountService {
    private final AccountRepository accounts;

    AccountService(AccountRepository accounts) {
        this.accounts = accounts;
    }

    @Transactional
    public Account open(String ownerId, String name, String currency) {
        if (accounts.findSystemAccountId(currency).isEmpty()) {
            throw LedgerException.invalid("unsupported_currency", "Supported currencies are USD, EUR and GBP.");
        }
        return accounts.save(new Account(ownerId, name, currency));
    }

    @Transactional(readOnly = true)
    public List<Account> ownedBy(String ownerId) {
        return accounts.findByOwnerIdOrderByCreatedAt(ownerId);
    }

    /** Someone else's account looks the same as a missing one, so ids can't be probed. */
    @Transactional(readOnly = true)
    public Account getOwned(String callerId, UUID accountId) {
        return accounts.findById(accountId).filter(a -> a.isOwnedBy(callerId))
                .orElseThrow(() -> LedgerException.notFound("account"));
    }
}
