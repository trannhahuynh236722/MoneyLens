package com.moneylens.backend.smartsnap.hybrid;

import com.moneylens.backend.config.JwtConfig;
import com.moneylens.backend.config.SecurityConfig;
import com.moneylens.backend.smartsnap.credit.SmartSnapAnalysisMode;
import com.moneylens.backend.smartsnap.credit.SmartSnapRequestStatus;
import com.moneylens.backend.smartsnap.hybrid.dto.GeminiStructuredOutput;
import com.moneylens.backend.smartsnap.hybrid.dto.HybridAnalyzeResponse;
import com.moneylens.backend.smartsnap.hybrid.dto.HybridStatusResponse;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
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

@WebMvcTest(controllers = SmartSnapHybridController.class, properties = {
        "moneylens.jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "moneylens.jwt.issuer=moneylens-backend"
})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Import({
        SecurityConfig.class,
        JwtConfig.class,
        SmartSnapHybridExceptionHandler.class,
        SmartSnapHybridControllerTest.SecurityInfrastructure.class
})
class SmartSnapHybridControllerTest {

    @TestConfiguration(proxyBeanMethods = false)
    @EnableWebSecurity
    static class SecurityInfrastructure {
        @Bean
        com.moneylens.backend.auth.session.SessionMode sessionMode() {
            return new com.moneylens.backend.auth.session.SessionMode(false);
        }

        @Bean
        com.moneylens.backend.auth.session.SessionRepository sessionRepository() {
            return mock(com.moneylens.backend.auth.session.SessionRepository.class);
        }

        @Bean
        java.time.Clock sessionClock() {
            return java.time.Clock.systemUTC();
        }
    }

    @Autowired private MockMvc mvc;
    @Autowired private JwtEncoder encoder;
    @Autowired private ObjectMapper json;
    @MockitoBean private HybridAnalysisOrchestrator orchestrator;

    private String bearer(String subject) {
        var claims = JwtClaimsSet.builder()
                .issuer("moneylens-backend")
                .subject(subject)
                .issuedAt(Instant.now().minusSeconds(60))
                .expiresAt(Instant.now().plusSeconds(1800))
                .build();
        return "Bearer " + encoder.encode(JwtEncoderParameters.from(
                JwsHeader.with(MacAlgorithm.HS256).type("JWT").build(),
                claims
        )).getTokenValue();
    }

    @Test
    void rejectsUnauthenticatedRequestsWith401() throws Exception {
        var statusRes = mvc.perform(get("/api/v1/smart-snap/hybrid-status")).andReturn().getResponse();
        assertEquals(401, statusRes.getStatus());

        var postRes = mvc.perform(post("/api/v1/smart-snap/hybrid-analyze")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}")).andReturn().getResponse();
        assertEquals(401, postRes.getStatus());
    }

    @Test
    void returnsHybridStatusAndStructuredAnalyzeResponseWithNoStore() throws Exception {
        when(orchestrator.getStatus(101L)).thenReturn(new HybridStatusResponse(
                false, false, "DISABLED", "gemini-3.5-flash-lite", false, true,
                1048576, 10, 200, 200, 20, null,
                "Disabled"
        ));

        var statusRes = mvc.perform(get("/api/v1/smart-snap/hybrid-status")
                        .header(HttpHeaders.AUTHORIZATION, bearer("101")))
                .andReturn().getResponse();
        assertEquals(200, statusRes.getStatus());
        assertTrue(statusRes.getHeader(HttpHeaders.CACHE_CONTROL).contains("no-store"));
        var statusTree = json.readTree(statusRes.getContentAsString());
        assertFalse(statusTree.get("hybridEnabled").asBoolean());
        assertEquals("DISABLED", statusTree.get("providerType").asString());

        String idemKey = UUID.randomUUID().toString();
        var structured = new GeminiStructuredOutput(
                "Sữa tươi Vinamilk 180ml", "Vinamilk", "Ít đường", "180", "ml",
                List.of("VINAMILK", "180ml"), "Ăn uống", null,
                List.of("Observed label"), List.of(), List.of()
        );
        when(orchestrator.analyze(eq(101L), eq(List.of(idemKey)), any()))
                .thenReturn(new HybridAnalyzeResponse(
                        77L, false, SmartSnapAnalysisMode.DEEP_OBJECT, SmartSnapRequestStatus.SUCCEEDED,
                        "FAKE_QA", "gemini-3.5-flash-lite", structured, 9, 199, List.of()
                ));

        var postRes = mvc.perform(post("/api/v1/smart-snap/hybrid-analyze")
                        .header(HttpHeaders.AUTHORIZATION, bearer("101"))
                        .header("Idempotency-Key", idemKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "analysisMode": "DEEP_OBJECT",
                                  "croppedImageBase64": "AAAA",
                                  "consent": {
                                    "cloudConsentAccepted": true,
                                    "age18Confirmed": true,
                                    "cropPreviewConfirmed": true,
                                    "privacyNoticeAcknowledged": true,
                                    "regionNotEeaUkChConfirmed": true,
                                    "trainingConsentIncluded": false
                                  }
                                }
                                """))
                .andReturn().getResponse();
        assertEquals(200, postRes.getStatus());
        assertEquals("false", postRes.getHeader("Idempotency-Replayed"));
        var postTree = json.readTree(postRes.getContentAsString());
        assertEquals("Vinamilk", postTree.get("structuredOutput").get("brand").asString());
        assertEquals(9, postTree.get("creditsRemaining").asInt());
    }

    @Test
    void sanitizes429And503ErrorsWithRetryAfterHeader() throws Exception {
        String idemKey = UUID.randomUUID().toString();
        when(orchestrator.analyze(eq(101L), any(), any()))
                .thenThrow(new SmartSnapHybridException(
                        HttpStatus.TOO_MANY_REQUESTS,
                        "PROJECT_RPM_LIMIT",
                        "Quota exceeded",
                        45
                ));

        var res = mvc.perform(post("/api/v1/smart-snap/hybrid-analyze")
                        .header(HttpHeaders.AUTHORIZATION, bearer("101"))
                        .header("Idempotency-Key", idemKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"analysisMode\":\"DEEP_OBJECT\"}"))
                .andReturn().getResponse();

        assertEquals(429, res.getStatus());
        assertEquals("45", res.getHeader("Retry-After"));
        var tree = json.readTree(res.getContentAsString());
        assertEquals("PROJECT_RPM_LIMIT", tree.get("errorCode").asString());
        assertEquals(45, tree.get("retryAfterSeconds").asInt());
    }
}
