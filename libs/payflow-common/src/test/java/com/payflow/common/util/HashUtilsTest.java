package com.payflow.common.util;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class HashUtilsTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void sha256HexMatchesKnownVectorAndIsLowercase64Chars() {
        assertThat(HashUtils.sha256Hex("abc"))
                .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
        assertThat(HashUtils.sha256Hex("")).hasSize(64)
                .isEqualTo("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");
    }

    @Test
    void canonicalJsonSha256IgnoresObjectKeyOrderAndWhitespaceButPreservesArrayOrder() throws Exception {
        String jsonA = """
                { "to": "bob", "amount": 100, "meta": { "b": 2, "a": 1 }, "tags": ["x", "y"] }
                """;
        String jsonB = "{\"tags\":[\"x\",\"y\"],\"meta\":{\"a\":1,\"b\":2},\"amount\":100,\"to\":\"bob\"}";
        String reorderedArray = "{\"tags\":[\"y\",\"x\"],\"meta\":{\"a\":1,\"b\":2},\"amount\":100,\"to\":\"bob\"}";

        String hashA = HashUtils.canonicalJsonSha256(jsonA, objectMapper);
        String hashB = HashUtils.canonicalJsonSha256(jsonB, objectMapper);
        String hashArray = HashUtils.canonicalJsonSha256(reorderedArray, objectMapper);

        assertThat(hashA).hasSize(64).isEqualTo(hashB);
        assertThat(hashArray).isNotEqualTo(hashA);
        assertThat(HashUtils.canonicalJsonSha256(objectMapper.readTree(jsonA), objectMapper)).isEqualTo(hashA);
        assertThat(HashUtils.canonicalJsonSha256(null, objectMapper)).isEqualTo(HashUtils.sha256Hex("null"));

        Map<String, Object> map = new LinkedHashMap<>();
        map.put("to", "bob");
        map.put("tags", List.of("x", "y"));
        map.put("meta", Map.of("a", 1, "b", 2));
        map.put("amount", 100);
        assertThat(HashUtils.canonicalJsonSha256(map, objectMapper)).isEqualTo(hashA);

        assertThatThrownBy(() -> HashUtils.canonicalJsonSha256("{not-json", objectMapper))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> HashUtils.canonicalJsonSha256("", objectMapper))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> HashUtils.canonicalJsonSha256("   ", objectMapper))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void constantTimeEqualsHandlesNullAndMismatches() {
        assertThat(HashUtils.constantTimeEquals("abc", "abc")).isTrue();
        assertThat(HashUtils.constantTimeEquals("abc", "abd")).isFalse();
        assertThat(HashUtils.constantTimeEquals("abc", null)).isFalse();
        assertThat(HashUtils.constantTimeEquals(null, "abc")).isFalse();
    }
}
