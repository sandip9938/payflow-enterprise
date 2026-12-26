package com.payflow.kyc.api;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Validates cross-field rules on {@link KycDecisionRequest} so only legal decision payloads pass.
 */
@Documented
@Constraint(validatedBy = ValidKycDecisionValidator.class)
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface ValidKycDecision {

    String message() default "Invalid KYC decision request";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
