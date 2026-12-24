package com.moneylens.backend.wallet;

import com.moneylens.backend.category.AuthenticatedUserResolver;
import com.moneylens.backend.config.JwtConfig;
import com.moneylens.backend.config.SecurityConfig;
import com.moneylens.backend.wallet.WalletRepository.WalletRow;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

@WebMvcTest(controllers = WalletController.class, properties = {
        "moneylens.jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "moneylens.jwt.issuer=moneylens-backend"
})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Import({
        SecurityConfig.class,
        JwtConfig.class,
        WalletService.class,
        AuthenticatedUserResolver.class,
        WalletExceptionHandler.class,
        WalletControllerTest.SecurityInfrastructure.class
})
class WalletControllerTest {

    private static final Instant NOW = Instant.parse("2026-11-28T12:00:00Z");

    @TestConfiguration(proxyBeanMethods = false)
    @EnableWebSecurity
    static class SecurityInfrastructure {
        @org.springframework.context.annotation.Bean
        com.moneylens.backend.auth.session.SessionMode sessionMode() {
            return new com.moneylens.backend.auth.session.SessionMode(false);
        }

        @org.springframework.context.annotation.Bean
        com.moneylens.backend.auth.session.SessionRepository sessionRepository() {
            return mock(com.moneylens.backend.auth.session.SessionRepository.class);
        }

        @org.springframework.context.annotation.Bean
        java.time.Clock sessionClock() {
            return java.time.Clock.systemUTC();
        }
    }

    @Autowired private MockMvc mvc;
    @Autowired private JwtEncoder encoder;
    @MockitoBean private WalletRepository repository;

    private String token(JwtEncoder signer, String subject, String issuer, Instant expiry) {
        var claims = JwtClaimsSet.builder()
                .issuer(issuer)
                .subject(subject)
                .issuedAt(Instant.now().minusSeconds(7200))
                .expiresAt(expiry)
                .build();
        return signer.encode(JwtEncoderParameters.from(
                JwsHeader.with(MacAlgorithm.HS256).type("JWT").build(),
                claims
        )).getTokenValue();
    }

    private String validToken(String subject) {
        return token(encoder, subject, "moneylens-backend", Instant.now().plusSeconds(1800));
    }

