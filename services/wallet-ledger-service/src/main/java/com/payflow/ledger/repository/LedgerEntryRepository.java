package com.payflow.ledger.repository;

import com.payflow.ledger.api.LedgerStatementEntryResponse;
import com.payflow.ledger.domain.LedgerDirection;
import com.payflow.ledger.domain.LedgerEntry;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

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

    @Query(
            value = """
                    SELECT new com.payflow.ledger.api.LedgerStatementEntryResponse(
                        e.id,
                        e.journalId,
                        j.referenceCode,
                        j.txType,
                        j.currency,
                        e.direction,
                        e.amount,
                        e.balanceAfter,
                        j.description,
                        e.createdAt
                    )
                    FROM LedgerEntry e
                    JOIN JournalTransaction j ON j.id = e.journalId
                    WHERE e.accountId = :accountId
                      AND e.createdAt >= :from
                      AND e.createdAt <= :to
                    ORDER BY e.createdAt DESC, e.id DESC
                    """,
            countQuery = """
                    SELECT COUNT(e)
                    FROM LedgerEntry e
                    WHERE e.accountId = :accountId
                      AND e.createdAt >= :from
                      AND e.createdAt <= :to
                    """
    )
    Page<LedgerStatementEntryResponse> findStatementEntries(
            @Param("accountId") UUID accountId,
            @Param("from") Instant from,
            @Param("to") Instant to,
            Pageable pageable
    );

    @Query(
            value = """
                    SELECT new com.payflow.ledger.api.LedgerStatementEntryResponse(
                        e.id,
                        e.journalId,
                        j.referenceCode,
                        j.txType,
                        j.currency,
                        e.direction,
                        e.amount,
                        e.balanceAfter,
                        j.description,
                        e.createdAt
                    )
                    FROM LedgerEntry e
                    JOIN JournalTransaction j ON j.id = e.journalId
                    WHERE e.accountId = :accountId
                      AND e.createdAt >= :from
                      AND e.createdAt <= :to
                      AND e.direction = :direction
                    ORDER BY e.createdAt DESC, e.id DESC
                    """,
            countQuery = """
                    SELECT COUNT(e)
                    FROM LedgerEntry e
                    WHERE e.accountId = :accountId
                      AND e.createdAt >= :from
                      AND e.createdAt <= :to
                      AND e.direction = :direction
                    """
    )
    Page<LedgerStatementEntryResponse> findStatementEntriesByDirection(
            @Param("accountId") UUID accountId,
            @Param("from") Instant from,
            @Param("to") Instant to,
            @Param("direction") LedgerDirection direction,
            Pageable pageable
    );
}
