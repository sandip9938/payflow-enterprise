package com.payflow.common.exception;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.payflow.common.web.CorrelationIdFilter;
import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Payload;
import jakarta.validation.Valid;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.math.BigDecimal;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.support.MissingServletRequestPartException;

@WebMvcTest(controllers = GlobalExceptionHandlerWebMvcTest.TestController.class)
@Import({
        GlobalExceptionHandlerWebMvcTest.TestSecurityConfig.class,
        GlobalExceptionHandlerWebMvcTest.TestController.class,
        GlobalExceptionHandler.class,
        CorrelationIdFilter.class
})
class GlobalExceptionHandlerWebMvcTest {

    @TestConfiguration
    static class TestSecurityConfig {
        @Bean
        SecurityFilterChain testFilterChain(HttpSecurity http) throws Exception {
            return http
                    .csrf(AbstractHttpConfigurer::disable)
                    .authorizeHttpRequests(auth -> auth.anyRequest().permitAll())
                    .build();
        }
    }

    private static final String CORRELATION_HEADER = CorrelationIdFilter.CORRELATION_ID_HEADER;

    @Autowired
    private MockMvc mockMvc;

    @Test
    void echoesProvidedCorrelationIdOnSuccessResponse() throws Exception {
        String providedId = "9f2a1d8c-4c31-4b88-90b5-1a2b3c4d5e6f";

        mockMvc.perform(get("/test-errors/ok").header(CORRELATION_HEADER, providedId))
                .andExpect(status().isOk())
                .andExpect(header().string(CORRELATION_HEADER, providedId))
                .andExpect(content().string("ok"));
    }

    @Test
    void generatesUuidCorrelationIdWhenHeaderMissing() throws Exception {
        MvcResult result = mockMvc.perform(get("/test-errors/ok"))
                .andExpect(status().isOk())
                .andExpect(header().exists(CORRELATION_HEADER))
                .andReturn();

        String generated = result.getResponse().getHeader(CORRELATION_HEADER);
        assertThat(UUID.fromString(generated)).isNotNull();
    }

    @Test
    void replacesUnsafeCorrelationIdWithGeneratedUuid() throws Exception {
        String unsafe = "bad\r\nX-Injected: evil";

        MvcResult result = mockMvc.perform(get("/test-errors/ok").header(CORRELATION_HEADER, unsafe))
                .andExpect(status().isOk())
                .andReturn();

        String echoed = result.getResponse().getHeader(CORRELATION_HEADER);
        assertThat(echoed).isNotEqualTo(unsafe);
        assertThat(UUID.fromString(echoed)).isNotNull();
    }

