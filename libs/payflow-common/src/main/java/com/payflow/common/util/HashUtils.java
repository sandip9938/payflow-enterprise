package com.payflow.common.util;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;
import java.util.TreeMap;

/**
 * Cryptographic hashing helpers for idempotency request fingerprinting and constant-time comparisons.
 */
public final class HashUtils {

    private static final String SHA_256 = "SHA-256";
    private static final HexFormat HEX = HexFormat.of();

    private HashUtils() {
    }

    /**
     * Computes the lowercase 64-character SHA-256 hex digest of a UTF-8 string.
     */
    public static String sha256Hex(String input) {
        Objects.requireNonNull(input, "input must not be null");
        return sha256Hex(input.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Computes the lowercase 64-character SHA-256 hex digest of raw bytes.
     */
    public static String sha256Hex(byte[] input) {
        Objects.requireNonNull(input, "input must not be null");
        try {
            MessageDigest digest = MessageDigest.getInstance(SHA_256);
            return HEX.formatHex(digest.digest(input));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm is unavailable in this JVM", ex);
        }
    }

    /**
     * Computes a canonical SHA-256 hex digest for a JSON payload object by recursively sorting
     * object keys lexicographically while preserving array element order.
     *
     * <p>Jackson numeric formatting is preserved ({@code 100} and {@code 100.00} produce different
     * digests when passed as raw JSON strings), so callers should prefer hashing typed request DTOs
     * with normalized monetary scales.</p>
     */
    public static String canonicalJsonSha256(Object payload, ObjectMapper objectMapper) {
        Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        JsonNode root;
        if (payload == null) {
            root = objectMapper.nullNode();
        } else if (payload instanceof JsonNode node) {
            root = node;
        } else if (payload instanceof String rawJson) {
            if (rawJson.isBlank()) {
                throw new IllegalArgumentException("payload string is not valid JSON");
            }
            try {
                root = objectMapper.readTree(rawJson);
            } catch (JsonProcessingException ex) {
                throw new IllegalArgumentException("payload string is not valid JSON", ex);
            }
            if (root == null || root.isMissingNode()) {
                throw new IllegalArgumentException("payload string is not valid JSON");
            }
        } else {
            root = objectMapper.valueToTree(payload);
        }

        JsonNode canonical = canonicalize(root, objectMapper);
        try {
            String compactJson = objectMapper.writeValueAsString(canonical);
            return sha256Hex(compactJson);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize canonical JSON payload", ex);
        }
    }

    /**
     * Performs a constant-time equality check between two non-null UTF-8 strings.
     */
    public static boolean constantTimeEquals(String left, String right) {
        if (left == null || right == null) {
            return false;
        }
        return MessageDigest.isEqual(
                left.getBytes(StandardCharsets.UTF_8),
                right.getBytes(StandardCharsets.UTF_8)
        );
    }

    private static JsonNode canonicalize(JsonNode node, ObjectMapper objectMapper) {
        if (node == null || node.isNull()) {
            return objectMapper.nullNode();
        }
        if (node.isObject()) {
            TreeMap<String, JsonNode> sorted = new TreeMap<>();
            node.fields().forEachRemaining(entry ->
                    sorted.put(entry.getKey(), canonicalize(entry.getValue(), objectMapper)));
            ObjectNode result = objectMapper.createObjectNode();
            sorted.forEach(result::set);
            return result;
        }
        if (node.isArray()) {
            ArrayNode result = objectMapper.createArrayNode();
            for (JsonNode element : node) {
                result.add(canonicalize(element, objectMapper));
            }
            return result;
        }
        return node;
    }
}