    @Test
    void jwtRequiredForAllWalletEndpoints() throws Exception {
        assertEquals(401, mvc.perform(get("/api/v1/finance/wallets")).andReturn().getResponse().getStatus());
        assertEquals(401, mvc.perform(get("/api/v1/finance/wallets/1")).andReturn().getResponse().getStatus());
        assertEquals(401, mvc.perform(post("/api/v1/finance/wallets")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Cash\",\"kind\":\"CASH\",\"openingBalance\":1000}"))
                .andReturn().getResponse().getStatus());
        assertEquals(401, mvc.perform(put("/api/v1/finance/wallets/1")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Cash\",\"kind\":\"CASH\",\"openingBalance\":1000}"))
                .andReturn().getResponse().getStatus());
        assertEquals(401, mvc.perform(patch("/api/v1/finance/wallets/1/archive")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"archived\":true}"))
                .andReturn().getResponse().getStatus());
        assertEquals(401, mvc.perform(patch("/api/v1/finance/wallets/1/default"))
                .andReturn().getResponse().getStatus());
        verifyNoInteractions(repository);
    }

    @Test
    void invalidJwtRejectedBeforeService() throws Exception {
        byte[] otherKey = new byte[32];
        Arrays.fill(otherKey, (byte) 42);
        var otherSigner = new JwtConfig().jwtEncoder(new SecretKeySpec(otherKey, "HmacSHA256"));
        List<String> invalidTokens = List.of(
                "invalid-test-token",
                token(encoder, "101", "moneylens-backend", Instant.now().minusSeconds(3600)),
                token(otherSigner, "101", "moneylens-backend", Instant.now().plusSeconds(1800)),
                token(encoder, "101", "wrong-issuer", Instant.now().plusSeconds(1800))
        );
        for (String value : invalidTokens) {
            assertEquals(401, mvc.perform(get("/api/v1/finance/wallets")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + value))
                    .andReturn().getResponse().getStatus());
        }
        assertEquals(401, mvc.perform(get("/api/v1/finance/wallets")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("not-a-user")))
                .andReturn().getResponse().getStatus());
        verifyNoInteractions(repository);
    }

    @Test
    void listAndGetScopeToAuthenticatedUserWithoutExposingUserIdOrCurrentBalance() throws Exception {
        when(repository.findByUserId(101L, true)).thenReturn(List.of(
                new WalletRow(1L, 101L, null, "Tiền mặt", "CASH", 500000L, "wallet", true, true, NOW, NOW),
                new WalletRow(2L, 101L, "11111111-1111-4111-8111-111111111111", "Ví cũ", "EWALLET", 0L, "other", false, false, NOW, NOW)
        ));
        when(repository.findByIdAndUserId(1L, 101L)).thenReturn(Optional.of(
                new WalletRow(1L, 101L, null, "Tiền mặt", "CASH", 500000L, "wallet", true, true, NOW, NOW)
        ));

        var listRes = mvc.perform(get("/api/v1/finance/wallets")
                .param("userId", "888")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("101")))
                .andReturn().getResponse();
        assertEquals(200, listRes.getStatus());
        String listBody = listRes.getContentAsString();
        assertTrue(listBody.contains("\"walletId\":1"));
        assertTrue(listBody.contains("\"defaultWallet\":true"));
        assertTrue(listBody.contains("\"archived\":true"));
        assertFalse(listBody.contains("\"userId\""));
        assertFalse(listBody.contains("\"currentBalance\""));
        verify(repository).findByUserId(101L, true);
        verify(repository, never()).findByUserId(eq(888L), anyBoolean());

        var getRes = mvc.perform(get("/api/v1/finance/wallets/1")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("101")))
                .andReturn().getResponse();
        assertEquals(200, getRes.getStatus());
        assertTrue(getRes.getContentAsString().contains("\"openingBalance\":500000"));
    }

    @Test
    void createValidatesFractionalNegativeExcessiveAndUnknownFieldsSanitized() throws Exception {
        when(repository.lockUser(101L)).thenReturn(true);
        when(repository.findUserWallets(101L)).thenReturn(List.of());
        when(repository.insertWallet(101L, null, "Ngân hàng", "BANK", 2500000L, "wallet", true)).thenReturn(10L);
        when(repository.findByIdAndUserId(10L, 101L)).thenReturn(Optional.of(
                new WalletRow(10L, 101L, null, "Ngân hàng", "BANK", 2500000L, "wallet", true, true, NOW, NOW)
        ));

        var created = mvc.perform(post("/api/v1/finance/wallets")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("101"))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Ngân hàng\",\"kind\":\"BANK\",\"openingBalance\":2500000,\"defaultWallet\":true}"))
                .andReturn().getResponse();
        assertEquals(201, created.getStatus());
        assertEquals("false", created.getHeader("Idempotency-Replayed"));
        assertTrue(created.getContentAsString().contains("\"walletId\":10"));

        for (String badJson : List.of(
                "{\"name\":\"Frac\",\"kind\":\"CASH\",\"openingBalance\":100.5}",
                "{\"name\":\"Neg\",\"kind\":\"CASH\",\"openingBalance\":-1}",
                "{\"name\":\"Huge\",\"kind\":\"CASH\",\"openingBalance\":1000000000000000}",
                "{\"name\":\"BadUuid\",\"kind\":\"CASH\",\"openingBalance\":0,\"clientUuid\":\"1-2-3-4-5\"}",
                "{\"name\":\"Hijack\",\"kind\":\"CASH\",\"openingBalance\":0,\"userId\":777123456}"
        )) {
            var bad = mvc.perform(post("/api/v1/finance/wallets")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("101"))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(badJson))
                    .andReturn().getResponse();
            assertEquals(400, bad.getStatus());
            assertEquals("no-store", bad.getHeader(HttpHeaders.CACHE_CONTROL));
            assertFalse(bad.getContentAsString().contains("777123456"));
        }
    }

    @Test
    void foreignWalletAccessDeniedWith404WithoutDataLeakage() throws Exception {
        when(repository.findByIdAndUserId(99L, 101L)).thenReturn(Optional.empty());
        when(repository.lockUser(101L)).thenReturn(true);
        when(repository.findUserWallets(101L)).thenReturn(List.of());
        when(repository.findByIdForUpdate(99L)).thenReturn(Optional.of(
                new WalletRow(99L, 777123456L, null, "Secret User B Wallet", "BANK", 9000000L, "wallet", true, true, NOW, NOW)
        ));

        var getForeign = mvc.perform(get("/api/v1/finance/wallets/99")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("101")))
                .andReturn().getResponse();
        assertEquals(404, getForeign.getStatus());
        assertFalse(getForeign.getContentAsString().contains("Secret"));
        assertFalse(getForeign.getContentAsString().contains("777123456"));

        var putForeign = mvc.perform(put("/api/v1/finance/wallets/99")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("101"))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Hijacked\",\"kind\":\"CASH\",\"openingBalance\":0}"))
                .andReturn().getResponse();
        assertEquals(404, putForeign.getStatus());
        assertFalse(putForeign.getContentAsString().contains("Secret"));

        var archiveForeign = mvc.perform(patch("/api/v1/finance/wallets/99/archive")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("101"))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"archived\":true}"))
                .andReturn().getResponse();
        assertEquals(404, archiveForeign.getStatus());

        var defaultForeign = mvc.perform(patch("/api/v1/finance/wallets/99/default")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("101")))
                .andReturn().getResponse();
        assertEquals(404, defaultForeign.getStatus());
    }
}
