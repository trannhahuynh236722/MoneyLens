package com.moneylens.backend.savings;

import com.moneylens.backend.category.AuthenticatedUserResolver;
import com.moneylens.backend.config.JwtConfig;
import com.moneylens.backend.config.SecurityConfig;
import com.moneylens.backend.savings.SavingsGoalRepository.SavingsGoalRow;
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
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@WebMvcTest(controllers = SavingsGoalController.class, properties = {
        "moneylens.jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "moneylens.jwt.issuer=moneylens-backend"
})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Import({
        SecurityConfig.class,
        JwtConfig.class,
        SavingsGoalService.class,
        AuthenticatedUserResolver.class,
        SavingsGoalExceptionHandler.class,
        SavingsGoalControllerTest.SecurityInfrastructure.class
})
class SavingsGoalControllerTest {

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
    @MockitoBean private SavingsGoalRepository repository;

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
        assertEquals(401, mvc.perform(get("/api/v1/finance/savings-goals")).andReturn().getResponse().getStatus());
        assertEquals(401, mvc.perform(get("/api/v1/finance/savings-goals/1")).andReturn().getResponse().getStatus());
        assertEquals(401, mvc.perform(post("/api/v1/finance/savings-goals")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Trip\",\"targetAmount\":1000000,\"targetDate\":\"2027-01-01\"}"))
                .andReturn().getResponse().getStatus());
        assertEquals(401, mvc.perform(put("/api/v1/finance/savings-goals/1")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Trip\",\"targetAmount\":1000000,\"targetDate\":\"2027-01-01\"}"))
                .andReturn().getResponse().getStatus());
        assertEquals(401, mvc.perform(patch("/api/v1/finance/savings-goals/1/archive")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"archived\":true}"))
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
            assertEquals(401, mvc.perform(get("/api/v1/finance/savings-goals")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + badToken))
                    .andReturn().getResponse().getStatus());
            assertEquals(401, mvc.perform(post("/api/v1/finance/savings-goals")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + badToken)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"name\":\"Trip\",\"targetAmount\":1000000,\"targetDate\":\"2027-01-01\"}"))
                    .andReturn().getResponse().getStatus());
        }
        verifyNoInteractions(repository);
    }

    @Test
    void crudArchiveFiltersIdempotencyAndSanitizedErrorsWorkWithoutDeleteOrUserIdExposure() throws Exception {
        String uuid = "11111111-1111-4111-8111-111111111111";
        var date = LocalDate.of(2027, 5, 1);
        var activeRow = new SavingsGoalRow(
                15L, 101L, uuid, "Japan Trip", 20_000_000L, 5_000_000L,
                date, "travel", 1, "Spring 2027", true, NOW, NOW);
        var archivedRow = new SavingsGoalRow(
                15L, 101L, uuid, "Japan Trip", 20_000_000L, 5_000_000L,
                date, "travel", 1, "Spring 2027", false, NOW, NOW);

        when(repository.lockUser(101L)).thenReturn(true);
        when(repository.findByUserIdAndClientUuid(101L, uuid)).thenReturn(Optional.empty());
        when(repository.insertGoal(
                101L, uuid, "Japan Trip", 20_000_000L, 5_000_000L,
                date, "travel", 1, "Spring 2027")).thenReturn(15L);
        when(repository.findByIdAndUserId(15L, 101L)).thenReturn(Optional.of(activeRow));

        String createBody = """
                {
                  "name": "Japan Trip",
                  "targetAmount": 20000000,
                  "initialAmount": 5000000,
                  "targetDate": "2027-05-01",
                  "iconKey": "travel",
                  "color": 1,
                  "note": "Spring 2027",
                  "clientUuid": "11111111-1111-4111-8111-111111111111"
                }
                """;
        var createRes = mvc.perform(post("/api/v1/finance/savings-goals")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("101"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createBody))
                .andReturn().getResponse();
        assertEquals(201, createRes.getStatus());
        assertEquals("false", createRes.getHeader("Idempotency-Replayed"));
        assertEquals("no-store", createRes.getHeader(HttpHeaders.CACHE_CONTROL));
        var createdJson = json.readTree(createRes.getContentAsString());
        assertEquals(15L, createdJson.get("goalId").asLong());
        assertEquals(5_000_000L, createdJson.get("totalSaved").asLong());
        assertEquals(15_000_000L, createdJson.get("remainingAmount").asLong());
        assertEquals("IN_PROGRESS", createdJson.get("status").asText());
        assertFalse(createdJson.has("userId"));

        // Idempotent replay -> 200 OK + Idempotency-Replayed: true
        when(repository.findByUserIdAndClientUuid(101L, uuid)).thenReturn(Optional.of(activeRow));
        var replayRes = mvc.perform(post("/api/v1/finance/savings-goals")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("101"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createBody))
                .andReturn().getResponse();
        assertEquals(200, replayRes.getStatus());
        assertEquals("true", replayRes.getHeader("Idempotency-Replayed"));

        // Explicit archive filter (?status=ARCHIVED)
        when(repository.findByUserId(101L, false)).thenReturn(List.of(archivedRow));
        var archivedListRes = mvc.perform(get("/api/v1/finance/savings-goals?status=ARCHIVED")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("101")))
                .andReturn().getResponse();
        assertEquals(200, archivedListRes.getStatus());
        var listJson = json.readTree(archivedListRes.getContentAsString());
        assertEquals(1, listJson.size());
        assertEquals("ARCHIVED", listJson.get(0).get("status").asText());

        // Unknown field rejected -> sanitized 400 without reflecting input
        var unknownFieldRes = mvc.perform(post("/api/v1/finance/savings-goals")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("101"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Trip\",\"targetAmount\":1000,\"targetDate\":\"2027-01-01\",\"userId\":202}"))
                .andReturn().getResponse();
        assertEquals(400, unknownFieldRes.getStatus());
        assertFalse(unknownFieldRes.getContentAsString().contains("userId"));

        // DELETE endpoint is intentionally not supported (405 Method Not Allowed)
        assertEquals(405, mvc.perform(delete("/api/v1/finance/savings-goals/15")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("101")))
                .andReturn().getResponse().getStatus());
    }
}
