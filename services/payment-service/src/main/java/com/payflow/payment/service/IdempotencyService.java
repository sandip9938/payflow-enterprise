package com.payflow.payment.service;

import com.payflow.common.exception.ConflictException;
import com.payflow.common.exception.ResourceNotFoundException;
import com.payflow.payment.domain.IdempotencyKey;
import com.payflow.payment.domain.IdempotencyStatus;
import com.payflow.payment.repository.IdempotencyKeyRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * PostgreSQL-backed idempotency coordinator for money-moving endpoints.
 *
 * <p>Uses explicit {@link TransactionDefinition#PROPAGATION_REQUIRES_NEW} transactions for initial
 * slot acquisition and post-collision recovery reads so a duplicate-key violation on
 * {@code uk_idempotency_actor_key} never poisons an outer transaction.</p>
 */
@Service
public class IdempotencyService {

    public static final String IDEMPOTENCY_KEY_HEADER = "Idempotency-Key";
    public static final int MIN_KEY_LENGTH = 8;
    public static final int MAX_KEY_LENGTH = IdempotencyKey.MAX_KEY_LENGTH;

    private static final Logger log = LoggerFactory.getLogger(IdempotencyService.class);
    private static final Pattern VALID_KEY_PATTERN = Pattern.compile("^[A-Za-z0-9._:-]{8,128}$");
    private static final Pattern SHA256_HEX_PATTERN = Pattern.compile("^[0-9a-f]{64}$");
    private static final String ACTOR_KEY_UNIQUE_CONSTRAINT = "uk_idempotency_actor_key";

    private final IdempotencyKeyRepository idempotencyKeyRepository;
    private final IdempotencyProperties properties;
    private final Clock clock;
    private final TransactionTemplate requiresNewWriteTemplate;
    private final TransactionTemplate requiresNewReadTemplate;

    public IdempotencyService(
            IdempotencyKeyRepository idempotencyKeyRepository,
            IdempotencyProperties properties,
            Clock clock,
            PlatformTransactionManager transactionManager
    ) {
        this.idempotencyKeyRepository = Objects.requireNonNull(
                idempotencyKeyRepository, "idempotencyKeyRepository must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        Objects.requireNonNull(transactionManager, "transactionManager must not be null");

        this.requiresNewWriteTemplate = new TransactionTemplate(transactionManager);
        this.requiresNewWriteTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        this.requiresNewReadTemplate = new TransactionTemplate(transactionManager);
        this.requiresNewReadTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.requiresNewReadTemplate.setReadOnly(true);
    }

    /**
     * Validates an incoming {@code Idempotency-Key} header value (8–128 chars, safe ASCII token).
     *
     * @throws InvalidIdempotencyKeyException ({@code 400 Bad Request}) if missing, blank, or invalid
     */
    public String validateKey(String rawKey) {
        if (rawKey == null || rawKey.isBlank()) {
            throw new InvalidIdempotencyKeyException(
                    "Header 'Idempotency-Key' is required and must be between "
                            + MIN_KEY_LENGTH + " and " + MAX_KEY_LENGTH + " characters.");
        }
        String trimmed = rawKey.trim();
        if (trimmed.length() < MIN_KEY_LENGTH || trimmed.length() > MAX_KEY_LENGTH) {
            throw new InvalidIdempotencyKeyException(
                    "Header 'Idempotency-Key' must be between "
                            + MIN_KEY_LENGTH + " and " + MAX_KEY_LENGTH + " characters.");
        }
        if (!VALID_KEY_PATTERN.matcher(trimmed).matches()) {
            throw new InvalidIdempotencyKeyException(
                    "Header 'Idempotency-Key' contains invalid characters. "
                            + "Only letters, digits, '.', '_', ':', and '-' are allowed.");
        }
        return trimmed;
    }

    /**
     * Atomically reserves a new {@code IN_PROGRESS} slot or resolves an existing record:
     * <ul>
     *   <li>Expired existing record -&gt; throws {@code 409 IDEMPOTENCY_KEY_EXPIRED}</li>
     *   <li>Matching hash + endpoint and {@code COMPLETED} -&gt; returns {@link IdempotencyAcquireResult.Replay}</li>
     *   <li>Matching hash + endpoint and {@code FAILED} with cached response -> returns {@link IdempotencyAcquireResult.Replay}</li>
     *   <li>Different hash or endpoint -> throws {@code 409 IDEMPOTENCY_KEY_REUSED}</li>
     *   <li>Concurrent {@code IN_PROGRESS} -> throws {@code 409 IDEMPOTENCY_KEY_IN_PROGRESS}</li>
     *   <li>{@code FAILED} without cached response -> throws {@code 409 IDEMPOTENCY_KEY_FAILED}</li>
     * </ul>
     */
    public IdempotencyAcquireResult acquire(
            UUID actorId,
            String rawKey,
            String endpoint,
            String requestHash
    ) {
        Objects.requireNonNull(actorId, "actorId must not be null");
        String validatedKey = validateKey(rawKey);
        String normalizedEndpoint = requireEndpoint(endpoint);
        String normalizedHash = requireSha256Hex(requestHash);
        Instant expiresAt = clock.instant().plus(properties.ttl());

        try {
            IdempotencyKey created = Objects.requireNonNull(requiresNewWriteTemplate.execute(status -> {
                IdempotencyKey entity = new IdempotencyKey(
                        actorId, validatedKey, normalizedHash, normalizedEndpoint, expiresAt);
                return idempotencyKeyRepository.saveAndFlush(entity);
            }));
            log.debug("Acquired idempotency slot [recordId={}, actorId={}, endpoint={}]",
                    created.getId(), actorId, normalizedEndpoint);
            return new IdempotencyAcquireResult.Acquired(created.getId(), normalizedHash);
        } catch (DataIntegrityViolationException ex) {
            if (!isActorKeyUniqueViolation(ex)) {
                throw ex;
            }
            IdempotencyKey existing = Objects.requireNonNull(requiresNewReadTemplate.execute(status ->
                            idempotencyKeyRepository.findByActorIdAndIdempotencyKey(actorId, validatedKey)))
                    .orElseThrow(() -> ex);
            return resolveCollision(existing, normalizedEndpoint, normalizedHash);
        }
    }

    /**
     * Marks an acquired slot {@code COMPLETED} with its replayable HTTP status and JSON body.
     * Joins the caller's active transaction so payment state and cached response commit atomically.
     */
    @Transactional
    public void markCompleted(UUID recordId, int responseStatus, String responseBody) {
        Objects.requireNonNull(recordId, "recordId must not be null");
        IdempotencyKey record = idempotencyKeyRepository.findById(recordId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "IDEMPOTENCY_KEY_NOT_FOUND",
                        "Idempotency record " + recordId + " was not found."
                ));
        record.markCompleted(responseStatus, responseBody);
        idempotencyKeyRepository.saveAndFlush(record);
        log.debug("Completed idempotency slot [recordId={}, responseStatus={}]", recordId, responseStatus);
    }

    /**
     * Marks an acquired slot {@code FAILED} in a separate transaction so failure state persists
     * even when the caller's business transaction rolls back.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markFailed(UUID recordId, Integer responseStatus, String responseBody) {
        Objects.requireNonNull(recordId, "recordId must not be null");
        IdempotencyKey record = idempotencyKeyRepository.findById(recordId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "IDEMPOTENCY_KEY_NOT_FOUND",
                        "Idempotency record " + recordId + " was not found."
                ));
        record.markFailed(responseStatus, responseBody);
        idempotencyKeyRepository.saveAndFlush(record);
        log.debug("Marked idempotency slot failed [recordId={}, responseStatus={}]", recordId, responseStatus);
    }

    /**
     * Bulk-deletes expired idempotency records older than the current clock instant.
     */
    @Transactional
    public int purgeExpired() {
        return idempotencyKeyRepository.deleteByExpiresAtBefore(clock.instant());
    }

    private IdempotencyAcquireResult resolveCollision(
            IdempotencyKey existing,
            String endpoint,
            String requestHash
    ) {
        if (existing.isExpired(clock.instant())) {
            log.warn("Rejected expired idempotency key [recordId={}, actorId={}, endpoint={}]",
                    existing.getId(), existing.getActorId(), endpoint);
            throw new ConflictException(
                    "IDEMPOTENCY_KEY_EXPIRED",
                    "Idempotency Key Expired",
                    "This Idempotency-Key has expired. Please retry with a new Idempotency-Key."
            );
        }

        if (!existing.matchesRequestHash(requestHash) || !existing.getEndpoint().equals(endpoint)) {
            log.warn("Rejected reused idempotency key with mismatched request [recordId={}, actorId={}, endpoint={}]",
                    existing.getId(), existing.getActorId(), endpoint);
            throw new ConflictException(
                    "IDEMPOTENCY_KEY_REUSED",
                    "Idempotency Key Reused",
                    "The Idempotency-Key was already used with a different request payload."
            );
        }

        if (existing.getStatus() == IdempotencyStatus.COMPLETED) {
            return new IdempotencyAcquireResult.Replay(existing.getResponseStatus(), existing.getResponseBody());
        }
        if (existing.getStatus() == IdempotencyStatus.FAILED && existing.getResponseStatus() != null) {
            return new IdempotencyAcquireResult.Replay(existing.getResponseStatus(), existing.getResponseBody());
        }
        if (existing.getStatus() == IdempotencyStatus.FAILED) {
            throw new ConflictException(
                    "IDEMPOTENCY_KEY_FAILED",
                    "Previous Request Failed",
                    "A previous request with this Idempotency-Key failed. Please retry with a new Idempotency-Key."
            );
        }
        throw new ConflictException(
                "IDEMPOTENCY_KEY_IN_PROGRESS",
                "Request In Progress",
                "A request with this Idempotency-Key is currently being processed. Please retry shortly."
        );
    }

    private static String requireEndpoint(String endpoint) {
        if (endpoint == null || endpoint.isBlank()) {
            throw new IllegalArgumentException("endpoint must not be blank");
        }
        String trimmed = endpoint.trim();
        if (trimmed.length() > IdempotencyKey.MAX_ENDPOINT_LENGTH) {
            throw new IllegalArgumentException(
                    "endpoint must not exceed " + IdempotencyKey.MAX_ENDPOINT_LENGTH + " characters");
        }
        return trimmed;
    }

    private static String requireSha256Hex(String requestHash) {
        if (requestHash == null || !SHA256_HEX_PATTERN.matcher(requestHash).matches()) {
            throw new IllegalArgumentException("requestHash must be a 64-character lowercase SHA-256 hex string");
        }
        return requestHash;
    }

    private static boolean isActorKeyUniqueViolation(DataIntegrityViolationException ex) {
        Throwable cursor = ex;
        String target = ACTOR_KEY_UNIQUE_CONSTRAINT.toLowerCase(Locale.ROOT);
        while (cursor != null) {
            String message = cursor.getMessage();
            if (message != null && message.toLowerCase(Locale.ROOT).contains(target)) {
                return true;
            }
            cursor = cursor.getCause();
        }
        return false;
    }
}