    @Test
    void validationErrorReturns400ProblemDetailWithoutLeakingRejectedValues() throws Exception {
        String correlationId = "corr-validation-400";

        mockMvc.perform(post("/test-errors/validate")
                        .header(CORRELATION_HEADER, correlationId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"amount": -50.00, "secretNote": "   "}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(CORRELATION_HEADER, correlationId))
                .andExpect(jsonPath("$.type").value("https://api.payflow.dev/errors/validation-failed"))
                .andExpect(jsonPath("$.title").value("Validation Failed"))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.instance").value("/test-errors/validate"))
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.correlationId").value(correlationId))
                .andExpect(jsonPath("$.timestamp").exists())
                .andExpect(jsonPath("$.fieldErrors.length()").value(2))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("amount"))
                .andExpect(jsonPath("$.fieldErrors[1].field").value("secretNote"))
                .andExpect(content().string(not(containsString("-50.00"))));
    }

    @Test
    void malformedJsonReturns400ProblemDetail() throws Exception {
        mockMvc.perform(post("/test-errors/validate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{invalid-json"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("MALFORMED_REQUEST"))
                .andExpect(jsonPath("$.correlationId").exists())
                .andExpect(jsonPath("$.timestamp").exists());
    }

    @Test
    void missingHeaderReturns400ProblemDetail() throws Exception {
        mockMvc.perform(get("/test-errors/require-header"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("MISSING_HEADER"))
                .andExpect(jsonPath("$.detail").value(containsString("Idempotency-Key")));
    }

    @Test
    void missingAndMismatchedQueryParamReturn400ProblemDetail() throws Exception {
        mockMvc.perform(get("/test-errors/param"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("MISSING_PARAMETER"));

        mockMvc.perform(get("/test-errors/param").param("count", "not-a-number"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("INVALID_PARAMETER"))
                .andExpect(content().string(not(containsString("not-a-number"))));
    }

    @Test
    void handlerMethodValidationReturns400ProblemDetail() throws Exception {
        mockMvc.perform(get("/test-errors/param").param("count", "0"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("count"));
    }

    @Test
    void constraintViolationReturns400ProblemDetail() throws Exception {
        mockMvc.perform(get("/test-errors/constraint-violation"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.correlationId").exists())
                .andExpect(jsonPath("$.timestamp").exists())
                .andExpect(jsonPath("$.fieldErrors.length()").value(1))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("secretNote"))
                .andExpect(jsonPath("$.fieldErrors[0].message").value("must not be blank"));
    }

    @Test
    void globalValidationErrorReturns400ProblemDetailWithObjectError() throws Exception {
        mockMvc.perform(post("/test-errors/global-validate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"start": 10, "end": 5}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.correlationId").exists())
                .andExpect(jsonPath("$.timestamp").exists())
                .andExpect(jsonPath("$.fieldErrors.length()").value(1))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("rangeRequest"))
                .andExpect(jsonPath("$.fieldErrors[0].message").value("start must be less than or equal to end"));
    }

    @Test
    void unsupportedMediaTypeReturns415ProblemDetail() throws Exception {
        mockMvc.perform(post("/test-errors/validate")
                        .contentType(MediaType.TEXT_PLAIN)
                        .content("plain text body"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("https://api.payflow.dev/errors/unsupported-media-type"))
                .andExpect(jsonPath("$.title").value("Unsupported Media Type"))
                .andExpect(jsonPath("$.status").value(415))
                .andExpect(jsonPath("$.errorCode").value("UNSUPPORTED_MEDIA_TYPE"))
                .andExpect(jsonPath("$.detail").value("The request content type is not supported."))
                .andExpect(jsonPath("$.correlationId").exists())
                .andExpect(jsonPath("$.timestamp").exists());
    }

    @Test
    void notAcceptableReturns406ProblemDetail() throws Exception {
        mockMvc.perform(get("/test-errors/json")
                        .accept(MediaType.APPLICATION_XML))
                .andExpect(status().isNotAcceptable())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("https://api.payflow.dev/errors/not-acceptable"))
                .andExpect(jsonPath("$.title").value("Not Acceptable"))
                .andExpect(jsonPath("$.status").value(406))
                .andExpect(jsonPath("$.errorCode").value("NOT_ACCEPTABLE"))
                .andExpect(jsonPath("$.detail").value("The requested response media type is not supported."))
                .andExpect(jsonPath("$.correlationId").exists())
                .andExpect(jsonPath("$.timestamp").exists());
    }

    @Test
    void missingRequestPartReturns400ProblemDetail() throws Exception {
        mockMvc.perform(get("/test-errors/missing-part"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("https://api.payflow.dev/errors/missing-request-part"))
                .andExpect(jsonPath("$.title").value("Missing Request Part"))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.errorCode").value("MISSING_REQUEST_PART"))
                .andExpect(jsonPath("$.detail").value(containsString("file")))
                .andExpect(jsonPath("$.correlationId").exists())
                .andExpect(jsonPath("$.timestamp").exists());
    }

    @Test
    void forbiddenOperationReturns403ProblemDetail() throws Exception {
        mockMvc.perform(get("/test-errors/forbidden"))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("https://api.payflow.dev/errors/forbidden-operation"))
                .andExpect(jsonPath("$.title").value("Forbidden"))
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.errorCode").value("FORBIDDEN_OPERATION"))
                .andExpect(jsonPath("$.correlationId").exists())
                .andExpect(jsonPath("$.timestamp").exists());
    }

    @Test
    void resourceNotFoundReturns404ProblemDetail() throws Exception {
        mockMvc.perform(get("/test-errors/not-found"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("https://api.payflow.dev/errors/resource-not-found"))
                .andExpect(jsonPath("$.title").value("Resource Not Found"))
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.errorCode").value("RESOURCE_NOT_FOUND"))
                .andExpect(jsonPath("$.detail").value("Account not found"))
                .andExpect(jsonPath("$.correlationId").exists())
                .andExpect(jsonPath("$.timestamp").exists());
    }

    @Test
    void unknownRouteReturns404ProblemDetail() throws Exception {
        mockMvc.perform(get("/test-errors/does-not-exist"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.errorCode").value("RESOURCE_NOT_FOUND"));
    }

    @Test
    void methodNotAllowedReturns405ProblemDetail() throws Exception {
        mockMvc.perform(delete("/test-errors/ok"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(405))
                .andExpect(jsonPath("$.errorCode").value("METHOD_NOT_ALLOWED"));
    }

    @Test
    void conflictReturns409ProblemDetail() throws Exception {
        mockMvc.perform(get("/test-errors/conflict"))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("https://api.payflow.dev/errors/idempotency-key-reused"))
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.errorCode").value("IDEMPOTENCY_KEY_REUSED"))
                .andExpect(jsonPath("$.correlationId").exists())
                .andExpect(jsonPath("$.timestamp").exists());
    }

    @Test
    void invalidStateTransitionReturns409ProblemDetail() throws Exception {
        mockMvc.perform(get("/test-errors/invalid-transition"))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("https://api.payflow.dev/errors/invalid-state-transition"))
                .andExpect(jsonPath("$.title").value("Invalid State Transition"))
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.errorCode").value("INVALID_STATE_TRANSITION"))
                .andExpect(jsonPath("$.detail").value("Cannot transition from FAILED to SUCCEEDED"));
    }

    @Test
    void optimisticLockConflictReturns409ProblemDetail() throws Exception {
        mockMvc.perform(get("/test-errors/optimistic-lock"))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.errorCode").value("CONCURRENT_MODIFICATION"));
    }

    @Test
    void businessRuleExceptionReturns422ProblemDetail() throws Exception {
        mockMvc.perform(get("/test-errors/business-rule"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("https://api.payflow.dev/errors/insufficient-funds"))
                .andExpect(jsonPath("$.title").value("Insufficient Funds"))
                .andExpect(jsonPath("$.status").value(422))
                .andExpect(jsonPath("$.errorCode").value("INSUFFICIENT_FUNDS"))
                .andExpect(jsonPath("$.detail").value("Account balance is insufficient to cover amount plus fee."))
                .andExpect(jsonPath("$.correlationId").exists())
                .andExpect(jsonPath("$.timestamp").exists());
    }

    @Test
    void unexpectedExceptionReturnsSafe500WithoutStackTraceOrInternalDetails() throws Exception {
        String correlationId = "corr-unexpected-500";

        mockMvc.perform(get("/test-errors/unexpected").header(CORRELATION_HEADER, correlationId))
                .andExpect(status().isInternalServerError())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(CORRELATION_HEADER, correlationId))
                .andExpect(jsonPath("$.type").value("https://api.payflow.dev/errors/internal-error"))
                .andExpect(jsonPath("$.title").value("Internal Server Error"))
                .andExpect(jsonPath("$.status").value(500))
                .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.correlationId").value(correlationId))
                .andExpect(jsonPath("$.timestamp").exists())
                .andExpect(jsonPath("$.detail").value("An unexpected error occurred. Please contact support with the correlation ID."))
                .andExpect(content().string(not(containsString("secret-db-password"))))
                .andExpect(content().string(not(containsString("IllegalStateException"))))
                .andExpect(content().string(not(containsString("at com.payflow"))));
    }

    @Target(ElementType.TYPE)
    @Retention(RetentionPolicy.RUNTIME)
    @Constraint(validatedBy = ValidRangeValidator.class)
    @interface ValidRange {
        String message() default "start must be less than or equal to end";

        Class<?>[] groups() default {};

        Class<? extends Payload>[] payload() default {};
    }

    static class ValidRangeValidator implements ConstraintValidator<ValidRange, RangeRequest> {
        @Override
        public boolean isValid(RangeRequest value, ConstraintValidatorContext context) {
            return value == null || value.start() <= value.end();
        }
    }

    @ValidRange
    record RangeRequest(int start, int end) {
    }

    record SampleRequest(
            @NotNull @DecimalMin("0.01") BigDecimal amount,
            @NotBlank String secretNote
    ) {
    }

    @RestController
    @RequestMapping("/test-errors")
    static class TestController {

        @GetMapping("/ok")
        String ok() {
            return "ok";
        }

        @GetMapping(value = "/json", produces = MediaType.APPLICATION_JSON_VALUE)
        SampleRequest json() {
            return new SampleRequest(new BigDecimal("10.00"), "ok");
        }

        @PostMapping("/validate")
        String validate(@Valid @RequestBody SampleRequest request) {
            return "valid";
        }

        @PostMapping("/global-validate")
        String globalValidate(@Valid @RequestBody RangeRequest request) {
            return "valid";
        }

        @GetMapping("/require-header")
        String requireHeader(@RequestHeader("Idempotency-Key") String key) {
            return key;
        }

        @GetMapping("/param")
        String param(@RequestParam @Min(1) int count) {
            return String.valueOf(count);
        }

        @GetMapping("/missing-part")
        String missingPart() throws MissingServletRequestPartException {
            throw new MissingServletRequestPartException("file");
        }

        @GetMapping("/constraint-violation")
        String constraintViolation() {
            SampleRequest invalid = new SampleRequest(new BigDecimal("10.00"), "   ");
            try (ValidatorFactory factory = Validation.buildDefaultValidatorFactory()) {
                Set<ConstraintViolation<SampleRequest>> violations = factory.getValidator().validate(invalid);
                throw new ConstraintViolationException("constraint failed", violations);
            }
        }

        @GetMapping("/forbidden")
        String forbidden() {
            throw new ForbiddenOperationException("Caller cannot access this account");
        }

        @GetMapping("/not-found")
        String notFound() {
            throw new ResourceNotFoundException("Account not found");
        }

        @GetMapping("/conflict")
        String conflict() {
            throw new ConflictException("IDEMPOTENCY_KEY_REUSED", "Idempotency key reused with different payload");
        }

        @GetMapping("/invalid-transition")
        String invalidTransition() {
            throw new InvalidStateTransitionException("FAILED", "SUCCEEDED");
        }

        @GetMapping("/optimistic-lock")
        String optimisticLock() {
            throw new OptimisticLockingFailureException("row version mismatch");
        }

        @GetMapping("/business-rule")
        String businessRule() {
            throw new BusinessRuleException(
                    "INSUFFICIENT_FUNDS",
                    "Insufficient Funds",
                    "Account balance is insufficient to cover amount plus fee.");
        }

        @GetMapping("/unexpected")
        String unexpected() {
            throw new IllegalStateException("Connection failed for jdbc://secret-db-password");
        }
    }
}
