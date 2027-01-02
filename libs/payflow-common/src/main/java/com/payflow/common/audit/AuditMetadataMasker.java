package com.payflow.common.audit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Masks sensitive keys inside audit metadata maps and JSON trees so compliance logs never
 * persist credentials, tokens, secrets, API keys, or raw identity/payment instrument numbers.
 */
public final class AuditMetadataMasker {

    public static final String REDACTED = "***REDACTED***";

    private static final Set<String> SENSITIVE_FRAGMENTS = Set.of(
            "password",
            "passwd",
            "secret",
            "token",
            "apikey",
            "authorization",
            "cookie",
            "credential",
            "privatekey",
            "documentnumber",
            "bankaccount"
    );

    private static final Set<String> SENSITIVE_EXACT_KEYS = Set.of(
            "pan",
            "pannumber",
            "cardpan",
            "ssn",
            "cvv",
            "cvc",
            "pin"
    );

    private AuditMetadataMasker() {
    }

    public static boolean isSensitiveKey(String key) {
        if (key == null || key.isBlank()) {
            return false;
        }
        String normalized = key.toLowerCase(Locale.ROOT)
                .replace("_", "")
                .replace("-", "")
                .replace(" ", "");
        if (SENSITIVE_EXACT_KEYS.contains(normalized)) {
            return true;
        }
        for (String fragment : SENSITIVE_FRAGMENTS) {
            if (normalized.contains(fragment)) {
                return true;
            }
        }
        return false;
    }

    public static Map<String, Object> maskMap(Map<String, ?> source) {
        if (source == null || source.isEmpty()) {
            return Map.of();
        }
        Map<String, Object> masked = new LinkedHashMap<>();
        for (Map.Entry<String, ?> entry : source.entrySet()) {
            String key = entry.getKey();
            if (isSensitiveKey(key)) {
                masked.put(key, REDACTED);
            } else {
                masked.put(key, maskValue(entry.getValue()));
            }
        }
        return masked;
    }

    public static JsonNode maskJson(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return JsonNodeFactory.instance.nullNode();
        }
        if (node.isObject()) {
            ObjectNode copy = JsonNodeFactory.instance.objectNode();
            Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> entry = fields.next();
                if (isSensitiveKey(entry.getKey())) {
                    copy.set(entry.getKey(), TextNode.valueOf(REDACTED));
                } else {
                    copy.set(entry.getKey(), maskJson(entry.getValue()));
                }
            }
            return copy;
        }
        if (node.isArray()) {
            ArrayNode copy = JsonNodeFactory.instance.arrayNode();
            for (JsonNode item : node) {
                copy.add(maskJson(item));
            }
            return copy;
        }
        return node.deepCopy();
    }

    @SuppressWarnings("unchecked")
    private static Object maskValue(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> converted = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                converted.put(String.valueOf(entry.getKey()), entry.getValue());
            }
            return maskMap(converted);
        }
        if (value instanceof List<?> list) {
            List<Object> copy = new ArrayList<>(list.size());
            for (Object item : list) {
                copy.add(maskValue(item));
            }
            return copy;
        }
        if (value instanceof JsonNode jsonNode) {
            return maskJson(jsonNode);
        }
        return value;
    }
}
