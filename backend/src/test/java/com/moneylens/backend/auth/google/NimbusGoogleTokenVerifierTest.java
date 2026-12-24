package com.moneylens.backend.auth.google;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.web.server.ResponseStatusException;

import java.net.URL;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

class NimbusGoogleTokenVerifierTest {

    private JwtDecoder jwtDecoder;
    private GoogleAuthProperties properties;
    private NimbusGoogleTokenVerifier verifier;

    private static final String CLIENT_ID = "moneylens-web.apps.googleusercontent.com";
    private static final String ANDROID_AZP = "moneylens-android.apps.googleusercontent.com";
    private static final String VALID_TOKEN = "sample.valid.idtoken";

    @BeforeEach
    void setUp() {
        jwtDecoder = Mockito.mock(JwtDecoder.class);
        properties = new GoogleAuthProperties();
        properties.setEnabled(true);
        properties.setClientId(CLIENT_ID);
        properties.setAllowedAzp(List.of(ANDROID_AZP));

        verifier = new NimbusGoogleTokenVerifier(jwtDecoder, properties);
    }

    private Jwt createMockJwt(String issuer, List<String> aud, String azp, String sub, String email, Object emailVerified) {
        Map<String, Object> headers = Map.of("alg", "RS256", "kid", "key-123");
        Map<String, Object> claims = new java.util.HashMap<>();
        claims.put("iss", issuer);
        claims.put("aud", aud);
        if (azp != null) claims.put("azp", azp);
        claims.put("sub", sub);
        claims.put("email", email);
        claims.put("email_verified", emailVerified);
        claims.put("name", "Nguyen Van A");
        claims.put("picture", "https://photo.url");

        return new Jwt(
                "token-value",
                Instant.now(),
                Instant.now().plusSeconds(3600),
                headers,
                claims
        );
    }

    @Test
    @DisplayName("Valid ID token with matching aud and verified email returns claims")
    void testValidToken_ReturnsClaims() {
        Jwt jwt = createMockJwt("https://accounts.google.com", List.of(CLIENT_ID), null, "sub-12345", "test@gmail.com", true);
        when(jwtDecoder.decode(VALID_TOKEN)).thenReturn(jwt);

        GoogleIdTokenClaims claims = verifier.verify(VALID_TOKEN);

        assertNotNull(claims);
        assertEquals("sub-12345", claims.subject());
        assertEquals("test@gmail.com", claims.email());
        assertTrue(claims.emailVerified());
        assertEquals("Nguyen Van A", claims.name());
        assertEquals("https://photo.url", claims.picture());
    }

    @Test
    @DisplayName("Valid token with accounts.google.com issuer without https prefix is accepted")
    void testValidToken_AccountsGoogleComIssuer_Accepted() {
        Jwt jwt = createMockJwt("accounts.google.com", List.of(CLIENT_ID), null, "sub-12345", "test@gmail.com", true);
        when(jwtDecoder.decode(VALID_TOKEN)).thenReturn(jwt);

        GoogleIdTokenClaims claims = verifier.verify(VALID_TOKEN);
        assertNotNull(claims);
        assertEquals("sub-12345", claims.subject());
    }

    @Test
    @DisplayName("Token with authorized azp matching allowedAzp is accepted")
    void testValidToken_AllowedAzp_Accepted() {
        Jwt jwt = createMockJwt("https://accounts.google.com", List.of(CLIENT_ID), ANDROID_AZP, "sub-12345", "test@gmail.com", true);
        when(jwtDecoder.decode(VALID_TOKEN)).thenReturn(jwt);

        GoogleIdTokenClaims claims = verifier.verify(VALID_TOKEN);
        assertNotNull(claims);
    }

    @Test
    @DisplayName("Token with untrusted azp returns 401 UNAUTHORIZED")
    void testToken_UntrustedAzp_Returns401() {
        Jwt jwt = createMockJwt("https://accounts.google.com", List.of(CLIENT_ID), "attacker-app.apps.googleusercontent.com", "sub-12345", "test@gmail.com", true);
        when(jwtDecoder.decode(VALID_TOKEN)).thenReturn(jwt);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> verifier.verify(VALID_TOKEN));
        assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatusCode());
        assertTrue(ex.getReason().contains("Authorized presenter (azp)"));
    }

    @Test
    @DisplayName("Invalid issuer returns 401 UNAUTHORIZED")
    void testToken_InvalidIssuer_Returns401() {
        Jwt jwt = createMockJwt("https://evil.issuer.com", List.of(CLIENT_ID), null, "sub-12345", "test@gmail.com", true);
        when(jwtDecoder.decode(VALID_TOKEN)).thenReturn(jwt);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> verifier.verify(VALID_TOKEN));
        assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatusCode());
        assertTrue(ex.getReason().contains("Issuer"));
    }

    @Test
    @DisplayName("Audience mismatch returns 401 UNAUTHORIZED")
    void testToken_AudienceMismatch_Returns401() {
        Jwt jwt = createMockJwt("https://accounts.google.com", List.of("wrong-client-id"), null, "sub-12345", "test@gmail.com", true);
        when(jwtDecoder.decode(VALID_TOKEN)).thenReturn(jwt);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> verifier.verify(VALID_TOKEN));
        assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatusCode());
        assertTrue(ex.getReason().contains("Audience"));
    }

    @Test
    @DisplayName("Blank subject returns 401 UNAUTHORIZED")
    void testToken_BlankSubject_Returns401() {
        Jwt jwt = createMockJwt("https://accounts.google.com", List.of(CLIENT_ID), null, "", "test@gmail.com", true);
        when(jwtDecoder.decode(VALID_TOKEN)).thenReturn(jwt);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> verifier.verify(VALID_TOKEN));
        assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatusCode());
        assertTrue(ex.getReason().contains("Subject"));
    }

    @Test
    @DisplayName("Unverified email returns 400 BAD_REQUEST")
    void testToken_UnverifiedEmail_Returns400() {
        Jwt jwt = createMockJwt("https://accounts.google.com", List.of(CLIENT_ID), null, "sub-12345", "test@gmail.com", false);
        when(jwtDecoder.decode(VALID_TOKEN)).thenReturn(jwt);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> verifier.verify(VALID_TOKEN));
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        assertTrue(ex.getReason().contains("Email Google chua duoc xac minh"));
    }

    @Test
    @DisplayName("Decoder error (invalid signature, expired) returns 401 UNAUTHORIZED")
    void testToken_JwtException_Returns401() {
        when(jwtDecoder.decode(VALID_TOKEN)).thenThrow(new JwtException("Signature verification failed"));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> verifier.verify(VALID_TOKEN));
        assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatusCode());
        assertTrue(ex.getReason().contains("khong hop le hoac chu ky khong dung"));
    }

    @Test
    @DisplayName("Blank token returns 400 BAD_REQUEST")
    void testToken_Blank_Returns400() {
        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> verifier.verify("   "));
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
    }

    @Test
    @DisplayName("Oversized token returns 400 BAD_REQUEST")
    void testToken_Oversized_Returns400() {
        String longToken = "a".repeat(4097);
        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> verifier.verify(longToken));
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
    }
}
