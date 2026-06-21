package com.payinfo.sync.domain.model.payment;

import com.payinfo.sync.domain.shared.DomainInvariantViolationException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

public record RawPayload(String json, String sha256Hex) {

    private static final int MAX_PAYLOAD_BYTES = 1_048_576;
    private static final int SHA256_HEX_LENGTH = 64;

    public RawPayload {
        if (json == null || json.isBlank()) {
            throw new DomainInvariantViolationException("RawPayload.json must not be blank.");
        }
        byte[] payloadBytes = json.getBytes(StandardCharsets.UTF_8);
        if (payloadBytes.length > MAX_PAYLOAD_BYTES) {
            throw new DomainInvariantViolationException("RawPayload.json exceeds max payload size.");
        }
        String trimmed = json.trim();
        if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) {
            throw new DomainInvariantViolationException("RawPayload.json must be a JSON object.");
        }
        if (sha256Hex == null || sha256Hex.length() != SHA256_HEX_LENGTH) {
            throw new DomainInvariantViolationException("RawPayload.sha256Hex must be a SHA-256 hex digest.");
        }
        sha256Hex = sha256Hex.toLowerCase();
        if (!isLowerHex(sha256Hex)) {
            throw new DomainInvariantViolationException("RawPayload.sha256Hex must be a SHA-256 hex digest.");
        }
    }

    /**
     * Creates a raw payload and computes its stable content digest once.
     *
     * @param json original third-party JSON object body
     * @return raw payload with SHA-256 digest
     */
    public static RawPayload fromJson(String json) {
        return new RawPayload(json, sha256Hex(json));
    }

    private static String sha256Hex(String json) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(json.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is required by the Java runtime.", ex);
        }
    }

    private static boolean isLowerHex(String value) {
        for (int index = 0; index < value.length(); index++) {
            char current = value.charAt(index);
            if (!((current >= '0' && current <= '9') || (current >= 'a' && current <= 'f'))) {
                return false;
            }
        }
        return true;
    }
}
