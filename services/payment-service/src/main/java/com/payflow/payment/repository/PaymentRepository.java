package com.payflow.payment.repository;

import com.payflow.payment.domain.Payment;
import jakarta.persistence.LockModeType;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Persistence gateway for business payment lifecycle records.
 */
public interface PaymentRepository extends JpaRepository<Payment, UUID>, JpaSpecificationExecutor<Payment> {

    Optional<Payment> findByExternalRef(String externalRef);

    Optional<Payment> findByJournalId(UUID journalId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Payment p WHERE p.id = :id")
    Optional<Payment> findByIdForUpdate(@Param("id") UUID id);

    @Query("""
            SELECT COALESCE(SUM(p.amount), 0)
            FROM Payment p
            WHERE p.originalPaymentId = :originalPaymentId
              AND p.paymentType = com.payflow.payment.domain.PaymentType.REFUND
              AND p.status IN (
                  com.payflow.payment.domain.PaymentStatus.INITIATED,
                  com.payflow.payment.domain.PaymentStatus.PENDING,
                  com.payflow.payment.domain.PaymentStatus.PROCESSING,
                  com.payflow.payment.domain.PaymentStatus.SUCCEEDED
              )
            """)
    BigDecimal sumReservedOrSucceededRefundAmount(@Param("originalPaymentId") UUID originalPaymentId);

    @Query("""
            SELECT COALESCE(SUM(p.amount), 0)
            FROM Payment p
            WHERE p.originalPaymentId = :originalPaymentId
              AND p.paymentType = com.payflow.payment.domain.PaymentType.REFUND
              AND p.status = com.payflow.payment.domain.PaymentStatus.SUCCEEDED
            """)
    BigDecimal sumSucceededRefundAmount(@Param("originalPaymentId") UUID originalPaymentId);

    List<Payment> findAllByOriginalPaymentIdOrderByCreatedAtAscIdAsc(UUID originalPaymentId);

    Page<Payment> findAllBySourceAccountIdOrDestinationAccountIdOrderByCreatedAtDescIdDesc(
            UUID sourceAccountId,
            UUID destinationAccountId,
            Pageable pageable
    );

    @Query("""
            SELECT COALESCE(SUM(p.amount), 0)
            FROM Payment p
            WHERE p.initiatedBy = :userId
              AND p.paymentType = com.payflow.payment.domain.PaymentType.P2P_TRANSFER
              AND p.currency = :currency
              AND p.createdAt >= :since
              AND p.status IN (
                  com.payflow.payment.domain.PaymentStatus.INITIATED,
                  com.payflow.payment.domain.PaymentStatus.PENDING,
                  com.payflow.payment.domain.PaymentStatus.PROCESSING,
                  com.payflow.payment.domain.PaymentStatus.SUCCEEDED
              )
            """)
    BigDecimal sumOutgoingTransferAmountSince(
            @Param("userId") UUID userId,
            @Param("currency") String currency,
            @Param("since") Instant since
    );

    @Query("""
            SELECT COUNT(p)
            FROM Payment p
            WHERE p.initiatedBy = :userId
              AND p.paymentType = com.payflow.payment.domain.PaymentType.P2P_TRANSFER
              AND p.createdAt >= :since
              AND p.status IN (
                  com.payflow.payment.domain.PaymentStatus.INITIATED,
                  com.payflow.payment.domain.PaymentStatus.PENDING,
                  com.payflow.payment.domain.PaymentStatus.PROCESSING,
                  com.payflow.payment.domain.PaymentStatus.SUCCEEDED
              )
            """)
    long countOutgoingTransfersSince(@Param("userId") UUID userId, @Param("since") Instant since);
}
