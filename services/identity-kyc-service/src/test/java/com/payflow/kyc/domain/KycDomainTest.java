package com.payflow.kyc.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.payflow.identity.domain.User;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class KycDomainTest {

    @Test
    void newProfileDefaultsToTier0PendingAndRedactsLast4InToString() {
        User user = new User("alice@payflow.dev", "$2a$12$hash", "Alice Doe");
        KycProfile profile = new KycProfile(user, KycDocumentType.PASSPORT, "ab12");

        assertThat(profile.getUser()).isSameAs(user);
        assertThat(profile.getTier()).isEqualTo(KycTier.TIER_0);
        assertThat(profile.getStatus()).isEqualTo(KycStatus.PENDING);
        assertThat(profile.getDocumentType()).isEqualTo(KycDocumentType.PASSPORT);
        assertThat(profile.getDocumentLast4()).isEqualTo("AB12");
        assertThat(profile.getVerifiedBy()).isNull();
        assertThat(profile.getVerifiedAt()).isNull();
        assertThat(profile.getRejectionReason()).isNull();
        assertThat(profile.toString()).doesNotContain("AB12");
    }

    @Test
    void extractDocumentLast4NormalizesSeparatorsAndRejectsInvalidInputsWithoutEchoingValue() {
        assertThat(KycProfile.extractDocumentLast4("1234-5678-90ab")).isEqualTo("90AB");
        assertThat(KycProfile.extractDocumentLast4("  P 99 88 77  ")).isEqualTo("8877");
        assertThat(KycProfile.extractDocumentLast4("zx12")).isEqualTo("ZX12");

        String sensitiveInvalid = "999-!";
        assertThatThrownBy(() -> KycProfile.extractDocumentLast4(sensitiveInvalid))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageNotContaining(sensitiveInvalid);
        assertThatThrownBy(() -> KycProfile.extractDocumentLast4("12-3"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> KycProfile.extractDocumentLast4("   "))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> KycProfile.extractDocumentLast4(null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void constructorValidatesInputsAndUsesTransientEqualityContract() {
        User user = new User("alice@payflow.dev", "$2a$12$hash", "Alice Doe");

        assertThatThrownBy(() -> new KycProfile(null, KycDocumentType.PASSPORT, "1234"))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new KycProfile(user, null, "1234"))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new KycProfile(user, KycDocumentType.PASSPORT, "12345"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new KycProfile(user, KycDocumentType.PASSPORT, "12-4"))
                .isInstanceOf(IllegalArgumentException.class);

        KycProfile first = new KycProfile(user, KycDocumentType.NATIONAL_ID, "1234");
        KycProfile second = new KycProfile(user, KycDocumentType.NATIONAL_ID, "1234");

        assertThat(first).isEqualTo(first);
        assertThat(first).isNotEqualTo(second);
    }

    @Test
    void resubmitAllowsOnlyRejectedProfilesAndClearsPreviousDecisionMetadataAtomically() {
        User user = new User("alice@payflow.dev", "$2a$12$hash", "Alice Doe");
        User admin = new User("admin@payflow.dev", "$2a$12$hash", "Admin User");
        KycProfile pending = new KycProfile(user, KycDocumentType.NATIONAL_ID, "1111");

        assertThatThrownBy(() -> pending.resubmit(KycDocumentType.PASSPORT, "2222"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("REJECTED");

        ReflectionTestUtils.setField(pending, "status", KycStatus.REJECTED);
        ReflectionTestUtils.setField(pending, "verifiedBy", admin);
        ReflectionTestUtils.setField(pending, "verifiedAt", Instant.parse("2026-12-26T10:00:00Z"));
        ReflectionTestUtils.setField(pending, "rejectionReason", "Blurry document");

        // Invalid arguments must leave rejected state intact
        assertThatThrownBy(() -> pending.resubmit(KycDocumentType.PASSPORT, "BAD"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(pending.getStatus()).isEqualTo(KycStatus.REJECTED);
        assertThat(pending.getRejectionReason()).isEqualTo("Blurry document");

        pending.resubmit(KycDocumentType.DRIVERS_LICENSE, "9z8y");
        assertThat(pending.getStatus()).isEqualTo(KycStatus.PENDING);
        assertThat(pending.getTier()).isEqualTo(KycTier.TIER_0);
        assertThat(pending.getDocumentType()).isEqualTo(KycDocumentType.DRIVERS_LICENSE);
        assertThat(pending.getDocumentLast4()).isEqualTo("9Z8Y");
        assertThat(pending.getVerifiedBy()).isNull();
        assertThat(pending.getVerifiedAt()).isNull();
        assertThat(pending.getRejectionReason()).isNull();
    }

    @Test
    void approveTransitionsPendingToApprovedWithVerifiedTierAndMetadata() {
        User user = new User("alice@payflow.dev", "$2a$12$hash", "Alice Doe");
        User admin = new User("admin@payflow.dev", "$2a$12$hash", "Admin User");
        Instant now = Instant.parse("2026-12-26T12:00:00Z");
        KycProfile profile = new KycProfile(user, KycDocumentType.PASSPORT, "1234");

        // Invalid approval inputs leave state intact
        assertThatThrownBy(() -> profile.approve(KycTier.TIER_0, admin, now))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("TIER_1");
        assertThatThrownBy(() -> profile.approve(null, admin, now))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> profile.approve(KycTier.TIER_1, null, now))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> profile.approve(KycTier.TIER_1, admin, null))
                .isInstanceOf(NullPointerException.class);
        assertThat(profile.getStatus()).isEqualTo(KycStatus.PENDING);
        assertThat(profile.getTier()).isEqualTo(KycTier.TIER_0);

        profile.approve(KycTier.TIER_2, admin, now);
        assertThat(profile.getStatus()).isEqualTo(KycStatus.APPROVED);
        assertThat(profile.getTier()).isEqualTo(KycTier.TIER_2);
        assertThat(profile.getVerifiedBy()).isSameAs(admin);
        assertThat(profile.getVerifiedAt()).isEqualTo(now);
        assertThat(profile.getRejectionReason()).isNull();

        // Finalized APPROVED profile cannot be approved or rejected again
        assertThatThrownBy(() -> profile.approve(KycTier.TIER_1, admin, now))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("PENDING");
        assertThatThrownBy(() -> profile.reject("Late rejection", admin, now))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("PENDING");
    }

    @Test
    void rejectTransitionsPendingToRejectedWithTrimmedReasonAndPreservesTier() {
        User user = new User("alice@payflow.dev", "$2a$12$hash", "Alice Doe");
        User admin = new User("admin@payflow.dev", "$2a$12$hash", "Admin User");
        Instant now = Instant.parse("2026-12-26T12:00:00Z");
        KycProfile profile = new KycProfile(user, KycDocumentType.NATIONAL_ID, "5678");

        assertThatThrownBy(() -> profile.reject(null, admin, now))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> profile.reject("   ", admin, now))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> profile.reject("x".repeat(501), admin, now))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> profile.reject("Expired document", null, now))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> profile.reject("Expired document", admin, null))
                .isInstanceOf(NullPointerException.class);
        assertThat(profile.getStatus()).isEqualTo(KycStatus.PENDING);

        profile.reject("  Document expired  ", admin, now);
        assertThat(profile.getStatus()).isEqualTo(KycStatus.REJECTED);
        assertThat(profile.getTier()).isEqualTo(KycTier.TIER_0);
        assertThat(profile.getVerifiedBy()).isSameAs(admin);
        assertThat(profile.getVerifiedAt()).isEqualTo(now);
        assertThat(profile.getRejectionReason()).isEqualTo("Document expired");

        // Finalized REJECTED profile cannot be re-decided directly
        assertThatThrownBy(() -> profile.reject("Another reason", admin, now))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("PENDING");
        assertThatThrownBy(() -> profile.approve(KycTier.TIER_1, admin, now))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("PENDING");
    }
}
