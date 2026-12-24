package com.moneylens.backend.transaction;

import com.moneylens.backend.config.JwtConfig;
import com.moneylens.backend.config.SecurityConfig;
import com.moneylens.backend.transaction.dto.TransactionResponse;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.http.HttpHeaders;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

// Uses the production security chain and decoder with a public test-only key.
// No DataSource, database connection, real account or real token is used.
@WebMvcTest(controllers = TransactionController.class, properties = {
        "moneylens.jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "moneylens.jwt.issuer=moneylens-backend"
})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Import({ SecurityConfig.class, JwtConfig.class, TransactionService.class,
        TransactionControllerTest.SecurityInfrastructure.class })
class TransactionControllerTest {
    @TestConfiguration(proxyBeanMethods = false)
    @EnableWebSecurity
    static class SecurityInfrastructure {
        @org.springframework.context.annotation.Bean
        com.moneylens.backend.auth.session.SessionMode sessionMode() {
            return new com.moneylens.backend.auth.session.SessionMode(false);
        }
        @org.springframework.context.annotation.Bean
        com.moneylens.backend.auth.session.SessionRepository sessionRepository() {
            return org.mockito.Mockito.mock(com.moneylens.backend.auth.session.SessionRepository.class);
        }
        @org.springframework.context.annotation.Bean
        java.time.Clock sessionClock() {
            return java.time.Clock.systemUTC();
        }
    }
    @Autowired private MockMvc mvc;
    @Autowired private JwtEncoder encoder;
    @MockitoBean private TransactionRepository repository;

    @org.junit.jupiter.api.BeforeEach
    void stubUserLock() {
        when(repository.lockUser(anyLong())).thenReturn(true);
    }

    private String token(JwtEncoder signer, String subject, String issuer, Instant expiry) {
        var claims = JwtClaimsSet.builder().issuer(issuer).subject(subject)
                .issuedAt(Instant.now().minusSeconds(7200)).expiresAt(expiry).build();
        return signer.encode(JwtEncoderParameters.from(
                JwsHeader.with(MacAlgorithm.HS256).type("JWT").build(), claims)).getTokenValue();
    }

    private String validToken(String subject) {
        return token(encoder, subject, "moneylens-backend", Instant.now().plusSeconds(1800));
    }

    @Test
    void missingJwtReturns401BeforeRepository() throws Exception {
        assertEquals(401, mvc.perform(get("/api/transactions")).andReturn().getResponse().getStatus());
        verifyNoInteractions(repository);
    }

