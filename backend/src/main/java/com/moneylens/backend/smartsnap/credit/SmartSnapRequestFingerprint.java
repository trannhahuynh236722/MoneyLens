package com.moneylens.backend.smartsnap.credit;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * Unambiguous canonical length-prefixed SHA-256 request fingerprint.
 * Prevents delimiter-injection collisions across arbitrary OCR and barcode hints.
 */
public final class SmartSnapRequestFingerprint {
    private static final byte[] VERSION_PREFIX = "smart-snap-fp-v1".getBytes(StandardCharsets.UTF_8);

    private SmartSnapRequestFingerprint() {}

    public static String compute(
            long userId,
            SmartSnapAnalysisMode mode,
            String sanitizedImageSha256Hex,
            String normalizedOcrHint,
            String normalizedBarcodeHint
    ) {
        if (userId <= 0) {
            throw new IllegalArgumentException("userId must be positive");
        }
        if (mode == null) {
            throw new IllegalArgumentException("mode is required");
        }
        String normalizedHash = normalizeSha256(sanitizedImageSha256Hex);
        String ocr = normalizeHint(normalizedOcrHint);
        String barcode = normalizeHint(normalizedBarcodeHint);

        MessageDigest digest = sha256();
        updateField(digest, VERSION_PREFIX);
        updateField(digest, Long.toString(userId).getBytes(StandardCharsets.UTF_8));
        updateField(digest, mode.name().getBytes(StandardCharsets.UTF_8));
        updateField(digest, normalizedHash.getBytes(StandardCharsets.US_ASCII));
        updateOptionalField(digest, ocr);
        updateOptionalField(digest, barcode);
        return HexFormat.of().formatHex(digest.digest());
    }

    public static String sha256Hex(byte[] payload) {
        if (payload == null || payload.length == 0) {
            throw new IllegalArgumentException("Payload must not be empty");
        }
        return HexFormat.of().formatHex(sha256().digest(payload));
    }

    private static String normalizeSha256(String hex) {
        if (hex == null) {
            throw new IllegalArgumentException("sanitizedImageSha256Hex is required");
        }
        String lower = hex.trim().toLowerCase(java.util.Locale.ROOT);
        if (!lower.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("sanitizedImageSha256Hex must be 64 lowercase hex characters");
        }
        return lower;
    }

    private static String normalizeHint(String value) {
        if (value == null) {
            return null;
        }
        String stripped = value.replace("\r\n", "\n").replace('\r', '\n').trim();
        return stripped.isEmpty() ? null : stripped;
    }

    private static void updateOptionalField(MessageDigest digest, String value) {
        if (value == null) {
            digest.update((byte) 0);
        } else {
            digest.update((byte) 1);
            updateField(digest, value.getBytes(StandardCharsets.UTF_8));
        }
    }

    private static void updateField(MessageDigest digest, byte[] bytes) {
        digest.update(ByteBuffer.allocate(4).putInt(bytes.length).array());
        digest.update(bytes);
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
