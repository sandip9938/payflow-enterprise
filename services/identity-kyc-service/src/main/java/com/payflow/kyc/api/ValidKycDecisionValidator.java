package com.payflow.kyc.api;

import com.payflow.kyc.domain.KycStatus;
import com.payflow.kyc.domain.KycTier;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;

/**
 * {@link ConstraintValidator} implementation for {@link ValidKycDecision}.
 *
 * <p>Enforces:
 * <ul>
 *   <li>Only {@link KycStatus#APPROVED} or {@link KycStatus#REJECTED} decisions are allowed.</li>
 *   <li>{@link KycStatus#REJECTED} requires a non-blank {@code rejectionReason} and forbids {@code tier}.</li>
 *   <li>{@link KycStatus#APPROVED} forbids a non-blank {@code rejectionReason} and disallows {@link KycTier#TIER_0}.</li>
 * </ul>
 * </p>
 */
public class ValidKycDecisionValidator implements ConstraintValidator<ValidKycDecision, KycDecisionRequest> {

    @Override
    public boolean isValid(KycDecisionRequest request, ConstraintValidatorContext context) {
        if (request == null || request.decision() == null) {
            return true;
        }

        boolean valid = true;
        context.disableDefaultConstraintViolation();

        if (request.decision() == KycStatus.PENDING) {
            addFieldError(context, "decision", "Decision must be APPROVED or REJECTED");
            return false;
        }

        boolean hasRejectionReason = request.rejectionReason() != null && !request.rejectionReason().isBlank();

        if (request.decision() == KycStatus.REJECTED) {
            if (!hasRejectionReason) {
                addFieldError(context, "rejectionReason",
                        "Rejection reason is required when rejecting a KYC submission");
                valid = false;
            }
            if (request.tier() != null) {
                addFieldError(context, "tier",
                        "Tier must not be specified when rejecting a KYC submission");
                valid = false;
            }
        } else if (request.decision() == KycStatus.APPROVED) {
            if (request.tier() == KycTier.TIER_0) {
                addFieldError(context, "tier", "Approval tier must be TIER_1 or TIER_2");
                valid = false;
            }
            if (hasRejectionReason) {
                addFieldError(context, "rejectionReason",
                        "Rejection reason must not be provided when approving a KYC submission");
                valid = false;
            }
        }

        return valid;
    }

    private static void addFieldError(ConstraintValidatorContext context, String field, String message) {
        context.buildConstraintViolationWithTemplate(message)
                .addPropertyNode(field)
                .addConstraintViolation();
    }
}
