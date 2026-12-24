package com.moneylens.backend.wallet.balance;

import com.moneylens.backend.category.AuthenticatedUserResolver;
import com.moneylens.backend.config.JwtConfig;
import com.moneylens.backend.config.SecurityConfig;
import com.moneylens.backend.wallet.WalletController;
import com.moneylens.backend.wallet.WalletExceptionHandler;
import com.moneylens.backend.wallet.WalletRepository;
import com.moneylens.backend.wallet.WalletRepository.WalletRow;
import com.moneylens.backend.wallet.WalletService;
import com.moneylens.backend.wallet.balance.WalletBalanceRepository.WalletBalanceAggregateRow;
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
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

@WebMvcTest(controllers = {WalletController.class, WalletBalanceController.class}, properties = {
        "moneylens.jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "moneylens.jwt.issuer=moneylens-backend"
})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Import({
        SecurityConfig.class,
        JwtConfig.class,
        WalletService.class,
        WalletBalanceService.class,
        AuthenticatedUserResolver.class,
        WalletExceptionHandler.class,
        WalletBalanceControllerTest.SecurityInfrastructure.class
})
class WalletBalanceControllerTest {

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
    @MockitoBean private WalletRepository walletRepository;
    @MockitoBean private WalletBalanceRepository walletBalanceRepository;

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
        assertEquals(401, mvc.perform(get("/api/v1/finance/wallets/balances")).andReturn().getResponse().getStatus());
        assertEquals(401, mvc.perform(get("/api/v1/finance/wallets/1/balance")).andReturn().getResponse().getStatus());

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
            assertEquals(401, mvc.perform(get("/api/v1/finance/wallets/balances")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + badToken))
                    .andReturn().getResponse().getStatus());
            assertEquals(401, mvc.perform(get("/api/v1/finance/wallets/1/balance")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + badToken))
                    .andReturn().getResponse().getStatus());
        }
        verifyNoInteractions(walletRepository, walletBalanceRepository);
    }

    @Test
    void routesHaveZeroAmbiguityBetweenBalancesWalletIdAndWalletIdBalance() throws Exception {
        when(walletBalanceRepository.findWalletBalancesByUserId(101L, true)).thenReturn(List.of(
                new WalletBalanceAggregateRow(1L, "Tiền mặt", "CASH", 500000L, true, true,
                        new BigDecimal("200000.00"), new BigDecimal("50000.00"), 0L, 2L,
                        BigDecimal.ZERO, BigDecimal.ZERO)
        ));
        when(walletBalanceRepository.findWalletBalanceByIdAndUserId(1L, 101L)).thenReturn(Optional.of(
                new WalletBalanceAggregateRow(1L, "Tiền mặt", "CASH", 500000L, true, true,
                        new BigDecimal("200000.00"), new BigDecimal("50000.00"), 0L, 2L,
                        BigDecimal.ZERO, BigDecimal.ZERO)
        ));
        when(walletRepository.findByIdAndUserId(1L, 101L)).thenReturn(Optional.of(
                new WalletRow(1L, 101L, null, "Tiền mặt", "CASH", 500000L, "wallet", true, true, NOW, NOW)
        ));

        var balancesRes = mvc.perform(get("/api/v1/finance/wallets/balances")
                .param("userId", "202")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("101")))
                .andReturn().getResponse();
        assertEquals(200, balancesRes.getStatus());
        assertEquals("no-store", balancesRes.getHeader(HttpHeaders.CACHE_CONTROL));
        assertTrue(balancesRes.getContentAsString().contains("\"totalCurrentBalance\":650000"));
        verify(walletBalanceRepository).findWalletBalancesByUserId(101L, true);
        verify(walletBalanceRepository, never()).findWalletBalancesByUserId(eq(202L), anyBoolean());

        var singleBalanceRes = mvc.perform(get("/api/v1/finance/wallets/1/balance")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("101")))
                .andReturn().getResponse();
        assertEquals(200, singleBalanceRes.getStatus());
        assertEquals("no-store", singleBalanceRes.getHeader(HttpHeaders.CACHE_CONTROL));
        assertTrue(singleBalanceRes.getContentAsString().contains("\"currentBalance\":650000"));
        assertFalse(singleBalanceRes.getContentAsString().contains("\"userId\""));

        // Existing Wallet CRUD GET /{walletId} still matches WalletController without currentBalance
        var crudRes = mvc.perform(get("/api/v1/finance/wallets/1")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("101")))
                .andReturn().getResponse();
        assertEquals(200, crudRes.getStatus());
        assertFalse(crudRes.getContentAsString().contains("\"currentBalance\""));
    }

    @Test
    void invalidPathParametersAndForeignWalletErrorsAreSanitized() throws Exception {
        when(walletBalanceRepository.findWalletBalanceByIdAndUserId(99L, 101L)).thenReturn(Optional.empty());

        var badId = mvc.perform(get("/api/v1/finance/wallets/abc/balance")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("101")))
                .andReturn().getResponse();
        assertEquals(400, badId.getStatus());
        assertEquals("no-store", badId.getHeader(HttpHeaders.CACHE_CONTROL));
        assertTrue(badId.getContentAsString().contains("/api/v1/finance/wallets/{walletId}/balance"));
        assertFalse(badId.getContentAsString().contains("abc"));

        var badParam = mvc.perform(get("/api/v1/finance/wallets/balances")
                .param("includeArchived", "not-bool")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("101")))
                .andReturn().getResponse();
        assertEquals(400, badParam.getStatus());
        assertTrue(badParam.getContentAsString().contains("/api/v1/finance/wallets/balances"));

        var notFound = mvc.perform(get("/api/v1/finance/wallets/99/balance")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("101")))
                .andReturn().getResponse();
        assertEquals(404, notFound.getStatus());
        assertTrue(notFound.getContentAsString().contains("Wallet not found"));
    }
}
