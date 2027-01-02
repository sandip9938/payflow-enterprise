package com.payflow.payment.repository;

import com.payflow.payment.domain.Payment;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

/**
 * Persistence gateway for business payment lifecycle records.
 */
public interface PaymentRepository extends JpaRepository<Payment, UUID>, JpaSpecificationExecutor<Payment> {

    Optional<Payment> findByExternalRef(String externalRef);

    Optional<Payment> findByJournalId(UUID journalId);

    List<Payment> findAllByOriginalPaymentIdOrderByCreatedAtAscIdAsc(UUID originalPaymentId);

    Page<Payment> findAllBySourceAccountIdOrDestinationAccountIdOrderByCreatedAtDescIdDesc(
            UUID sourceAccountId,
            UUID destinationAccountId,
            Pageable pageable
    );
}
