package com.moneylens.backend.budget;

import com.moneylens.backend.budget.MonthlyBudgetRepository.CategoryLookupRow;
import com.moneylens.backend.budget.MonthlyBudgetRepository.CategoryMonthlyExpenseRow;
import com.moneylens.backend.budget.MonthlyBudgetRepository.MonthlyBudgetRow;
import com.moneylens.backend.budget.MonthlyBudgetRepository.OverallMonthlyExpenseRow;
import com.moneylens.backend.category.AuthenticatedUserResolver;
import com.moneylens.backend.config.JwtConfig;
import com.moneylens.backend.config.SecurityConfig;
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
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@WebMvcTest(controllers = MonthlyBudgetController.class, properties = {
        "moneylens.jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "moneylens.jwt.issuer=moneylens-backend"
})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Import({
        SecurityConfig.class,
        JwtConfig.class,
        MonthlyBudgetService.class,
        AuthenticatedUserResolver.class,
        MonthlyBudgetExceptionHandler.class,
        MonthlyBudgetControllerTest.SecurityInfrastructure.class
})
class MonthlyBudgetControllerTest {

    private static final Instant NOW = Instant.parse("2026-11-29T10:00:00Z");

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
    @Autowired private ObjectMapper json;
    @MockitoBean private MonthlyBudgetRepository repository;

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
        assertEquals(401, mvc.perform(get("/api/v1/finance/budgets")).andReturn().getResponse().getStatus());
        assertEquals(401, mvc.perform(get("/api/v1/finance/budgets/1")).andReturn().getResponse().getStatus());
        assertEquals(401, mvc.perform(get("/api/v1/finance/budgets/summary?month=2026-11")).andReturn().getResponse().getStatus());
        assertEquals(401, mvc.perform(post("/api/v1/finance/budgets")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"month\":\"2026-11\",\"limitAmount\":1000000}"))
                .andReturn().getResponse().getStatus());
        assertEquals(401, mvc.perform(put("/api/v1/finance/budgets/1")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"limitAmount\":1000000}"))
                .andReturn().getResponse().getStatus());
        assertEquals(401, mvc.perform(delete("/api/v1/finance/budgets/1")).andReturn().getResponse().getStatus());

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
            assertEquals(401, mvc.perform(get("/api/v1/finance/budgets/summary?month=2026-11")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + badToken))
                    .andReturn().getResponse().getStatus());
            assertEquals(401, mvc.perform(post("/api/v1/finance/budgets")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + badToken)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"month\":\"2026-11\",\"limitAmount\":1000000}"))
                    .andReturn().getResponse().getStatus());
        }
        verifyNoInteractions(repository);
    }

    @Test
    void crudSummaryAndSanitizedErrorResponsesEnforcedWithoutUserIdExposure() throws Exception {
        when(repository.lockUser(101L)).thenReturn(true);
        when(repository.findCategoryByIdForUpdate(10L))
                .thenReturn(Optional.of(new CategoryLookupRow(10L, null, "Food", "EXPENSE", true)));
        when(repository.findByUserIdAndMonthAndScope(101L, "2026-11", "CAT:10"))
                .thenReturn(Optional.empty());
        when(repository.insertBudget(101L, "2026-11", 10L, 0L, 1500000L, "Groceries"))
                .thenReturn(9L);
        var row = new MonthlyBudgetRow(9L, 101L, "2026-11", 10L, "Food", "EXPENSE", true, true, 1500000L, "Groceries", NOW, NOW);
        when(repository.findByIdAndUserId(9L, 101L)).thenReturn(Optional.of(row));
        when(repository.findByUserId(101L, "2026-11")).thenReturn(List.of(row));
        when(repository.findOverallMonthlyExpense(eq(101L), any(), any()))
                .thenReturn(new OverallMonthlyExpenseRow(new BigDecimal("1200000.00"), BigDecimal.ZERO, 0L, 0L, 2L));
        when(repository.findCategoryMonthlyExpenses(eq(101L), any(), any()))
                .thenReturn(List.of(new CategoryMonthlyExpenseRow(10L, new BigDecimal("1200000.00"), 0L, 2L)));

        var createRes = mvc.perform(post("/api/v1/finance/budgets")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("101"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"month\":\"2026-11\",\"categoryId\":10,\"limitAmount\":1500000,\"note\":\"Groceries\"}"))
                .andReturn().getResponse();
        assertEquals(201, createRes.getStatus());
        assertEquals("no-store", createRes.getHeader(HttpHeaders.CACHE_CONTROL));
        var createdJson = json.readTree(createRes.getContentAsString());
        assertEquals(9L, createdJson.get("budgetId").asLong());
        assertFalse(createdJson.has("userId"));

        var summaryRes = mvc.perform(get("/api/v1/finance/budgets/summary?month=2026-11")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("101")))
                .andReturn().getResponse();
        assertEquals(200, summaryRes.getStatus());
        var summaryJson = json.readTree(summaryRes.getContentAsString());
        assertEquals(1200000L, summaryJson.get("totalExpense").asLong());
        assertEquals(80L, summaryJson.get("categoryBudgets").get(0).get("usagePercent").asLong());
        assertTrue(summaryJson.get("categoryBudgets").get(0).get("nearLimit").asBoolean());
        assertFalse(summaryJson.has("userId"));

        // Unknown JSON field rejected cleanly with sanitized 400
        var unknownFieldRes = mvc.perform(post("/api/v1/finance/budgets")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("101"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"month\":\"2026-11\",\"limitAmount\":1000,\"userId\":202}"))
                .andReturn().getResponse();
        assertEquals(400, unknownFieldRes.getStatus());
        var errJson = json.readTree(unknownFieldRes.getContentAsString());
        assertEquals("Invalid budget request", errJson.get("message").asText());
        assertFalse(unknownFieldRes.getContentAsString().contains("userId"));

        // Missing month on summary -> 400
        assertEquals(400, mvc.perform(get("/api/v1/finance/budgets/summary")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("101")))
                .andReturn().getResponse().getStatus());

        // Delete -> 204
        when(repository.deleteBudget(9L, 101L)).thenReturn(1);
        assertEquals(204, mvc.perform(delete("/api/v1/finance/budgets/9")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("101")))
                .andReturn().getResponse().getStatus());
    }
}
