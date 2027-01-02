package com.payflow.ledger.repository;

import com.payflow.ledger.domain.LedgerEntry;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.repository.Repository;

/**
 * Append-only persistence gateway for immutable {@link LedgerEntry} rows.
 * Deliberately extends {@link Repository} instead of {@code JpaRepository} so no update or delete
 * methods exist on the repository contract.
 */
public interface LedgerEntryRepository extends Repository<LedgerEntry, UUID> {

    <S extends LedgerEntry> List<S> saveAll(Iterable<S> entries);

    <S extends LedgerEntry> List<S> saveAllAndFlush(Iterable<S> entries);

    Optional<LedgerEntry> findById(UUID id);

    List<LedgerEntry> findAllByJournalIdOrderByCreatedAtAscIdAsc(UUID journalId);

    List<LedgerEntry> findAllByAccountIdOrderByCreatedAtDescIdDesc(UUID accountId);
}
