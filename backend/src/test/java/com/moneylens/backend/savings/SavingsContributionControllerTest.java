package com.moneylens.backend.savings;

import com.moneylens.backend.category.AuthenticatedUserResolver;
import com.moneylens.backend.config.JwtConfig;
import com.moneylens.backend.config.SecurityConfig;
import com.moneylens.backend.savings.SavingsContributionRepository.GoalOwnerRow;
import com.moneylens.backend.savings.SavingsContributionRepository.SavingsContributionRow;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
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
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@WebMvcTest(controllers = SavingsContributionController.class, properties = {
        "moneylens.jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "moneylens.jwt.issuer=moneylens-backend"
})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Import({
        SecurityConfig.class,
        JwtConfig.class,
        SavingsContributionService.class,
        AuthenticatedUserResolver.class,
        SavingsGoalExceptionHandler.class,
        SavingsContributionControllerTest.SecurityInfrastructure.class
})
class SavingsContributionControllerTest {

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
    @MockitoBean private SavingsContributionRepository repository;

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
        assertEquals(401, mvc.perform(get("/api/v1/finance/savings-goals/10/contributions"))
                .andReturn().getResponse().getStatus());
        assertEquals(401, mvc.perform(get("/api/v1/finance/savings-goals/10/contributions/1"))
                .andReturn().getResponse().getStatus());
        assertEquals(401, mvc.perform(post("/api/v1/finance/savings-goals/10/contributions")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"amount\":100000,\"date\":\"2026-11-29\"}"))
                .andReturn().getResponse().getStatus());
        assertEquals(401, mvc.perform(delete("/api/v1/finance/savings-goals/10/contributions/1"))
                .andReturn().getResponse().getStatus());

        byte[] otherKey = new byte[32];
        Arrays.fill(otherKey, (byte) 42);
        var otherSigner = new JwtConfig().jwtEncoder(new SecretKeySpec(otherKey, "HmacSHA256"));
        for (String badToken : List.of(
                "invalid",
                token(encoder, "101", "moneylens-backend", Instant.now().minusSeconds(120)),
                token(otherSigner, "101", "moneylens-backend", Instant.now().plusSeconds(600)),
                token(encoder, "101", "wrong-issuer", Instant.now().plusSeconds(600)),
                validToken("not-a-number")
        )) {
            assertEquals(401, mvc.perform(get("/api/v1/finance/savings-goals/10/contributions")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + badToken))
                    .andReturn().getResponse().getStatus());
            assertEquals(401, mvc.perform(post("/api/v1/finance/savings-goals/10/contributions")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + badToken)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"amount\":100000,\"date\":\"2026-11-29\"}"))
                    .andReturn().getResponse().getStatus());
        }
        verifyNoInteractions(repository);
    }

    @Test
    void crudIdempotencySoftDeleteAndSanitizedErrorsWorkWithoutUserIdExposure() throws Exception {
        String uuid = "11111111-1111-4111-8111-111111111111";
        var date = LocalDate.of(2026, 11, 29);
        var goal = new GoalOwnerRow(10L, 101L, 0L, true);
        var row = new SavingsContributionRow(
                77L, 101L, 10L, uuid, 500_000L, date, "Salary", null, NOW, NOW, null);

        when(repository.lockUser(101L)).thenReturn(true);
        when(repository.findByUserIdAndClientUuid(101L, uuid)).thenReturn(Optional.empty());
        when(repository.findGoalForUpdate(10L)).thenReturn(Optional.of(goal));
        when(repository.sumActiveContributionsForGoal(10L, 101L)).thenReturn(BigDecimal.ZERO);
        when(repository.insertContribution(101L, 10L, uuid, 500_000L, date, "Salary", null)).thenReturn(77L);
        when(repository.findActiveByIdGoalIdAndUserId(77L, 10L, 101L)).thenReturn(Optional.of(row));

        String body = """
                {
                  "amount": 500000,
                  "date": "2026-11-29",
                  "note": "Salary",
                  "clientUuid": "11111111-1111-4111-8111-111111111111"
                }
                """;
        var createRes = mvc.perform(post("/api/v1/finance/savings-goals/10/contributions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("101"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andReturn().getResponse();
        assertEquals(201, createRes.getStatus());
        assertEquals("false", createRes.getHeader("Idempotency-Replayed"));
        assertEquals("no-store", createRes.getHeader(HttpHeaders.CACHE_CONTROL));
        var createdJson = json.readTree(createRes.getContentAsString());
        assertEquals(77L, createdJson.get("contributionId").asLong());
        assertEquals(10L, createdJson.get("goalId").asLong());
        assertEquals(500_000L, createdJson.get("amount").asLong());
        assertFalse(createdJson.has("userId"));

        // Replay -> 200 OK
        when(repository.findByUserIdAndClientUuid(101L, uuid)).thenReturn(Optional.of(row));
        var replayRes = mvc.perform(post("/api/v1/finance/savings-goals/10/contributions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("101"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andReturn().getResponse();
        assertEquals(200, replayRes.getStatus());
        assertEquals("true", replayRes.getHeader("Idempotency-Replayed"));

        // List & Get
        when(repository.findGoalByIdAndUserId(10L, 101L)).thenReturn(Optional.of(goal));
        when(repository.findActiveByGoalIdAndUserId(10L, 101L)).thenReturn(List.of(row));
        var listRes = mvc.perform(get("/api/v1/finance/savings-goals/10/contributions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("101")))
                .andReturn().getResponse();
        assertEquals(200, listRes.getStatus());
        assertEquals(1, json.readTree(listRes.getContentAsString()).size());

        // Soft delete -> 204 No Content
        when(repository.findByIdForUpdate(77L)).thenReturn(Optional.of(row));
        when(repository.softDeleteContribution(77L, 10L, 101L)).thenReturn(1);
        var deleteRes = mvc.perform(delete("/api/v1/finance/savings-goals/10/contributions/77")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("101")))
                .andReturn().getResponse();
        assertEquals(204, deleteRes.getStatus());
        assertEquals("no-store", deleteRes.getHeader(HttpHeaders.CACHE_CONTROL));

        // Unknown field (userId injection) -> sanitized 400
        var unknownFieldRes = mvc.perform(post("/api/v1/finance/savings-goals/10/contributions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("101"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":1000,\"date\":\"2026-11-29\",\"userId\":202}"))
                .andReturn().getResponse();
        assertEquals(400, unknownFieldRes.getStatus());
        assertFalse(unknownFieldRes.getContentAsString().contains("userId"));
    }
}
