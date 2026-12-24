package com.moneylens.backend.auth.google;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Date;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class GoogleTokenVerifierCryptoIntegrationTest {

    private static final String CLIENT_ID = "moneylens-server-12345.apps.googleusercontent.com";
    private static final String ANDROID_AZP = "moneylens-android-client.apps.googleusercontent.com";

    private static RSAPublicKey trustedPublicKey;
    private static RSAPrivateKey trustedPrivateKey;

    private static RSAPublicKey attackerPublicKey;
    private static RSAPrivateKey attackerPrivateKey;

    private NimbusGoogleTokenVerifier verifier;
    private GoogleAuthProperties properties;

    @BeforeAll
    static void generateKeyPairs() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048);

        KeyPair trustedPair = kpg.generateKeyPair();
        trustedPublicKey = (RSAPublicKey) trustedPair.getPublic();
        trustedPrivateKey = (RSAPrivateKey) trustedPair.getPrivate();

        KeyPair attackerPair = kpg.generateKeyPair();
        attackerPublicKey = (RSAPublicKey) attackerPair.getPublic();
        attackerPrivateKey = (RSAPrivateKey) attackerPair.getPrivate();
    }

    @BeforeEach
    void setUp() {
        properties = new GoogleAuthProperties();
        properties.setEnabled(true);
        properties.setClientId(CLIENT_ID);
        properties.setAllowedAzp(List.of(ANDROID_AZP));
        properties.setClockSkewSeconds(60);

        NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey(trustedPublicKey).build();
        verifier = new NimbusGoogleTokenVerifier(decoder, properties);
    }

    private String createSignedToken(
            RSAPrivateKey signingKey,
            String kid,
            String issuer,
            String audience,
            String azp,
            String subject,
            String email,
            Boolean emailVerified,
            Instant issueTime,
            Instant expirationTime,
            Instant notBeforeTime,
            URI jkuHeader
    ) throws Exception {
        JWSHeader.Builder headerBuilder = new JWSHeader.Builder(JWSAlgorithm.RS256);
        if (kid != null) headerBuilder.keyID(kid);
        if (jkuHeader != null) headerBuilder.jwkURL(jkuHeader);

        JWTClaimsSet.Builder claimsBuilder = new JWTClaimsSet.Builder();
        if (issuer != null) claimsBuilder.issuer(issuer);
        if (audience != null) claimsBuilder.audience(audience);
        if (azp != null) claimsBuilder.claim("azp", azp);
        if (subject != null) claimsBuilder.subject(subject);
        if (email != null) claimsBuilder.claim("email", email);
        if (emailVerified != null) claimsBuilder.claim("email_verified", emailVerified);
        claimsBuilder.claim("name", "Nguyen Van B");
        claimsBuilder.claim("picture", "https://photo.url/user.jpg");

        if (issueTime != null) claimsBuilder.issueTime(Date.from(issueTime));
        if (expirationTime != null) claimsBuilder.expirationTime(Date.from(expirationTime));
        if (notBeforeTime != null) claimsBuilder.notBeforeTime(Date.from(notBeforeTime));

        SignedJWT signedJWT = new SignedJWT(headerBuilder.build(), claimsBuilder.build());
        signedJWT.sign(new RSASSASigner(signingKey));
        return signedJWT.serialize();
    }

    private String createValidToken() throws Exception {
        return createSignedToken(
                trustedPrivateKey,
                "key-trusted-01",
                "https://accounts.google.com",
                CLIENT_ID,
                null,
                "sub-google-valid-999",
                "test.crypto@gmail.com",
                true,
                Instant.now().minusSeconds(10),
                Instant.now().plusSeconds(3600),
                null,
                null
        );
    }

    @Test
    @DisplayName("Cryptographically valid RSA token verifies successfully and extracts claims")
    void testValidRsaToken_Success() throws Exception {
        String token = createValidToken();
        GoogleIdTokenClaims claims = verifier.verify(token);

        assertNotNull(claims);
        assertEquals("sub-google-valid-999", claims.subject());
        assertEquals("test.crypto@gmail.com", claims.email());
        assertTrue(claims.emailVerified());
        assertEquals("Nguyen Van B", claims.name());
        assertEquals("https://photo.url/user.jpg", claims.picture());
    }

    @Test
    @DisplayName("Token with accounts.google.com issuer without https verifies successfully")
    void testAccountsGoogleComIssuerWithoutHttps_Accepted() throws Exception {
        String token = createSignedToken(
                trustedPrivateKey,
                "key-trusted-01",
                "accounts.google.com",
                CLIENT_ID,
                null,
                "sub-google-issuer-2",
                "issuer2@gmail.com",
                true,
                Instant.now().minusSeconds(10),
                Instant.now().plusSeconds(3600),
                null,
                null
        );

        GoogleIdTokenClaims claims = verifier.verify(token);
        assertNotNull(claims);
        assertEquals("sub-google-issuer-2", claims.subject());
    }

    @Test
    @DisplayName("Token signed by unknown/attacker private key fails cryptographic verification (401)")
    void testAttackerKey_SignatureRejected() throws Exception {
        String token = createSignedToken(
                attackerPrivateKey,
                "key-attacker-01",
                "https://accounts.google.com",
                CLIENT_ID,
                null,
                "sub-attacker-1",
                "attacker@gmail.com",
                true,
                Instant.now().minusSeconds(10),
                Instant.now().plusSeconds(3600),
                null,
                null
        );

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> verifier.verify(token));
        assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatusCode());
        assertTrue(ex.getReason().contains("khong hop le hoac chu ky khong dung"));
    }

    @Test
    @DisplayName("Tampered payload bytes fails signature check (401)")
    void testTamperedPayload_Rejected() throws Exception {
        String token = createValidToken();
        String[] parts = token.split("\\.");
        // Modify payload part
        String tamperedPayload = parts[1] + "ab";
        String tamperedToken = parts[0] + "." + tamperedPayload + "." + parts[2];

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> verifier.verify(tamperedToken));
        assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatusCode());
    }

    @Test
    @DisplayName("Tampered signature byte fails signature check (401)")
    void testTamperedSignature_Rejected() throws Exception {
        String token = createValidToken();
        String[] parts = token.split("\\.");
        char[] chars = parts[2].toCharArray();
        int idx = chars.length / 2;
        chars[idx] = (chars[idx] == 'A') ? 'B' : 'A';
        String tamperedSig = new String(chars);
        String tamperedToken = parts[0] + "." + parts[1] + "." + tamperedSig;

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> verifier.verify(tamperedToken));
        assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatusCode());
    }

    @Test
    @DisplayName("Audience mismatch fails verification (401)")
    void testAudienceMismatch_Rejected() throws Exception {
        String token = createSignedToken(
                trustedPrivateKey,
                "key-trusted-01",
                "https://accounts.google.com",
                "wrong-client-id.apps.googleusercontent.com",
                null,
                "sub-aud-mismatch",
                "mismatch@gmail.com",
                true,
                Instant.now().minusSeconds(10),
                Instant.now().plusSeconds(3600),
                null,
                null
        );

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> verifier.verify(token));
        assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatusCode());
        assertTrue(ex.getReason().contains("Audience cua Google ID Token khong khop"));
    }

    @Test
    @DisplayName("Expired token fails verification (401)")
    void testExpiredToken_Rejected() throws Exception {
        String token = createSignedToken(
                trustedPrivateKey,
                "key-trusted-01",
                "https://accounts.google.com",
                CLIENT_ID,
                null,
                "sub-expired",
                "expired@gmail.com",
                true,
                Instant.now().minusSeconds(7200),
                Instant.now().minusSeconds(3600), // expired 1 hour ago (exceeding clock skew)
                null,
                null
        );

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> verifier.verify(token));
        assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatusCode());
        assertTrue(ex.getReason().contains("khong hop le hoac chu ky khong dung"));
    }

    @Test
    @DisplayName("Not-before (nbf) token in future fails verification (401)")
    void testNotBeforeInFuture_Rejected() throws Exception {
        String token = createSignedToken(
                trustedPrivateKey,
                "key-trusted-01",
                "https://accounts.google.com",
                CLIENT_ID,
                null,
                "sub-nbf",
                "nbf@gmail.com",
                true,
                Instant.now(),
                Instant.now().plusSeconds(3600),
                Instant.now().plusSeconds(600), // nbf 10 mins in future
                null
        );

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> verifier.verify(token));
        assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatusCode());
    }

    @Test
    @DisplayName("Unverified email (email_verified=false) returns 400 BAD_REQUEST")
    void testUnverifiedEmail_Rejected() throws Exception {
        String token = createSignedToken(
                trustedPrivateKey,
                "key-trusted-01",
                "https://accounts.google.com",
                CLIENT_ID,
                null,
                "sub-unverified",
                "unverified@gmail.com",
                false,
                Instant.now().minusSeconds(10),
                Instant.now().plusSeconds(3600),
                null,
                null
        );

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> verifier.verify(token));
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        assertTrue(ex.getReason().contains("Email Google chua duoc xac minh"));
    }

    @Test
    @DisplayName("Missing subject (sub) returns 401 UNAUTHORIZED")
    void testMissingSubject_Rejected() throws Exception {
        String token = createSignedToken(
                trustedPrivateKey,
                "key-trusted-01",
                "https://accounts.google.com",
                CLIENT_ID,
                null,
                null, // no sub
                "nosub@gmail.com",
                true,
                Instant.now().minusSeconds(10),
                Instant.now().plusSeconds(3600),
                null,
                null
        );

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> verifier.verify(token));
        assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatusCode());
        assertTrue(ex.getReason().contains("Subject"));
    }

    @Test
    @DisplayName("Oversized token (> 4096 bytes) is rejected with 400 BAD_REQUEST")
    void testOversizedToken_Rejected() {
        String hugeToken = "header." + "A".repeat(4100) + ".signature";

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> verifier.verify(hugeToken));
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        assertTrue(ex.getReason().contains("qua dai"));
    }

    @Test
    @DisplayName("JKU header injection is ignored; token signed by attacker key is still rejected")
    void testJkuHeaderInjection_IgnoredAndRejected() throws Exception {
        // Attacker points jku to their rogue JWKS URL
        URI rogueJku = URI.create("https://attacker.com/jwks.json");
        String token = createSignedToken(
                attackerPrivateKey,
                "key-attacker-01",
                "https://accounts.google.com",
                CLIENT_ID,
                null,
                "sub-jku-exploit",
                "victim@gmail.com",
                true,
                Instant.now().minusSeconds(10),
                Instant.now().plusSeconds(3600),
                null,
                rogueJku
        );

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> verifier.verify(token));
        assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatusCode());
    }
}
