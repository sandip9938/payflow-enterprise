package com.payflow.kyc.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.payflow.common.exception.ConflictException;
import com.payflow.common.exception.ForbiddenOperationException;
import com.payflow.common.exception.InvalidStateTransitionException;
import com.payflow.common.exception.ResourceNotFoundException;
import com.payflow.identity.domain.User;
import com.payflow.identity.repository.UserRepository;
import com.payflow.kyc.api.AdminKycProfileResponse;
import com.payflow.kyc.api.KycDecisionRequest;
import com.payflow.kyc.api.KycProfileResponse;
import com.payflow.kyc.api.KycSubmissionRequest;
import com.payflow.kyc.config.KycLimitProperties;
import com.payflow.kyc.config.KycLimitProperties.TierLimit;
import com.payflow.kyc.domain.KycDocumentType;
import com.payflow.kyc.domain.KycProfile;
import com.payflow.kyc.domain.KycStatus;
import com.payflow.kyc.domain.KycTier;
import com.payflow.kyc.repository.KycProfileRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

@ExtendWith(MockitoExtension.class)
class KycServiceTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-26T15:00:00Z");
    private static final Clock FIXED_CLOCK = Clock.fixed(FIXED_NOW, ZoneOffset.UTC);

    private static final KycLimitProperties LIMITS = new KycLimitProperties(
            new TierLimit(new BigDecimal("1000"), new BigDecimal("2000"), new BigDecimal("5000")),
            new TierLimit(new BigDecimal("25000"), new BigDecimal("100000"), new BigDecimal("100000")),
            new TierLimit(new BigDecimal("200000"), new BigDecimal("1000000"), new BigDecimal("500000"))
    );

    @Mock
    private KycProfileRepository kycProfileRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private KycAuditClient auditClient;

    private KycService kycService;

    @BeforeEach
    void setUp() {
        kycService = new KycService(
                kycProfileRepository, userRepository, LIMITS, FIXED_CLOCK, auditClient, new NoOpTransactionManager());
    }

    @Test
    void submitKycCreatesPendingTier0ProfileWithOnlyLast4Chars() {
        UUID userId = UUID.randomUUID();
        User user = userWithId(userId, "alice@payflow.dev");
        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
        when(kycProfileRepository.findByUserIdForUpdate(userId)).thenReturn(Optional.empty());
        when(kycProfileRepository.saveAndFlush(any(KycProfile.class))).thenAnswer(inv -> {
            KycProfile p = inv.getArgument(0);
            ReflectionTestUtils.setField(p, "id", UUID.randomUUID());
            return p;
        });

        KycProfileResponse response = kycService.submitKyc(
                userId,
                new KycSubmissionRequest(KycDocumentType.NATIONAL_ID, "1234-5678-90ab")
        );

        ArgumentCaptor<KycProfile> captor = ArgumentCaptor.forClass(KycProfile.class);
        verify(kycProfileRepository).saveAndFlush(captor.capture());
        assertThat(captor.getValue().getDocumentLast4()).isEqualTo("90AB");
        assertThat(captor.getValue().getTier()).isEqualTo(KycTier.TIER_0);
        assertThat(captor.getValue().getStatus()).isEqualTo(KycStatus.PENDING);

        assertThat(response.userId()).isEqualTo(userId);
        assertThat(response.tier()).isEqualTo(KycTier.TIER_0);
        assertThat(response.status()).isEqualTo(KycStatus.PENDING);
        assertThat(response.documentType()).isEqualTo(KycDocumentType.NATIONAL_ID);
        assertThat(response.documentLast4()).isEqualTo("90AB");
        assertThat(response.limits().maxSingleTransaction()).isEqualByComparingTo("1000.0000");
    }

    @Test
    void submitKycThrows409WhenPendingOrApprovedProfileExists() {
        UUID userId = UUID.randomUUID();
        User user = userWithId(userId, "alice@payflow.dev");
        KycProfile pending = new KycProfile(user, KycDocumentType.PASSPORT, "1234");
        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
        when(kycProfileRepository.findByUserIdForUpdate(userId)).thenReturn(Optional.of(pending));

        assertThatThrownBy(() -> kycService.submitKyc(
                userId,
                new KycSubmissionRequest(KycDocumentType.TAX_ID, "ABCDE1234F")))
                .isInstanceOf(ConflictException.class)
                .extracting("errorCode")
                .isEqualTo("KYC_SUBMISSION_PENDING");

        ReflectionTestUtils.setField(pending, "status", KycStatus.APPROVED);
        ReflectionTestUtils.setField(pending, "tier", KycTier.TIER_1);
        assertThatThrownBy(() -> kycService.submitKyc(
                userId,
                new KycSubmissionRequest(KycDocumentType.TAX_ID, "ABCDE1234F")))
                .isInstanceOf(ConflictException.class)
                .extracting("errorCode")
                .isEqualTo("KYC_ALREADY_APPROVED");
    }

    @Test
    void submitKycResubmitsRejectedProfileAndClearsDecisionMetadata() {
        UUID userId = UUID.randomUUID();
        User user = userWithId(userId, "alice@payflow.dev");
        User admin = userWithId(UUID.randomUUID(), "admin@payflow.dev");
        KycProfile rejected = new KycProfile(user, KycDocumentType.PASSPORT, "1111");
        ReflectionTestUtils.setField(rejected, "id", UUID.randomUUID());
        ReflectionTestUtils.setField(rejected, "status", KycStatus.REJECTED);
        ReflectionTestUtils.setField(rejected, "verifiedBy", admin);
        ReflectionTestUtils.setField(rejected, "verifiedAt", Instant.parse("2026-12-26T10:00:00Z"));
        ReflectionTestUtils.setField(rejected, "rejectionReason", "Unreadable photo");

        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
        when(kycProfileRepository.findByUserIdForUpdate(userId)).thenReturn(Optional.of(rejected));
        when(kycProfileRepository.saveAndFlush(rejected)).thenReturn(rejected);

        KycProfileResponse response = kycService.submitKyc(
                userId,
                new KycSubmissionRequest(KycDocumentType.DRIVERS_LICENSE, "DL-9988-7766")
        );

        assertThat(response.status()).isEqualTo(KycStatus.PENDING);
        assertThat(response.documentType()).isEqualTo(KycDocumentType.DRIVERS_LICENSE);
        assertThat(response.documentLast4()).isEqualTo("7766");
        assertThat(response.rejectionReason()).isNull();
        assertThat(response.verifiedAt()).isNull();
    }

    @Test
    void submitKycTranslatesUniqueConstraintRaceToConflictAndRethrowsOtherErrors() {
        UUID userId = UUID.randomUUID();
        User user = userWithId(userId, "alice@payflow.dev");
        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
        when(kycProfileRepository.findByUserIdForUpdate(userId)).thenReturn(Optional.empty());
        when(kycProfileRepository.saveAndFlush(any(KycProfile.class)))
                .thenThrow(new DataIntegrityViolationException("duplicate key violates uk_kyc_profiles_user_id"));

        assertThatThrownBy(() -> kycService.submitKyc(
                userId,
                new KycSubmissionRequest(KycDocumentType.PASSPORT, "A1234567")))
                .isInstanceOf(ConflictException.class)
                .extracting("errorCode")
                .isEqualTo("KYC_SUBMISSION_PENDING");

        when(kycProfileRepository.saveAndFlush(any(KycProfile.class)))
                .thenThrow(new DataIntegrityViolationException("other constraint failure"));

        assertThatThrownBy(() -> kycService.submitKyc(
                userId,
                new KycSubmissionRequest(KycDocumentType.PASSPORT, "A1234567")))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void getMyKycDefaultsUnverifiedUserToTier0AndRejectsMissingUser() {
        UUID userId = UUID.randomUUID();
        when(kycProfileRepository.findByUserId(userId)).thenReturn(Optional.empty());
        when(userRepository.existsById(userId)).thenReturn(true);

        KycProfileResponse response = kycService.getMyKyc(userId);
        assertThat(response.id()).isNull();
        assertThat(response.userId()).isEqualTo(userId);
        assertThat(response.tier()).isEqualTo(KycTier.TIER_0);
        assertThat(response.status()).isNull();
        assertThat(response.limits().maxDailyTransfer()).isEqualByComparingTo("2000.0000");

        when(userRepository.existsById(userId)).thenReturn(false);
        assertThatThrownBy(() -> kycService.getMyKyc(userId))
                .isInstanceOf(ResourceNotFoundException.class)
                .extracting("errorCode")
                .isEqualTo("USER_NOT_FOUND");
    }

    @Test
    void decideKycApprovesPendingWithDefaultTier1AndExplicitTier2() {
        UUID userId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        UUID kycId = UUID.randomUUID();
        User user = userWithId(userId, "alice@payflow.dev");
        User admin = userWithId(adminId, "admin@payflow.dev");
        KycProfile pending = new KycProfile(user, KycDocumentType.PASSPORT, "4321");
        ReflectionTestUtils.setField(pending, "id", kycId);

        when(kycProfileRepository.findByIdForUpdate(kycId)).thenReturn(Optional.of(pending));
        when(userRepository.findById(adminId)).thenReturn(Optional.of(admin));
        when(kycProfileRepository.saveAndFlush(pending)).thenReturn(pending);

        AdminKycProfileResponse response = kycService.decideKyc(
                adminId, kycId, new KycDecisionRequest(KycStatus.APPROVED, null, null));

        assertThat(response.id()).isEqualTo(kycId);
        assertThat(response.status()).isEqualTo(KycStatus.APPROVED);
        assertThat(response.tier()).isEqualTo(KycTier.TIER_1);
        assertThat(response.verifiedBy()).isEqualTo(adminId);
        assertThat(response.verifiedAt()).isEqualTo(FIXED_NOW);
        assertThat(response.rejectionReason()).isNull();
        assertThat(response.limits().maxSingleTransaction()).isEqualByComparingTo("25000.0000");
        verify(auditClient).record(
                eq(adminId), eq("ROLE_ADMIN"), eq("KYC_DECISION_RECORDED"), eq("KYC_PROFILE"), eq(kycId), anyMap());

        // Second pending profile explicitly upgraded to TIER_2
        KycProfile secondPending = new KycProfile(user, KycDocumentType.TAX_ID, "9999");
        UUID secondKycId = UUID.randomUUID();
        ReflectionTestUtils.setField(secondPending, "id", secondKycId);
        when(kycProfileRepository.findByIdForUpdate(secondKycId)).thenReturn(Optional.of(secondPending));
        when(kycProfileRepository.saveAndFlush(secondPending)).thenReturn(secondPending);

        AdminKycProfileResponse tier2Response = kycService.decideKyc(
                adminId, secondKycId, new KycDecisionRequest(KycStatus.APPROVED, KycTier.TIER_2, null));

        assertThat(tier2Response.tier()).isEqualTo(KycTier.TIER_2);
        assertThat(tier2Response.limits().maxSingleTransaction()).isEqualByComparingTo("200000.0000");
    }

    @Test
    void decideKycRejectsPendingWithReasonAndPreservesTier0() {
        UUID userId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        UUID kycId = UUID.randomUUID();
        User user = userWithId(userId, "alice@payflow.dev");
        User admin = userWithId(adminId, "admin@payflow.dev");
        KycProfile pending = new KycProfile(user, KycDocumentType.NATIONAL_ID, "1122");
        ReflectionTestUtils.setField(pending, "id", kycId);

        when(kycProfileRepository.findByIdForUpdate(kycId)).thenReturn(Optional.of(pending));
        when(userRepository.findById(adminId)).thenReturn(Optional.of(admin));
        when(kycProfileRepository.saveAndFlush(pending)).thenReturn(pending);

        AdminKycProfileResponse response = kycService.decideKyc(
                adminId, kycId, new KycDecisionRequest(KycStatus.REJECTED, null, "  ID blurry  "));

        assertThat(response.status()).isEqualTo(KycStatus.REJECTED);
        assertThat(response.tier()).isEqualTo(KycTier.TIER_0);
        assertThat(response.verifiedBy()).isEqualTo(adminId);
        assertThat(response.verifiedAt()).isEqualTo(FIXED_NOW);
        assertThat(response.rejectionReason()).isEqualTo("ID blurry");
        assertThat(response.limits().maxSingleTransaction()).isEqualByComparingTo("1000.0000");
        verify(auditClient).record(
                eq(adminId), eq("ROLE_ADMIN"), eq("KYC_DECISION_RECORDED"), eq("KYC_PROFILE"), eq(kycId), anyMap());
    }

    @Test
    void decideKycRejectsMissingProfileSelfReviewAndFinalizedStates() {
        UUID userId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        UUID kycId = UUID.randomUUID();
        KycDecisionRequest approve = new KycDecisionRequest(KycStatus.APPROVED, KycTier.TIER_1, null);

        when(kycProfileRepository.findByIdForUpdate(kycId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> kycService.decideKyc(adminId, kycId, approve))
                .isInstanceOf(ResourceNotFoundException.class)
                .extracting("errorCode")
                .isEqualTo("KYC_PROFILE_NOT_FOUND");

        User owner = userWithId(userId, "owner@payflow.dev");
        KycProfile ownProfile = new KycProfile(owner, KycDocumentType.PASSPORT, "1234");
        ReflectionTestUtils.setField(ownProfile, "id", kycId);
        when(kycProfileRepository.findByIdForUpdate(kycId)).thenReturn(Optional.of(ownProfile));
        assertThatThrownBy(() -> kycService.decideKyc(userId, kycId, approve))
                .isInstanceOf(ForbiddenOperationException.class)
                .extracting("errorCode")
                .isEqualTo("KYC_SELF_REVIEW_FORBIDDEN");

        ReflectionTestUtils.setField(ownProfile, "status", KycStatus.APPROVED);
        assertThatThrownBy(() -> kycService.decideKyc(adminId, kycId, approve))
                .isInstanceOf(InvalidStateTransitionException.class)
                .extracting("errorCode")
                .isEqualTo("KYC_ALREADY_FINALIZED");

        ReflectionTestUtils.setField(ownProfile, "status", KycStatus.REJECTED);
        assertThatThrownBy(() -> kycService.decideKyc(adminId, kycId, approve))
                .isInstanceOf(InvalidStateTransitionException.class)
                .extracting("errorCode")
                .isEqualTo("KYC_ALREADY_FINALIZED");

        ReflectionTestUtils.setField(ownProfile, "status", KycStatus.PENDING);
        when(userRepository.findById(adminId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> kycService.decideKyc(adminId, kycId, approve))
                .isInstanceOf(ResourceNotFoundException.class)
                .extracting("errorCode")
                .isEqualTo("USER_NOT_FOUND");
    }

    private static User userWithId(UUID id, String email) {
        User user = new User(email, "$2a$12$hash", "Test User");
        ReflectionTestUtils.setField(user, "id", id);
        return user;
    }

    private static final class NoOpTransactionManager implements PlatformTransactionManager {
        @Override
        public TransactionStatus getTransaction(TransactionDefinition definition) {
            return new SimpleTransactionStatus();
        }

        @Override
        public void commit(TransactionStatus status) {
        }

        @Override
        public void rollback(TransactionStatus status) {
        }
    }
}
