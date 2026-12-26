package com.payflow.kyc.repository;

import com.payflow.kyc.domain.KycProfile;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Spring Data JPA repository for {@link KycProfile}.
 */
public interface KycProfileRepository extends JpaRepository<KycProfile, UUID> {

    Optional<KycProfile> findByUserId(UUID userId);

    boolean existsByUserId(UUID userId);
}
