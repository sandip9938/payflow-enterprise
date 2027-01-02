package com.payflow.kyc.service;

import com.payflow.common.exception.ConflictException;
import com.payflow.common.exception.ForbiddenOperationException;
import com.payflow.common.exception.InvalidStateTransitionException;
import com.payflow.common.exception.ResourceNotFoundException;
import com.payflow.common.web.PagedResponse;
import com.payflow.identity.domain.User;
import com.payflow.identity.repository.UserRepository;
import com.payflow.kyc.api.AdminKycProfileResponse;
import com.payflow.kyc.api.KycDecisionRequest;
import com.payflow.kyc.api.KycProfileResponse;
import com.payflow.kyc.api.KycSubmissionRequest;
import com.payflow.kyc.config.KycLimitProperties;
import com.payflow.kyc.domain.KycProfile;
import com.payflow.kyc.domain.KycStatus;
import com.payflow.kyc.domain.KycTier;
import com.payflow.kyc.repository.KycProfileRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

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
    private static final String KYC_ALREADY_FINALIZED_CODE = "KYC_ALREADY_FINALIZED";
    private static final String KYC_ALREADY_FINALIZED_TITLE = "KYC Already Finalized";
    private static final String KYC_SELF_REVIEW_CODE = "KYC_SELF_REVIEW_FORBIDDEN";
    private static final String KYC_SELF_REVIEW_TITLE = "Self-Review Not Allowed";
    private static final String KYC_SELF_REVIEW_DETAIL = "Administrators cannot review their own KYC submission.";

    private final KycProfileRepository kycProfileRepository;
    private final UserRepository userRepository;
    private final KycLimitProperties kycLimitProperties;
    private final Clock clock;
    private final KycAuditClient auditClient;
    private final TransactionTemplate transactionTemplate;

    public KycService(
            KycProfileRepository kycProfileRepository,
            UserRepository userRepository,
            KycLimitProperties kycLimitProperties,
            Clock clock,
            KycAuditClient auditClient,
            PlatformTransactionManager transactionManager
    ) {
        this.kycProfileRepository = Objects.requireNonNull(kycProfileRepository, "kycProfileRepository must not be null");
        this.userRepository = Objects.requireNonNull(userRepository, "userRepository must not be null");
        this.kycLimitProperties = Objects.requireNonNull(kycLimitProperties, "kycLimitProperties must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.auditClient = Objects.requireNonNull(auditClient, "auditClient must not be null");
        this.transactionTemplate = new TransactionTemplate(
                Objects.requireNonNull(transactionManager, "transactionManager must not be null"));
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

    /**
     * Lists KYC profiles for Admin/Auditor review, optionally filtered by status,
     * returning masked {@code documentType} + {@code documentLast4} metadata only.
     */
    @Transactional(readOnly = true)
    public PagedResponse<AdminKycProfileResponse> listKycProfiles(KycStatus status, int page, int size) {
        int safePage = Math.max(0, page);
        int safeSize = Math.min(100, Math.max(1, size));
        Page<KycProfile> result = kycProfileRepository.findByOptionalStatus(
                status, PageRequest.of(safePage, safeSize));
        return PagedResponse.from(result.map(
                profile -> AdminKycProfileResponse.from(profile, kycLimitProperties.forTier(profile.getTier()))));
    }

    /**
     * Approves or rejects a {@link KycStatus#PENDING} KYC profile under a pessimistic row lock,
     * recording verifier identity and timestamp for compliance auditability.
     *
     * <p>Only {@code PENDING -> APPROVED} and {@code PENDING -> REJECTED} transitions are allowed.
     * Approval defaults to {@link KycTier#TIER_1} when {@code tier} is omitted and upgrades limits
     * accordingly; rejection requires a non-blank reason and preserves the existing tier.</p>
     */
    public AdminKycProfileResponse decideKyc(UUID adminUserId, UUID kycProfileId, KycDecisionRequest request) {
        Objects.requireNonNull(adminUserId, "adminUserId must not be null");
        Objects.requireNonNull(kycProfileId, "kycProfileId must not be null");
        Objects.requireNonNull(request, "request must not be null");

        KycDecisionOutcome outcome = Objects.requireNonNull(transactionTemplate.execute(status -> {
            KycProfile profile = kycProfileRepository.findByIdForUpdate(kycProfileId)
                    .orElseThrow(() -> new ResourceNotFoundException(
                            "KYC_PROFILE_NOT_FOUND",
                            "KYC profile was not found."));

            if (profile.getUser().getId().equals(adminUserId)) {
                throw new ForbiddenOperationException(
                        KYC_SELF_REVIEW_CODE,
                        KYC_SELF_REVIEW_TITLE,
                        KYC_SELF_REVIEW_DETAIL);
            }

            if (profile.getStatus() != KycStatus.PENDING) {
                throw new InvalidStateTransitionException(
                        KYC_ALREADY_FINALIZED_CODE,
                        KYC_ALREADY_FINALIZED_TITLE,
                        "Cannot transition KYC profile from " + profile.getStatus() + " to " + request.decision() + ".");
            }

            User verifier = userRepository.findById(adminUserId)
                    .orElseThrow(() -> new ResourceNotFoundException("USER_NOT_FOUND", "Admin user account was not found."));

            Instant now = clock.instant();
            if (request.decision() == KycStatus.APPROVED) {
                KycTier targetTier = request.tier() != null ? request.tier() : KycTier.TIER_1;
                profile.approve(targetTier, verifier, now);
            } else if (request.decision() == KycStatus.REJECTED) {
                profile.reject(request.rejectionReason(), verifier, now);
            } else {
                throw new IllegalArgumentException("Unsupported KYC decision: " + request.decision());
            }

            KycProfile saved = kycProfileRepository.saveAndFlush(profile);
            AdminKycProfileResponse response = AdminKycProfileResponse.from(
                    saved, kycLimitProperties.forTier(saved.getTier()));
            return new KycDecisionOutcome(saved.getId(), saved.getUser().getId(), saved.getStatus(), saved.getTier(), response);
        }));

        // Forward audit event strictly outside the DB transaction so no connection is held across HTTP I/O.
        Map<String, Object> auditMetadata = new LinkedHashMap<>();
        auditMetadata.put("subjectUserId", outcome.subjectUserId().toString());
        auditMetadata.put("fromStatus", KycStatus.PENDING.name());
        auditMetadata.put("toStatus", outcome.status().name());
        auditMetadata.put("tier", outcome.tier().name());
        auditMetadata.put("hasRejectionReason",
                request.rejectionReason() != null && !request.rejectionReason().isBlank());
        auditClient.record(
                adminUserId,
                "ROLE_ADMIN",
                "KYC_DECISION_RECORDED",
                "KYC_PROFILE",
                outcome.kycId(),
                auditMetadata
        );
        log.info("KYC decision recorded [kycId={}, userId={}, verifiedBy={}, fromStatus={}, toStatus={}, tier={}]",
                outcome.kycId(), outcome.subjectUserId(), adminUserId, KycStatus.PENDING,
                outcome.status(), outcome.tier());
        return outcome.response();
    }

    private record KycDecisionOutcome(
            UUID kycId,
            UUID subjectUserId,
            KycStatus status,
            KycTier tier,
            AdminKycProfileResponse response
    ) {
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
