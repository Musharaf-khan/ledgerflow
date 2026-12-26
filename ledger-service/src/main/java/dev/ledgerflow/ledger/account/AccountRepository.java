package dev.ledgerflow.ledger.account;

import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface AccountRepository extends JpaRepository<Account, UUID> {

    /**
     * SELECT ... FOR UPDATE, always in id order. Two transfers between the same
     * accounts in opposite directions then queue up instead of deadlocking.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Account a where a.id in :ids order by a.id")
    List<Account> lockInOrder(Collection<UUID> ids);

    @Query("select a.id from Account a where a.systemAccount = true and a.currency = :currency")
    Optional<UUID> findSystemAccountId(String currency);

    List<Account> findByOwnerIdOrderByCreatedAt(String ownerId);
}