    @Test
    void malformedExpiredWrongSignatureAndWrongIssuerReturn401() throws Exception {
        byte[] otherKey = new byte[32];
        java.util.Arrays.fill(otherKey, (byte) 42);
        var otherSigner = new JwtConfig().jwtEncoder(new SecretKeySpec(otherKey, "HmacSHA256"));
        List<String> invalidTokens = List.of(
                "invalid-test-token",
                token(encoder, "7", "moneylens-backend", Instant.now().minusSeconds(3600)),
                token(otherSigner, "7", "moneylens-backend", Instant.now().plusSeconds(1800)),
                token(encoder, "7", "wrong-issuer", Instant.now().plusSeconds(1800)));
        for (String value : invalidTokens) {
            var response = mvc.perform(get("/api/transactions")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + value)).andReturn().getResponse();
            assertEquals(401, response.getStatus());
        }
        verifyNoInteractions(repository);
    }

    @Test
    void validJwtWithNoTransactionsReturns200AndEmptyArray() throws Exception {
        when(repository.findByUserId(7)).thenReturn(List.of());
        var response = mvc.perform(get("/api/transactions")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("7")))
                .andReturn().getResponse();
        assertEquals(200, response.getStatus());
        assertEquals("[]", response.getContentAsString());
        verify(repository).findByUserId(7);
    }

    @Test
    void queryParameterCannotSelectAnotherUsersTransactions() throws Exception {
        var ownRow = new TransactionResponse(123, null, "EXPENSE", "Lunch",
                new BigDecimal("1234567890123.45"), null,
                LocalDateTime.of(2026, 11, 21, 16, 30, 45), null, "MANUAL");
        when(repository.findByUserId(7)).thenReturn(List.of(ownRow));
        var response = mvc.perform(get("/api/transactions").param("userId", "8")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("7")))
                .andReturn().getResponse();
        assertEquals(200, response.getStatus());
        String json = response.getContentAsString();
        assertTrue(json.contains("\"transactionId\":123"));
        assertTrue(json.contains("\"amount\":1234567890123.45"));
        assertTrue(json.contains("\"transactionDate\":\"2026-11-21T16:30:45\""));
        assertTrue(json.contains("\"categoryId\":null"));
        verify(repository).findByUserId(7);
        verify(repository, never()).findByUserId(8);
        verifyNoMoreInteractions(repository);
    }

    @Test
    void anotherSubjectUsesItsOwnRepositoryScope() throws Exception {
        when(repository.findByUserId(8)).thenReturn(List.of());
        var response = mvc.perform(get("/api/transactions").param("userId", "7")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("8")))
                .andReturn().getResponse();
        assertEquals(200, response.getStatus());
        assertEquals("[]", response.getContentAsString());
        verify(repository).findByUserId(8);
        verify(repository, never()).findByUserId(7);
    }

    @Test
    void signedJwtWithInvalidUserSubjectReturns401() throws Exception {
        var response = mvc.perform(get("/api/transactions")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("not-a-user")))
                .andReturn().getResponse();
        assertEquals(401, response.getStatus());
        verifyNoInteractions(repository);
    }

    @Test
    void getDetailRequiresAuthentication() throws Exception {
        assertEquals(401, mvc.perform(get("/api/transactions/123")).andReturn().getResponse().getStatus());
        verifyNoInteractions(repository);
    }

    @Test
    void getDetailReturns200ForOwnedTransaction() throws Exception {
        var row = new TransactionResponse(123, null, "EXPENSE", "Lunch",
                new BigDecimal("35000.00"), null,
                LocalDateTime.of(2026, 11, 21, 16, 30, 45), null, "MANUAL");
        when(repository.findByIdAndUserId(123, 7)).thenReturn(java.util.Optional.of(row));
        var response = mvc.perform(get("/api/transactions/123")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("7")))
                .andReturn().getResponse();
        assertEquals(200, response.getStatus());
        assertTrue(response.getContentAsString().contains("\"transactionId\":123"));
        assertTrue(response.getContentAsString().contains("\"title\":\"Lunch\""));
        verify(repository).findByIdAndUserId(123, 7);
    }

    @Test
    void getDetailReturns404ForNonexistentOrForeignTransaction() throws Exception {
        when(repository.findByIdAndUserId(999, 7)).thenReturn(java.util.Optional.empty());
        var response = mvc.perform(get("/api/transactions/999")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("7")))
                .andReturn().getResponse();
        assertEquals(404, response.getStatus());
        verify(repository).findByIdAndUserId(999, 7);
    }

    @Test
    void putRequiresAuthentication() throws Exception {
        String body = """
                {"transactionType":"EXPENSE","title":"Dinner","amount":50000.00,
                 "transactionDate":"2026-11-21T18:30:00","categoryId":null,"note":null}
                """;
        var response = mvc.perform(put("/api/transactions/123")
                .contentType("application/json").content(body))
                .andReturn().getResponse();
        assertEquals(401, response.getStatus());
        verifyNoInteractions(repository);
    }

    @Test
    void putReturns200ForValidManualUpdate() throws Exception {
        var updated = new TransactionResponse(123, null, "EXPENSE", "Dinner",
                new BigDecimal("50000.00"), null,
                LocalDateTime.of(2026, 11, 21, 18, 30, 0), null, "MANUAL");
        when(repository.findExistingForUpdate(123, 7)).thenReturn(
                java.util.Optional.of(new TransactionRepository.ExistingTransactionForUpdate("MANUAL")));
        when(repository.updateManual(eq(123L), eq(7L), any())).thenReturn(1);
        when(repository.findByIdAndUserId(123, 7)).thenReturn(java.util.Optional.of(updated));

        String body = """
                {"transactionType":"EXPENSE","title":"Dinner","amount":50000.00,
                 "transactionDate":"2026-11-21T18:30:00","categoryId":null,"note":null}
                """;
        var response = mvc.perform(put("/api/transactions/123")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("7"))
                .contentType("application/json").content(body))
                .andReturn().getResponse();
        assertEquals(200, response.getStatus());
        assertTrue(response.getContentAsString().contains("\"title\":\"Dinner\""));
        assertTrue(response.getContentAsString().contains("\"amount\":50000.00"));
        verify(repository).findExistingForUpdate(123, 7);
        verify(repository).updateManual(eq(123L), eq(7L), any());
        verify(repository).findByIdAndUserId(123, 7);
    }

    @Test
    void putReturns400ForInvalidPayload() throws Exception {
        String invalidBody = """
                {"transactionType":"INVALID","title":"","amount":-1,
                 "transactionDate":"2026-11-21T18:30:00","categoryId":null,"note":null}
                """;
        var response = mvc.perform(put("/api/transactions/123")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("7"))
                .contentType("application/json").content(invalidBody))
                .andReturn().getResponse();
        assertEquals(400, response.getStatus());
        verifyNoInteractions(repository);
    }

    @Test
    void deleteRequiresAuthentication() throws Exception {
        assertEquals(401, mvc.perform(delete("/api/transactions/123")).andReturn().getResponse().getStatus());
        verifyNoInteractions(repository);
    }

    @Test
    void deleteReturns204ForOwnedTransaction() throws Exception {
        when(repository.softDelete(123, 7)).thenReturn(1);
        var response = mvc.perform(delete("/api/transactions/123")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("7")))
                .andReturn().getResponse();
        assertEquals(204, response.getStatus());
        verify(repository).softDelete(123, 7);
    }

    @Test
    void deleteReturns404ForNonexistentOrForeignTransaction() throws Exception {
        when(repository.softDelete(999, 7)).thenReturn(0);
        var response = mvc.perform(delete("/api/transactions/999")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("7")))
                .andReturn().getResponse();
        assertEquals(404, response.getStatus());
        verify(repository).softDelete(999, 7);
    }
}
