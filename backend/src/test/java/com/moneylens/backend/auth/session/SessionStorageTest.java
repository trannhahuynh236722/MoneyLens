package com.moneylens.backend.auth.session;

import org.junit.jupiter.api.Test;
import java.security.MessageDigest;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class SessionStorageTest {
    @Test void randomIdsAndTokensHaveCorrectLengthsAndDigest() throws Exception {
        var generator = new SessionSecrets();
        Set<String> ids = new HashSet<>(), tokens = new HashSet<>();
        for (int i=0;i<1000;i++) {
            byte[] id = generator.newSessionId();
            String token = generator.newRefreshToken();
            assertEquals(16,id.length);
            assertEquals(43,token.length());
            assertEquals(32,Base64.getUrlDecoder().decode(token).length);
            assertArrayEquals(MessageDigest.getInstance("SHA-256").digest(Base64.getUrlDecoder().decode(token)),
                    SessionSecrets.digest(token));
            assertTrue(ids.add(Base64.getEncoder().encodeToString(id)));
            assertTrue(tokens.add(token));
        }
    }
    @Test void malformedOrNonCanonicalTokensAreRejectedWithoutEcho() {
        for (String token : List.of("", "x".repeat(44), "!", "A".repeat(42)+"B")) {
            var error = assertThrows(IllegalArgumentException.class, () -> SessionSecrets.digest(token));
            assertEquals("Invalid refresh token", error.getMessage());
        }
        assertThrows(IllegalArgumentException.class, () -> SessionSecrets.digest(null));
    }
}
