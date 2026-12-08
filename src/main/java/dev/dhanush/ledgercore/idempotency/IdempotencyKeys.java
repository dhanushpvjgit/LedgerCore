package dev.dhanush.ledgercore.idempotency;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Helpers shared by every idempotent write path. */
public final class IdempotencyKeys {
    public static final int MAX_KEY_LENGTH = 100;

    private IdempotencyKeys() {
    }

    /**
     * Scopes a client-supplied key to the caller and endpoint, so two users (or two endpoints)
     * that happen to pick the same key never see each other's responses.
     */
    public static String scope(String actor, String endpoint, String rawKey) {
        if (rawKey == null || rawKey.isBlank() || rawKey.length() > MAX_KEY_LENGTH) {
            throw new IllegalArgumentException("Idempotency-Key must be between 1 and " + MAX_KEY_LENGTH + " characters");
        }
        return sha256(actor + "\n" + endpoint + "\n" + rawKey);
    }

    /** Stable fingerprint of a request body, used to detect key re-use with a different payload. */
    public static String fingerprint(ObjectMapper mapper, Object request) {
        try {
            return sha256(mapper.writeValueAsString(request));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Request cannot be serialised for idempotency fingerprint", e);
        }
    }

    static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
