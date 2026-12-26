package com.payflow.kyc.service;

import com.payflow.common.exception.ConflictException;
import com.payflow.common.exception.ResourceNotFoundException;
import com.payflow.identity.domain.User;
import com.payflow.identity.repository.UserRepository;
import com.payflow.kyc.api.KycProfileResponse;
import com.payflow.kyc.api.KycSubmissionRequest;
import com.payflow.kyc.config.KycLimitProperties;
import com.payflow.kyc.domain.KycProfile;
import com.payflow.kyc.domain.KycStatus;
import com.payflow.kyc.domain.KycTier;
import com.payflow.kyc.repository.KycProfileRepository;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Application service for user KYC submissions and tier-limit status queries.
 *
 * <p>Unverified users without a KYC profile default to {@link KycTier#TIER_0}. Only document type
 * and the last 4 alphanumeric characters are persisted or returned; raw ID numbers are never stored
 * or logged.</p>
 */
@Service
public class KycService {

    private static final Logger log = LoggerFactory.getLogger(KycService.class);
    private static final String KYC_PENDING_CODE = "KYC_SUBMISSION_PENDING";
    private static final String KYC_PENDING_TITLE = "KYC Submission Pending";
    private static final String KYC_PENDING_DETAIL = "A KYC submission is already pending review.";
    private static final String KYC_APPROVED_CODE = "KYC_ALREADY_APPROVED";
    private static final String KYC_APPROVED_TITLE = "KYC Already Approved";
    private static final String KYC_APPROVED_DETAIL = "Your KYC profile is already approved.";

    private final KycProfileRepository kycProfileRepository;
    private final UserRepository userRepository;
    private final KycLimitProperties kycLimitProperties;

    public KycService(
            KycProfileRepository kycProfileRepository,
            UserRepository userRepository,
            KycLimitProperties kycLimitProperties
    ) {
        this.kycProfileRepository = Objects.requireNonNull(kycProfileRepository, "kycProfileRepository must not be null");
        this.userRepository = Objects.requireNonNull(userRepository, "userRepository must not be null");
        this.kycLimitProperties = Objects.requireNonNull(kycLimitProperties, "kycLimitProperties must not be null");
    }

    /**
     * Submits a new KYC request (or resubmits a previously rejected request) as {@link KycStatus#PENDING},
     * storing only the document type and last 4 alphanumeric characters.
     */
    @Transactional
    public KycProfileResponse submitKyc(UUID currentUserId, KycSubmissionRequest request) {
        Objects.requireNonNull(currentUserId, "currentUserId must not be null");
        Objects.requireNonNull(request, "request must not be null");

        String documentLast4 = KycProfile.extractDocumentLast4(request.documentNumber());

        User user = userRepository.findById(currentUserId)
                .orElseThrow(() -> new ResourceNotFoundException("USER_NOT_FOUND", "User account was not found."));

        Optional<KycProfile> existingOpt = kycProfileRepository.findByUserIdForUpdate(currentUserId);
        KycProfile profile;
        if (existingOpt.isPresent()) {
            KycProfile existing = existingOpt.get();
            if (existing.getStatus() == KycStatus.PENDING) {
                throw duplicatePendingConflict();
            }
            if (existing.getStatus() == KycStatus.APPROVED) {
                throw new ConflictException(KYC_APPROVED_CODE, KYC_APPROVED_TITLE, KYC_APPROVED_DETAIL);
            }
            existing.resubmit(request.documentType(), documentLast4);
            profile = existing;
        } else {
            profile = new KycProfile(user, request.documentType(), documentLast4);
        }

        KycProfile saved;
        try {
            saved = kycProfileRepository.saveAndFlush(profile);
        } catch (DataIntegrityViolationException ex) {
            if (isUserUniqueConstraintViolation(ex)) {
                throw duplicatePendingConflict();
            }
            throw ex;
        }

        log.info("KYC submission recorded [userId={}, kycId={}, documentType={}]",
                currentUserId, saved.getId(), saved.getDocumentType());
        return KycProfileResponse.from(saved, kycLimitProperties.forTier(saved.getTier()));
    }

    /**
     * Returns the current user's KYC profile and effective tier limits, defaulting to
     * {@link KycTier#TIER_0} when no KYC submission exists yet.
     */
    @Transactional(readOnly = true)
    public KycProfileResponse getMyKyc(UUID currentUserId) {
        Objects.requireNonNull(currentUserId, "currentUserId must not be null");
        return kycProfileRepository.findByUserId(currentUserId)
                .map(profile -> KycProfileResponse.from(profile, kycLimitProperties.forTier(profile.getTier())))
                .orElseGet(() -> {
                    if (!userRepository.existsById(currentUserId)) {
                        throw new ResourceNotFoundException("USER_NOT_FOUND", "User account was not found.");
                    }
                    return KycProfileResponse.unverified(
                            currentUserId,
                            kycLimitProperties.forTier(KycTier.TIER_0)
                    );
                });
    }

    private static ConflictException duplicatePendingConflict() {
        return new ConflictException(KYC_PENDING_CODE, KYC_PENDING_TITLE, KYC_PENDING_DETAIL);
    }

    private static boolean isUserUniqueConstraintViolation(DataIntegrityViolationException ex) {
        Throwable cursor = ex;
        while (cursor != null) {
            String message = cursor.getMessage();
            if (message != null && message.toLowerCase(Locale.ROOT).contains("uk_kyc_profiles_user_id")) {
                return true;
            }
            cursor = cursor.getCause();
        }
        return false;
    }
}
