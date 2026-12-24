package com.moneylens.backend.auth.session;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SessionIdCodecTest {
    @Test void roundTripUsesCanonicalBase64UrlWithoutPadding() {
        var secrets = new SessionSecrets();
        for (int i = 0; i < 100; i++) {
            byte[] id = secrets.newSessionId();
            String encoded = SessionIdCodec.encode(id);
            assertEquals(22, encoded.length());
            assertArrayEquals(id, SessionIdCodec.decode(encoded));
            assertFalse(encoded.contains("="));
        }
    }

    @Test void rejectInvalidLengthAlphabetPaddingAndNonCanonicalLastBits() {
        for (String invalid : new String[]{"", "A".repeat(21), "A".repeat(22) + "=",
                "A".repeat(21) + "B", "A".repeat(21) + "+", "A".repeat(23)}) {
            assertThrows(IllegalArgumentException.class, () -> SessionIdCodec.decode(invalid));
        }
        assertThrows(IllegalArgumentException.class, () -> SessionIdCodec.decode(null));
        assertThrows(IllegalArgumentException.class, () -> SessionIdCodec.encode(new byte[15]));
    }
}
