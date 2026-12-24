package com.moneylens.backend.wallet.assignment;

import com.moneylens.backend.category.AuthenticatedUserResolver;
import com.moneylens.backend.config.JwtConfig;
import com.moneylens.backend.config.SecurityConfig;
import com.moneylens.backend.wallet.assignment.TransactionWalletRepository.ExistingAssignmentRow;
import com.moneylens.backend.wallet.assignment.TransactionWalletRepository.TransactionOwnerRow;
import com.moneylens.backend.wallet.assignment.TransactionWalletRepository.TransactionWalletView;
import com.moneylens.backend.wallet.assignment.TransactionWalletRepository.WalletOwnerRow;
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
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

@WebMvcTest(controllers = TransactionWalletController.class, properties = {
        "moneylens.jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "moneylens.jwt.issuer=moneylens-backend"
})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Import({
        SecurityConfig.class,
        JwtConfig.class,
        TransactionWalletService.class,
        AuthenticatedUserResolver.class,
        TransactionWalletExceptionHandler.class,
        TransactionWalletControllerTest.SecurityInfrastructure.class
})
class TransactionWalletControllerTest {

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
    @MockitoBean private TransactionWalletRepository repository;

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
    void jwtRequiredAndInvalidTokensRejected() throws Exception {
        assertEquals(401, mvc.perform(get("/api/v1/finance/transactions/10/wallet")).andReturn().getResponse().getStatus());
        assertEquals(401, mvc.perform(put("/api/v1/finance/transactions/10/wallet")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"walletId\":1}"))
                .andReturn().getResponse().getStatus());
        assertEquals(401, mvc.perform(delete("/api/v1/finance/transactions/10/wallet")).andReturn().getResponse().getStatus());

        byte[] otherKey = new byte[32];
        Arrays.fill(otherKey, (byte) 42);
        var otherSigner = new JwtConfig().jwtEncoder(new SecretKeySpec(otherKey, "HmacSHA256"));
        for (String bad : List.of(
                "invalid-token",
                token(encoder, "101", "moneylens-backend", Instant.now().minusSeconds(3600)),
                token(otherSigner, "101", "moneylens-backend", Instant.now().plusSeconds(1800)),
                token(encoder, "101", "wrong-issuer", Instant.now().plusSeconds(1800)),
                validToken("not-a-user")
        )) {
            assertEquals(401, mvc.perform(get("/api/v1/finance/transactions/10/wallet")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + bad))
                    .andReturn().getResponse().getStatus());
        }
        verifyNoInteractions(repository);
    }

    @Test
    void getUnassignedPutAssignAndDeleteUnassignWorkWithSanitizedValidation() throws Exception {
        when(repository.findActiveTransactionWalletView(50L, 101L)).thenReturn(
                Optional.of(new TransactionWalletView(50L, null, null, null, null, null, null)),
                Optional.of(new TransactionWalletView(50L, 7L, "Tiền mặt", "CASH", true, NOW, NOW))
        );

        var unassigned = mvc.perform(get("/api/v1/finance/transactions/50/wallet")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("101")))
                .andReturn().getResponse();
        assertEquals(200, unassigned.getStatus());
        assertTrue(unassigned.getContentAsString().contains("\"assigned\":false"));
        assertTrue(unassigned.getContentAsString().contains("\"walletId\":null"));

        when(repository.lockUser(101L)).thenReturn(true);
        when(repository.findWalletForUpdate(7L)).thenReturn(Optional.of(new WalletOwnerRow(7L, 101L, "Tiền mặt", "CASH", true)));
        when(repository.findTransactionForUpdate(50L)).thenReturn(Optional.of(new TransactionOwnerRow(50L, 101L, false)));
        when(repository.findAssignment(50L)).thenReturn(
                Optional.empty(),
                Optional.of(new ExistingAssignmentRow(50L, 7L, 101L))
        );
        when(repository.insertAssignment(50L, 7L, 101L)).thenReturn(1);

        var assigned = mvc.perform(put("/api/v1/finance/transactions/50/wallet")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("101"))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"walletId\":7}"))
                .andReturn().getResponse();
        assertEquals(200, assigned.getStatus());
        assertTrue(assigned.getContentAsString().contains("\"assigned\":true"));
        assertTrue(assigned.getContentAsString().contains("\"walletId\":7"));
        assertFalse(assigned.getContentAsString().contains("\"userId\""));

        when(repository.deleteAssignment(50L, 101L)).thenReturn(1);
        var deleted = mvc.perform(delete("/api/v1/finance/transactions/50/wallet")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("101")))
                .andReturn().getResponse();
        assertEquals(204, deleted.getStatus());

        for (String badJson : List.of(
                "{}",
                "{\"walletId\":0}",
                "{\"walletId\":-5}",
                "{\"walletId\":7,\"userId\":777123456}"
        )) {
            var bad = mvc.perform(put("/api/v1/finance/transactions/50/wallet")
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
    void crossUserTransactionAndWalletReturn404WithoutDataLeakage() throws Exception {
        when(repository.findActiveTransactionWalletView(66L, 101L)).thenReturn(Optional.empty());
        when(repository.lockUser(101L)).thenReturn(true);
        when(repository.findWalletForUpdate(99L)).thenReturn(
                Optional.of(new WalletOwnerRow(99L, 777123456L, "Secret Foreign Wallet", "BANK", true)));
        when(repository.findWalletForUpdate(7L)).thenReturn(
                Optional.of(new WalletOwnerRow(7L, 101L, "Own Wallet", "CASH", true)));
        when(repository.findTransactionForUpdate(66L)).thenReturn(
                Optional.of(new TransactionOwnerRow(66L, 777123456L, false)));

        var getForeignTx = mvc.perform(get("/api/v1/finance/transactions/66/wallet")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("101")))
                .andReturn().getResponse();
        assertEquals(404, getForeignTx.getStatus());
        assertFalse(getForeignTx.getContentAsString().contains("777123456"));

        var putForeignWallet = mvc.perform(put("/api/v1/finance/transactions/50/wallet")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("101"))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"walletId\":99}"))
                .andReturn().getResponse();
        assertEquals(404, putForeignWallet.getStatus());
        assertFalse(putForeignWallet.getContentAsString().contains("Secret"));
        assertFalse(putForeignWallet.getContentAsString().contains("777123456"));

        var putForeignTx = mvc.perform(put("/api/v1/finance/transactions/66/wallet")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("101"))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"walletId\":7}"))
                .andReturn().getResponse();
        assertEquals(404, putForeignTx.getStatus());

        var deleteForeignTx = mvc.perform(delete("/api/v1/finance/transactions/66/wallet")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("101")))
                .andReturn().getResponse();
        assertEquals(404, deleteForeignTx.getStatus());
        verify(repository, never()).insertAssignment(anyLong(), anyLong(), anyLong());
        verify(repository, never()).deleteAssignment(anyLong(), anyLong());
    }
}
