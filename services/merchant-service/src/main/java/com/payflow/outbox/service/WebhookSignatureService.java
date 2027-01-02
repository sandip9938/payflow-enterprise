package com.payflow.outbox.service;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;
import java.util.Objects;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Service;

/**
 * Computes and formats HMAC-SHA256 webhook signatures in {@code t=<unix>,v1=<hex>} format.
 */
@Service
public class WebhookSignatureService {

    public static final String SIGNATURE_HEADER = "X-PayFlow-Signature";
    private static final String HMAC_SHA256 = "HmacSHA256";
    private static final HexFormat HEX = HexFormat.of();

    public String signHeader(String signingSecret, long unixTimestampSeconds, String rawPayload) {
        String digest = computeHmacSha256Hex(signingSecret, unixTimestampSeconds + "." + rawPayload);
        return "t=" + unixTimestampSeconds + ",v1=" + digest;
    }

    public String computeHmacSha256Hex(String secret, String message) {
        Objects.requireNonNull(secret, "secret must not be null");
        Objects.requireNonNull(message, "message must not be null");
        try {
            Mac mac = Mac.getInstance(HMAC_SHA256);
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), HMAC_SHA256));
            return HEX.formatHex(mac.doFinal(message.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Failed to compute HMAC-SHA256 webhook signature", ex);
        }
    }
}
