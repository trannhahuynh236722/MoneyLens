package com.moneylens.backend.wallet.transfer;

import com.moneylens.backend.category.AuthenticatedUserResolver;
import com.moneylens.backend.config.JwtConfig;
import com.moneylens.backend.config.SecurityConfig;
import com.moneylens.backend.wallet.balance.WalletBalanceRepository;
import com.moneylens.backend.wallet.balance.WalletBalanceRepository.WalletBalanceAggregateRow;
import com.moneylens.backend.wallet.transfer.WalletTransferRepository.WalletOwnerRow;
import com.moneylens.backend.wallet.transfer.WalletTransferRepository.WalletTransferRow;
import java.math.BigDecimal;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@WebMvcTest(controllers = WalletTransferController.class, properties = {
        "moneylens.jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "moneylens.jwt.issuer=moneylens-backend"
})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Import({
        SecurityConfig.class,
        JwtConfig.class,
        WalletTransferService.class,
        AuthenticatedUserResolver.class,
        WalletTransferExceptionHandler.class,
        WalletTransferControllerTest.SecurityInfrastructure.class
})
class WalletTransferControllerTest {

    private static final Instant NOW = Instant.parse("2026-11-28T15:00:00Z");
    private static final String UUID_1 = "11111111-1111-4111-8111-111111111111";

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
    @MockitoBean private WalletTransferRepository transferRepository;
    @MockitoBean private WalletBalanceRepository balanceRepository;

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
    void jwtRequiredAndInvalidTokensRejectedBeforeService() throws Exception {
        assertEquals(401, mvc.perform(get("/api/v1/finance/wallet-transfers")).andReturn().getResponse().getStatus());
        assertEquals(401, mvc.perform(get("/api/v1/finance/wallet-transfers/1")).andReturn().getResponse().getStatus());
        assertEquals(401, mvc.perform(post("/api/v1/finance/wallet-transfers")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"fromWalletId\":1,\"toWalletId\":2,\"amount\":1000,\"clientUuid\":\"" + UUID_1 + "\"}"))
                .andReturn().getResponse().getStatus());

