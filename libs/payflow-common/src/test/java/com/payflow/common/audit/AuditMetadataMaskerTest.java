package com.payflow.common.audit;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AuditMetadataMaskerTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void masksSensitiveKeysRecursivelyInMaps() {
        Map<String, Object> nested = new LinkedHashMap<>();
        nested.put("apiKey", "pf_test_secret_123");
        nested.put("safeField", "ok");

        Map<String, Object> source = new LinkedHashMap<>();
        source.put("password", "hunter2");
        source.put("signing_secret", "whsec_abc");
        source.put("accessToken", "jwt.payload.sig");
        source.put("Authorization", "Bearer xyz");
        source.put("documentNumber", "ABC1234567");
        source.put("ruleCode", "VELOCITY_BURST");
        source.put("nested", nested);
        source.put("items", List.of(Map.of("refresh-token", "rt_123", "status", "ACTIVE")));

        Map<String, Object> masked = AuditMetadataMasker.maskMap(source);

        assertThat(masked.get("password")).isEqualTo(AuditMetadataMasker.REDACTED);
        assertThat(masked.get("signing_secret")).isEqualTo(AuditMetadataMasker.REDACTED);
        assertThat(masked.get("accessToken")).isEqualTo(AuditMetadataMasker.REDACTED);
        assertThat(masked.get("Authorization")).isEqualTo(AuditMetadataMasker.REDACTED);
        assertThat(masked.get("documentNumber")).isEqualTo(AuditMetadataMasker.REDACTED);
        assertThat(masked.get("ruleCode")).isEqualTo("VELOCITY_BURST");

        @SuppressWarnings("unchecked")
        Map<String, Object> maskedNested = (Map<String, Object>) masked.get("nested");
        assertThat(maskedNested.get("apiKey")).isEqualTo(AuditMetadataMasker.REDACTED);
        assertThat(maskedNested.get("safeField")).isEqualTo("ok");

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) masked.get("items");
        assertThat(items.getFirst().get("refresh-token")).isEqualTo(AuditMetadataMasker.REDACTED);
        assertThat(items.getFirst().get("status")).isEqualTo("ACTIVE");
    }

    @Test
    void masksSensitiveKeysInJsonNodes() throws Exception {
        JsonNode root = objectMapper.readTree("""
                {"action":"KYC","clientSecret":"topsecret","nested":{"bankAccount":"99998888","tier":"TIER_1"}}
                """);

        JsonNode masked = AuditMetadataMasker.maskJson(root);

        assertThat(masked.get("action").asText()).isEqualTo("KYC");
        assertThat(masked.get("clientSecret").asText()).isEqualTo(AuditMetadataMasker.REDACTED);
        assertThat(masked.get("nested").get("bankAccount").asText()).isEqualTo(AuditMetadataMasker.REDACTED);
        assertThat(masked.get("nested").get("tier").asText()).isEqualTo("TIER_1");
    }
}
