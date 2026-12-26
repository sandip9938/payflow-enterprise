package com.payflow.kyc.api;

import com.payflow.kyc.domain.KycDocumentType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/**
 * Request payload for submitting a KYC verification request.
 * Only {@code documentType} and the last 4 alphanumeric characters of {@code documentNumber}
 * are ever persisted; the raw document number is redacted from {@link #toString()}.
 */
public record KycSubmissionRequest(
        @NotNull(message = "Document type is required")
        KycDocumentType documentType,

        @NotBlank(message = "Document number is required")
        @ValidDocumentNumber
        String documentNumber
) {

    @Override
    public String toString() {
        return "KycSubmissionRequest[documentType=" + documentType
                + ", documentNumber=***REDACTED***]";
    }
}
