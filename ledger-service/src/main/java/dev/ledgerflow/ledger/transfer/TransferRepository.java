package dev.ledgerflow.ledger.transfer;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface TransferRepository extends JpaRepository<Transfer, UUID> {
    boolean existsByReversesTransferId(UUID transferId);

    @Query("""
            select t from Transfer t where t.id = :id and exists (
              select 1 from Account a where a.ownerId = :ownerId and a.systemAccount = false
                 and (a.id = t.sourceAccountId or a.id = t.destinationAccountId))""")
    Optional<Transfer> findVisibleTo(UUID id, String ownerId);
}
