package com.payflow.ledger.repository;

import com.payflow.ledger.domain.JournalTransaction;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.repository.Repository;

/**
 * Append-only persistence gateway for immutable {@link JournalTransaction} records.
 * Deliberately extends {@link Repository} instead of {@code JpaRepository} so no update or delete
 * methods exist on the repository contract.
 */
public interface JournalTransactionRepository extends Repository<JournalTransaction, UUID> {

    <S extends JournalTransaction> S save(S journalTransaction);

    <S extends JournalTransaction> S saveAndFlush(S journalTransaction);

    Optional<JournalTransaction> findById(UUID id);

    Optional<JournalTransaction> findByReferenceCode(String referenceCode);

    boolean existsByReferenceCode(String referenceCode);
}
