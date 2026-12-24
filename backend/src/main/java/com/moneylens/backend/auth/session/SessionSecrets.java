package com.moneylens.backend.auth.session;

import java.security.*;
import java.util.Base64;

/** Stateless generator. Never log or persist the returned refresh token. */
public final class SessionSecrets {
    private final SecureRandom random = new SecureRandom();
    public byte[] newSessionId() { byte[] id = new byte[16]; random.nextBytes(id); return id; }
    public String newRefreshToken() {
        byte[] token = new byte[32];
        random.nextBytes(token);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(token);
    }
    public static byte[] digest(String token) {
        if (token == null || !token.matches("[A-Za-z0-9_-]{43}"))
            throw new IllegalArgumentException("Invalid refresh token");
        byte[] bytes;
        try { bytes = Base64.getUrlDecoder().decode(token); }
        catch (IllegalArgumentException e) { throw new IllegalArgumentException("Invalid refresh token"); }
        if (bytes.length != 32 || !Base64.getUrlEncoder().withoutPadding().encodeToString(bytes).equals(token))
            throw new IllegalArgumentException("Invalid refresh token");
        try { return MessageDigest.getInstance("SHA-256").digest(bytes); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
