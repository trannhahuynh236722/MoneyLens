package com.moneylens.backend.auth.otp;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Objects;

public final class OtpCrypto {

    private static final String HMAC_ALGORITHM = "HmacSHA256";
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private OtpCrypto() {}

    public static String generate6DigitOtp() {
        int code = SECURE_RANDOM.nextInt(1_000_000);
        return String.format("%06d", code);
    }

    public static byte[] computeHmac(byte[] secret, String registrationId, String purpose, String otp) {
        Objects.requireNonNull(secret, "secret cannot be null");
        Objects.requireNonNull(registrationId, "registrationId cannot be null");
        Objects.requireNonNull(purpose, "purpose cannot be null");
        Objects.requireNonNull(otp, "otp cannot be null");

        String payload = registrationId.trim() + ":" + purpose.trim() + ":" + otp.trim();
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(secret, HMAC_ALGORITHM));
            return mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to calculate OTP HMAC", ex);
        }
    }

    public static boolean verifyHmac(byte[] secret, String registrationId, String purpose, String otp, byte[] expectedHmac) {
        if (expectedHmac == null || expectedHmac.length != 32) {
            return false;
        }
        byte[] computed = computeHmac(secret, registrationId, purpose, otp);
        return MessageDigest.isEqual(computed, expectedHmac);
    }
}
