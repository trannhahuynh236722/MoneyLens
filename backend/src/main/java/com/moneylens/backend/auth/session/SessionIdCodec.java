package com.moneylens.backend.auth.session;

import java.util.Base64;

/** Canonical unpadded base64url encoding of the 128-bit session identifier. */
public final class SessionIdCodec {
    private SessionIdCodec() {}

    public static String encode(byte[] id) {
        SessionRepository.id(id);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(id);
    }

    public static byte[] decode(String encoded) {
        if (encoded == null || !encoded.matches("[A-Za-z0-9_-]{22}"))
            throw new IllegalArgumentException("Invalid session identifier");
        byte[] decoded;
        try {
            decoded = Base64.getUrlDecoder().decode(encoded);
        } catch (IllegalArgumentException error) {
            throw new IllegalArgumentException("Invalid session identifier");
        }
        if (decoded.length != 16 || !encode(decoded).equals(encoded))
            throw new IllegalArgumentException("Invalid session identifier");
        return decoded;
    }
}