        byte[] otherKey = new byte[32];
        Arrays.fill(otherKey, (byte) 42);
        var otherSigner = new JwtConfig().jwtEncoder(new SecretKeySpec(otherKey, "HmacSHA256"));
        for (String badToken : List.of(
                "invalid",
                token(encoder, "101", "moneylens-backend", Instant.now().minusSeconds(60)),
                token(otherSigner, "101", "moneylens-backend", Instant.now().plusSeconds(600)),
                token(encoder, "101", "wrong-issuer", Instant.now().plusSeconds(600)),
                validToken("not-a-number")
        )) {
            assertEquals(401, mvc.perform(get("/api/v1/finance/wallet-transfers")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + badToken))
                    .andReturn().getResponse().getStatus());
            assertEquals(401, mvc.perform(post("/api/v1/finance/wallet-transfers")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + badToken)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"fromWalletId\":1,\"toWalletId\":2,\"amount\":1000,\"clientUuid\":\"" + UUID_1 + "\"}"))
                    .andReturn().getResponse().getStatus());
        }
        verifyNoInteractions(transferRepository, balanceRepository);
    }

    @Test
    void createReplayListGetAndNoUserIdExposureVerified() throws Exception {
        when(transferRepository.lockUser(101L)).thenReturn(true);
        when(transferRepository.findWalletForUpdate(1L)).thenReturn(Optional.of(new WalletOwnerRow(1L, 101L, true)));
        when(transferRepository.findWalletForUpdate(2L)).thenReturn(Optional.of(new WalletOwnerRow(2L, 101L, true)));
        when(transferRepository.findByUserIdAndClientUuid(101L, UUID_1)).thenReturn(Optional.empty());
        when(balanceRepository.findWalletBalanceByIdAndUserId(1L, 101L)).thenReturn(Optional.of(
                new WalletBalanceAggregateRow(1L, "Cash", "CASH", 100000L, true, true,
                        BigDecimal.ZERO, BigDecimal.ZERO, 0L, 0L, BigDecimal.ZERO, BigDecimal.ZERO)));
        when(balanceRepository.findWalletBalanceByIdAndUserId(2L, 101L)).thenReturn(Optional.of(
                new WalletBalanceAggregateRow(2L, "Bank", "BANK", 50000L, false, true,
                        BigDecimal.ZERO, BigDecimal.ZERO, 0L, 0L, BigDecimal.ZERO, BigDecimal.ZERO)));
        byte[] hash = WalletTransferFingerprint.v1(101L, 1L, 2L, 25000L, "Top up");
        var savedRow = new WalletTransferRow(88L, 101L, 1L, 2L, 25000L, UUID_1, hash, "Top up", NOW);
        when(transferRepository.insertTransfer(eq(101L), eq(1L), eq(2L), eq(25000L), eq(UUID_1), any(), eq("Top up")))
                .thenReturn(88L);
        when(transferRepository.findByIdAndUserId(88L, 101L)).thenReturn(Optional.of(savedRow));

        var created = mvc.perform(post("/api/v1/finance/wallet-transfers")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("101"))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"fromWalletId\":1,\"toWalletId\":2,\"amount\":25000,\"clientUuid\":\"" + UUID_1 + "\",\"note\":\"Top up\"}"))
                .andReturn().getResponse();
        assertEquals(201, created.getStatus());
        assertEquals("false", created.getHeader("Idempotency-Replayed"));
        assertEquals("no-store", created.getHeader(HttpHeaders.CACHE_CONTROL));
        assertTrue(created.getContentAsString().contains("\"transferId\":88"));
        assertFalse(created.getContentAsString().contains("\"userId\""));

        // Replay returns 200 with Idempotency-Replayed: true
        when(transferRepository.findByUserIdAndClientUuid(101L, UUID_1)).thenReturn(Optional.of(savedRow));
        var replayed = mvc.perform(post("/api/v1/finance/wallet-transfers")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("101"))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"fromWalletId\":1,\"toWalletId\":2,\"amount\":25000,\"clientUuid\":\"" + UUID_1 + "\",\"note\":\"Top up\"}"))
                .andReturn().getResponse();
        assertEquals(200, replayed.getStatus());
        assertEquals("true", replayed.getHeader("Idempotency-Replayed"));
        assertEquals("no-store", replayed.getHeader(HttpHeaders.CACHE_CONTROL));

        // GET list, GET ?walletId=, GET /{transferId}
        when(transferRepository.findByUserId(101L)).thenReturn(List.of(savedRow));
        when(transferRepository.walletExistsForUser(1L, 101L)).thenReturn(true);
        when(transferRepository.findByUserIdAndWalletId(101L, 1L)).thenReturn(List.of(savedRow));

        var listRes = mvc.perform(get("/api/v1/finance/wallet-transfers")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("101"))).andReturn().getResponse();
        assertEquals(200, listRes.getStatus());
        assertEquals("no-store", listRes.getHeader(HttpHeaders.CACHE_CONTROL));
        assertFalse(listRes.getContentAsString().contains("\"userId\""));

        var filteredRes = mvc.perform(get("/api/v1/finance/wallet-transfers")
                .param("walletId", "1")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("101"))).andReturn().getResponse();
        assertEquals(200, filteredRes.getStatus());

        var getRes = mvc.perform(get("/api/v1/finance/wallet-transfers/88")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("101"))).andReturn().getResponse();
        assertEquals(200, getRes.getStatus());
        assertTrue(getRes.getContentAsString().contains("\"amount\":25000"));
    }

    @Test
    void invalidPayloadsUnknownFieldsAndUnexpectedExceptionsAreSanitized() throws Exception {
        var unknownField = mvc.perform(post("/api/v1/finance/wallet-transfers")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("101"))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"fromWalletId\":1,\"toWalletId\":2,\"amount\":1000,\"clientUuid\":\"" + UUID_1 + "\",\"userId\":202}"))
                .andReturn().getResponse();
        assertEquals(400, unknownField.getStatus());
        assertEquals("no-store", unknownField.getHeader(HttpHeaders.CACHE_CONTROL));

        var badPath = mvc.perform(get("/api/v1/finance/wallet-transfers/abc")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("101"))).andReturn().getResponse();
        assertEquals(400, badPath.getStatus());
        assertTrue(badPath.getContentAsString().contains("/api/v1/finance/wallet-transfers/{transferId}"));
        assertFalse(badPath.getContentAsString().contains("abc"));

        when(transferRepository.findByUserId(101L)).thenThrow(new RuntimeException("SELECT secret_sql FROM wallet_transfers"));
        var err = mvc.perform(get("/api/v1/finance/wallet-transfers")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("101"))).andReturn().getResponse();
        assertEquals(500, err.getStatus());
        assertEquals("no-store", err.getHeader(HttpHeaders.CACHE_CONTROL));
        assertTrue(err.getContentAsString().contains("\"Unexpected error\""));
        assertFalse(err.getContentAsString().contains("secret_sql"));
    }
}
