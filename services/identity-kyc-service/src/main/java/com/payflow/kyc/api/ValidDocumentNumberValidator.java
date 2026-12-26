package com.payflow.kyc.api;

import com.payflow.kyc.domain.KycProfile;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import java.util.regex.Pattern;

/**
 * {@link ConstraintValidator} implementation for {@link ValidDocumentNumber}.
 */
public class ValidDocumentNumberValidator implements ConstraintValidator<ValidDocumentNumber, String> {

    private static final int MIN_RAW_LENGTH = 4;
    private static final int MAX_RAW_LENGTH = 32;
    private static final Pattern ALLOWED_CHARS = Pattern.compile("^[A-Za-z0-9 -]+$");
    private static final Pattern SEPARATORS = Pattern.compile("[ -]+");

    @Override
    public boolean isValid(String value, ConstraintValidatorContext context) {
        if (value == null || value.isBlank()) {
            return true;
        }
        String trimmed = value.trim();
        if (trimmed.length() < MIN_RAW_LENGTH || trimmed.length() > MAX_RAW_LENGTH) {
            return false;
        }
        if (!ALLOWED_CHARS.matcher(trimmed).matches()) {
            return false;
        }
        String compact = SEPARATORS.matcher(trimmed).replaceAll("");
        return compact.length() >= KycProfile.DOCUMENT_LAST4_LENGTH;
    }
}
