package com.moneylens.backend.auth.google;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.web.server.ResponseStatusException;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class GoogleJwksServerRegressionTest {

    private static final String CLIENT_ID = "moneylens-web-test.apps.googleusercontent.com";
    private static final String ANDROID_AZP = "moneylens-android-client.apps.googleusercontent.com";

    private static HttpServer jwksHttpServer;
    private static String jwksServerUri;
    private static final AtomicReference<JWKSet> currentJwkSet = new AtomicReference<>();

    private static RSAKey rsaKey1;
    private static RSAKey rsaKey2;
    private static RSAKey rsaKey3;
    private static RSAKey attackerKey;

    private GoogleAuthProperties properties;
    private NimbusGoogleTokenVerifier verifier;

    @BeforeAll
    static void startLocalJwksServer() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048);

        KeyPair kp1 = kpg.generateKeyPair();
        rsaKey1 = new RSAKey.Builder((RSAPublicKey) kp1.getPublic())
                .privateKey((RSAPrivateKey) kp1.getPrivate())
                .keyUse(KeyUse.SIGNATURE)
                .algorithm(JWSAlgorithm.RS256)
                .keyID("key-alpha")
                .build();

        KeyPair kp2 = kpg.generateKeyPair();
        rsaKey2 = new RSAKey.Builder((RSAPublicKey) kp2.getPublic())
                .privateKey((RSAPrivateKey) kp2.getPrivate())
                .keyUse(KeyUse.SIGNATURE)
                .algorithm(JWSAlgorithm.RS256)
                .keyID("key-beta")
                .build();

        KeyPair kp3 = kpg.generateKeyPair();
        rsaKey3 = new RSAKey.Builder((RSAPublicKey) kp3.getPublic())
                .privateKey((RSAPrivateKey) kp3.getPrivate())
                .keyUse(KeyUse.SIGNATURE)
                .algorithm(JWSAlgorithm.RS256)
                .keyID("key-gamma")
                .build();

        KeyPair kpAttacker = kpg.generateKeyPair();
        attackerKey = new RSAKey.Builder((RSAPublicKey) kpAttacker.getPublic())
                .privateKey((RSAPrivateKey) kpAttacker.getPrivate())
                .keyUse(KeyUse.SIGNATURE)
                .algorithm(JWSAlgorithm.RS256)
                .keyID("key-rogue")
                .build();

        currentJwkSet.set(new JWKSet(List.of(rsaKey1.toPublicJWK(), rsaKey2.toPublicJWK())));

        jwksHttpServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        jwksHttpServer.createContext("/certs", exchange -> {
            byte[] response = currentJwkSet.get().toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(response);
            }
        });
        jwksHttpServer.start();

        int port = jwksHttpServer.getAddress().getPort();
        jwksServerUri = "http://127.0.0.1:" + port + "/certs";
    }

    @AfterAll
    static void stopLocalJwksServer() {
        if (jwksHttpServer != null) {
            jwksHttpServer.stop(0);
        }
    }

    @BeforeEach
    void setUp() {
        currentJwkSet.set(new JWKSet(List.of(rsaKey1.toPublicJWK(), rsaKey2.toPublicJWK())));

        properties = new GoogleAuthProperties();
        properties.setEnabled(true);
        properties.setClientId(CLIENT_ID);
        properties.setAllowedAzp(List.of(ANDROID_AZP));
        properties.setJwkSetUri(jwksServerUri);
        properties.setClockSkewSeconds(60);
        properties.validate();

        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(jwksServerUri)
                .jwsAlgorithm(org.springframework.security.oauth2.jose.jws.SignatureAlgorithm.RS256)
                .build();
        verifier = new NimbusGoogleTokenVerifier(decoder, properties);
    }

    private String buildToken(
            RSAKey key,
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
            URI jkuHeader,
            URI x5uHeader
    ) throws Exception {
        JWSHeader.Builder headerBuilder = new JWSHeader.Builder(JWSAlgorithm.RS256);
        if (kid != null) headerBuilder.keyID(kid);
        if (jkuHeader != null) headerBuilder.jwkURL(jkuHeader);
        if (x5uHeader != null) headerBuilder.x509CertURL(x5uHeader);

        JWTClaimsSet.Builder claimsBuilder = new JWTClaimsSet.Builder();
        if (issuer != null) claimsBuilder.issuer(issuer);
        if (audience != null) claimsBuilder.audience(audience);
        if (azp != null) claimsBuilder.claim("azp", azp);
        if (subject != null) claimsBuilder.subject(subject);
        if (email != null) claimsBuilder.claim("email", email);
        if (emailVerified != null) claimsBuilder.claim("email_verified", emailVerified);
        claimsBuilder.claim("name", "JWKS Regression User");

        if (issueTime != null) claimsBuilder.issueTime(Date.from(issueTime));
        if (expirationTime != null) claimsBuilder.expirationTime(Date.from(expirationTime));
        if (notBeforeTime != null) claimsBuilder.notBeforeTime(Date.from(notBeforeTime));

        SignedJWT signedJWT = new SignedJWT(headerBuilder.build(), claimsBuilder.build());
        signedJWT.sign(new RSASSASigner(key.toRSAPrivateKey()));
        return signedJWT.serialize();
    }

    private String buildValidTokenWithKey(RSAKey key, String kid) throws Exception {
        return buildToken(
                key,
                kid,
                "https://accounts.google.com",
                CLIENT_ID,
                null,
                "sub-jwks-" + kid,
                kid + "@example.com",
                true,
                Instant.now().minusSeconds(5),
                Instant.now().plusSeconds(3600),
                null,
                null,
                null
        );
    }

    @Test
    @DisplayName("Valid signature with Key 1 from multi-key JWKS succeeds")
    void testValidSignatureWithKey1_Succeeds() throws Exception {
        String token = buildValidTokenWithKey(rsaKey1, "key-alpha");
        GoogleIdTokenClaims claims = verifier.verify(token);

        assertNotNull(claims);
        assertEquals("sub-jwks-key-alpha", claims.subject());
        assertEquals("key-alpha@example.com", claims.email());
        assertTrue(claims.emailVerified());
    }

    @Test
    @DisplayName("Valid signature with Key 2 from multi-key JWKS succeeds (multiple keys support)")
    void testValidSignatureWithKey2_MultipleKeysInJwks_Succeeds() throws Exception {
        String token = buildValidTokenWithKey(rsaKey2, "key-beta");
        GoogleIdTokenClaims claims = verifier.verify(token);

        assertNotNull(claims);
        assertEquals("sub-jwks-key-beta", claims.subject());
        assertEquals("key-beta@example.com", claims.email());
        assertTrue(claims.emailVerified());
    }

    @Test
    @DisplayName("Non-existent kid in JWKS is rejected with 401 UNAUTHORIZED")
    void testNonExistentKid_Rejected() throws Exception {
        String token = buildValidTokenWithKey(rsaKey1, "unknown-kid-999");

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> verifier.verify(token));
        assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatusCode());
        assertTrue(ex.getReason().contains("khong hop le hoac chu ky khong dung"));
    }

    @Test
    @DisplayName("Attacker signs with rogue key claiming existing kid (key-alpha) is rejected with 401")
    void testAttackerSignatureWithKnownKid_Rejected() throws Exception {
        String token = buildToken(
                attackerKey,
                "key-alpha", // claiming to be key-alpha
                "https://accounts.google.com",
                CLIENT_ID,
                null,
                "sub-attacker",
                "attacker@example.com",
                true,
                Instant.now().minusSeconds(5),
                Instant.now().plusSeconds(3600),
                null,
                null,
                null
        );

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> verifier.verify(token));
        assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatusCode());
    }

    @Test
    @DisplayName("Key rotation: server introduces Key 3 (key-gamma), verifier resolves new key")
    void testKeyRotation_RefreshesCache() throws Exception {
        // Rotate JWKS on server to include key 3
        currentJwkSet.set(new JWKSet(List.of(rsaKey1.toPublicJWK(), rsaKey2.toPublicJWK(), rsaKey3.toPublicJWK())));

        String token = buildValidTokenWithKey(rsaKey3, "key-gamma");
        GoogleIdTokenClaims claims = verifier.verify(token);

        assertNotNull(claims);
        assertEquals("sub-jwks-key-gamma", claims.subject());
        assertEquals("key-gamma@example.com", claims.email());
    }

    @Test
    @DisplayName("Rogue JKU and X5U headers are ignored; attacker token remains rejected (401)")
    void testJkuAndX5uHeaderInjection_Ignored() throws Exception {
        URI rogueJku = URI.create("http://127.0.0.1:9999/rogue-certs");
        URI rogueX5u = URI.create("http://127.0.0.1:9999/rogue-cert.pem");

        String token = buildToken(
                attackerKey,
                "key-rogue",
                "https://accounts.google.com",
                CLIENT_ID,
                null,
                "sub-hacker",
                "hacker@example.com",
                true,
                Instant.now().minusSeconds(5),
                Instant.now().plusSeconds(3600),
                null,
                rogueJku,
                rogueX5u
        );

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> verifier.verify(token));
        assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatusCode());
    }

    @Test
    @DisplayName("Production configuration pointing to untrusted 3rd-party domain is rejected")
    void testUntrustedJwksUriConfiguration_Rejected() {
        GoogleAuthProperties badProps = new GoogleAuthProperties();
        badProps.setEnabled(true);
        badProps.setClientId("valid-client-id.apps.googleusercontent.com");
        badProps.setJwkSetUri("https://evil-untrusted-server.com/oauth2/v3/certs");

        IllegalStateException ex = assertThrows(IllegalStateException.class, badProps::validate);
        assertTrue(ex.getMessage().contains("JWK Set URI phai tro toi may chu Google duoc tin cay"));
    }

    @Test
    @DisplayName("Google JWKS URI without HTTPS protocol is rejected")
    void testNonHttpsGoogleJwksUri_Rejected() {
        GoogleAuthProperties badProps = new GoogleAuthProperties();
        badProps.setEnabled(true);
        badProps.setClientId("valid-client-id.apps.googleusercontent.com");
        badProps.setJwkSetUri("http://www.googleapis.com/oauth2/v3/certs");

        IllegalStateException ex = assertThrows(IllegalStateException.class, badProps::validate);
        assertTrue(ex.getMessage().contains("phai su dung giao thuc HTTPS"));
    }

    @Test
    @DisplayName("Audience mismatch fails verification (401)")
    void testAudienceMismatch_Rejected() throws Exception {
        String token = buildToken(
                rsaKey1,
                "key-alpha",
                "https://accounts.google.com",
                "unmatched-client-id.apps.googleusercontent.com",
                null,
                "sub-mismatch",
                "mismatch@example.com",
                true,
                Instant.now().minusSeconds(5),
                Instant.now().plusSeconds(3600),
                null,
                null,
                null
        );

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> verifier.verify(token));
        assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatusCode());
        assertTrue(ex.getReason().contains("Audience"));
    }

    @Test
    @DisplayName("Issuer mismatch fails verification (401)")
    void testIssuerMismatch_Rejected() throws Exception {
        String token = buildToken(
                rsaKey1,
                "key-alpha",
                "https://rogue-issuer.com",
                CLIENT_ID,
                null,
                "sub-issuer",
                "issuer@example.com",
                true,
                Instant.now().minusSeconds(5),
                Instant.now().plusSeconds(3600),
                null,
                null,
                null
        );

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> verifier.verify(token));
        assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatusCode());
        assertTrue(ex.getReason().contains("Issuer"));
    }

    @Test
    @DisplayName("Expired token fails verification (401)")
    void testExpiredToken_Rejected() throws Exception {
        String token = buildToken(
                rsaKey1,
                "key-alpha",
                "https://accounts.google.com",
                CLIENT_ID,
                null,
                "sub-expired",
                "expired@example.com",
                true,
                Instant.now().minusSeconds(7200),
                Instant.now().minusSeconds(3600),
                null,
                null,
                null
        );

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> verifier.verify(token));
        assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatusCode());
    }

    @Test
    @DisplayName("Token with future not-before (nbf) fails verification (401)")
    void testFutureNotBefore_Rejected() throws Exception {
        String token = buildToken(
                rsaKey1,
                "key-alpha",
                "https://accounts.google.com",
                CLIENT_ID,
                null,
                "sub-future-nbf",
                "future@example.com",
                true,
                Instant.now(),
                Instant.now().plusSeconds(3600),
                Instant.now().plusSeconds(600),
                null,
                null
        );

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> verifier.verify(token));
        assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatusCode());
    }
}
