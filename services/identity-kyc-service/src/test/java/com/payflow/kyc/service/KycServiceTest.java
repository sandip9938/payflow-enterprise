package com.payflow.kyc.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.payflow.common.exception.ConflictException;
import com.payflow.common.exception.ResourceNotFoundException;
import com.payflow.identity.domain.User;
import com.payflow.identity.repository.UserRepository;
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
import java.time.Instant;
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

@ExtendWith(MockitoExtension.class)
class KycServiceTest {

    private static final KycLimitProperties LIMITS = new KycLimitProperties(
            new TierLimit(new BigDecimal("1000"), new BigDecimal("2000"), new BigDecimal("5000")),
            new TierLimit(new BigDecimal("25000"), new BigDecimal("100000"), new BigDecimal("100000")),
            new TierLimit(new BigDecimal("200000"), new BigDecimal("1000000"), new BigDecimal("500000"))
    );

    @Mock
    private KycProfileRepository kycProfileRepository;

    @Mock
    private UserRepository userRepository;

    private KycService kycService;

    @BeforeEach
    void setUp() {
        kycService = new KycService(kycProfileRepository, userRepository, LIMITS);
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

    private static User userWithId(UUID id, String email) {
        User user = new User(email, "$2a$12$hash", "Test User");
        ReflectionTestUtils.setField(user, "id", id);
        return user;
    }
}
