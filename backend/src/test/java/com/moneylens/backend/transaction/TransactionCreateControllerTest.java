package com.moneylens.backend.transaction;

import com.moneylens.backend.config.*;
import com.moneylens.backend.transaction.dto.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.*;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@WebMvcTest(controllers = TransactionController.class, properties = {
        "moneylens.jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "moneylens.jwt.issuer=moneylens-backend"
})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Import({ SecurityConfig.class, JwtConfig.class, TransactionService.class,
        TransactionCreateControllerTest.SecurityInfrastructure.class })
class TransactionCreateControllerTest {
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

    private String jwt(String subject, Instant expiry) {
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(),
                JwtClaimsSet.builder().issuer("moneylens-backend").subject(subject)
                        .issuedAt(Instant.now().minusSeconds(7200)).expiresAt(expiry).build())).getTokenValue();
    }
    private String validJwt() { return jwt("7", Instant.now().plusSeconds(1800)); }
    private String body(String amount, String date) {
        return """
                {"transactionType":"EXPENSE","title":"Breakfast","amount":%s,
                 "transactionDate":"%s","categoryId":null,"note":"Note"}
                """.formatted(amount, date);
    }
    private int status(String json) throws Exception {
        return mvc.perform(post("/api/transactions").contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "Bearer " + validJwt()).content(json)).andReturn().getResponse().getStatus();
    }

    @Test void creates201WithServerGeneratedIdAndGetContract() throws Exception {
        var date = LocalDateTime.of(2026, 11, 21, 8, 30);
        when(repository.insertManual(eq(7L), any())).thenReturn(91L);
        when(repository.findCreatedByIdAndUserId(91, 7)).thenReturn(
                new TransactionResponse(91, null, "EXPENSE", "Breakfast", new BigDecimal("35000.00"),
                        null, date, "Note", "MANUAL"));
        var response = mvc.perform(post("/api/transactions").param("userId", "999")
                .contentType(MediaType.APPLICATION_JSON).header("Authorization", "Bearer " + validJwt())
                .content(body("35000.00", "2026-11-21T08:30:00"))).andReturn().getResponse();
        assertEquals(201, response.getStatus());
        String json = response.getContentAsString();
        assertTrue(json.contains("\"transactionId\":91"));
        assertTrue(json.contains("\"transactionDate\":\"2026-11-21T08:30:00\""));
        assertTrue(json.contains("\"sourceType\":\"MANUAL\""));
        assertTrue(json.contains("\"merchantName\":null"));
        verify(repository).insertManual(eq(7L), any());
        verify(repository, never()).insertManual(eq(999L), any());
    }

    @Test void missingMalformedExpiredAndInvalidSubjectJwtReturn401() throws Exception {
        String content = body("1.00", "2026-11-21T08:30:00");
        assertEquals(401, mvc.perform(post("/api/transactions").contentType(MediaType.APPLICATION_JSON)
                .content(content)).andReturn().getResponse().getStatus());
        for (String token : new String[] { "invalid-test-token",
                jwt("7", Instant.now().minusSeconds(3600)), jwt("abc", Instant.now().plusSeconds(1800)) }) {
            assertEquals(401, mvc.perform(post("/api/transactions").contentType(MediaType.APPLICATION_JSON)
                    .header("Authorization", "Bearer " + token).content(content))
                    .andReturn().getResponse().getStatus());
        }
        verifyNoInteractions(repository);
    }

    @Test void invalidDecimalAmountsReturn400WithoutInsert() throws Exception {
        for (String amount : new String[] { "0", "-1", "10000000000000.00", "1.001", "1.000", "null" }) {
            assertEquals(400, status(body(amount, "2026-11-21T08:30:00")));
        }
        verifyNoInteractions(repository);
    }

    @Test void invalidCalendarDateOffsetFractionAndSqlRangeReturn400WithoutInsert() throws Exception {
        for (String date : new String[] { "2026-02-30T08:30:00", "bad-date",
                "2026-11-21T08:30:00Z", "2026-11-21T08:30:00.123", "0999-11-21T08:30:00" }) {
            assertEquals(400, status(body("1.00", date)));
        }
        verifyNoInteractions(repository);
    }

    @Test void invalidTitlesTypesAndCategoryIdsReturn400WithoutInsert() throws Exception {
        String valid = body("1.00", "2026-11-21T08:30:00");
        for (String input : new String[] {
                valid.replace("Breakfast", ""), valid.replace("Breakfast", "a".repeat(181)),
                valid.replace("EXPENSE", "TRANSFER"), valid.replace("\"categoryId\":null", "\"categoryId\":0")
        }) assertEquals(400, status(input));
        verifyNoInteractions(repository);
    }

    @Test void clientOwnerIdsServerIdsAndSourceOverridesAreRejected() throws Exception {
        String valid = body("1.00", "2026-11-21T08:30:00").strip();
        for (String extra : new String[] { "\"userId\":999", "\"user_id\":999",
                "\"transactionId\":123", "\"sourceType\":\"RECEIPT_SCAN\"" }) {
            assertEquals(400, status(valid.substring(0, valid.length() - 1) + "," + extra + "}"));
        }
        verifyNoInteractions(repository);
    }

    @Test void categoryVisibilityStatusAndTypeErrorsAreDistinctWithoutDisclosingForeignRows() throws Exception {
        String content = body("1.00", "2026-11-21T08:30:00").replace("\"categoryId\":null", "\"categoryId\":9");
        when(repository.findVisibleCategoryForUpdate(9, 7)).thenReturn(Optional.empty());
        assertEquals(404, status(content));
        when(repository.findVisibleCategoryForUpdate(9, 7)).thenReturn(
                Optional.of(new TransactionRepository.CategoryForCreation("EXPENSE", false)));
        assertEquals(403, status(content));
        when(repository.findVisibleCategoryForUpdate(9, 7)).thenReturn(
                Optional.of(new TransactionRepository.CategoryForCreation("INCOME", true)));
        assertEquals(400, status(content));
        verify(repository, never()).insertManual(anyLong(), any());
    }
}
