package com.moneylens.backend.smartsnap.hybrid;

import com.moneylens.backend.config.SecurityConfig;
import com.moneylens.backend.smartsnap.scan.SmartSnapScanTransactionExceptionHandler;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@WebMvcTest(controllers = VisionProductQaController.class,
        properties = "moneylens.vision.product-mode=REPLAY_QA")
@ActiveProfiles("vision-qa")
@Import({SecurityConfig.class, SmartSnapScanTransactionExceptionHandler.class,
        SmartSnapHybridExceptionHandler.class, VisionProductQaConfirmationMvcTest.QaJwt.class})
class VisionProductQaConfirmationMvcTest {
    static final String URL = "/api/v1/smart-snap/vision-product-qa";
    private static final String QA01 = "412721c244ba49bf9a9046b30bcf2fe9c81c67e5de51516cab81227740870378";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @TestConfiguration(proxyBeanMethods = false)
    @org.springframework.security.config.annotation.web.configuration.EnableWebSecurity
    static class QaJwt {
        private static final SecretKey KEY = new SecretKeySpec(new java.security.SecureRandom().generateSeed(32), "HmacSHA256");
        @Bean JwtDecoder qaDecoder() {
            return NimbusJwtDecoder.withSecretKey(KEY).macAlgorithm(MacAlgorithm.HS256).build();
        }
        static String token(long user) { return token(user, "default"); }
        static String token(long user, String session) {
            var claims = JwtClaimsSet.builder().subject(Long.toString(user)).id(session).issuedAt(Instant.now().minusSeconds(1))
                    .expiresAt(Instant.now().plusSeconds(900)).build();
            return NimbusJwtEncoder.withSecretKey(KEY).algorithm(MacAlgorithm.HS256).build()
                    .encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();
        }
    }

    @Autowired MockMvc mvc;
    private final Map<Long, String> testSessions = new java.util.HashMap<>();

    @Test void authenticationReplayAndExactlyOnceCommit() throws Exception {
        assertEquals(401, mvc.perform(get(URL + "/account")).andReturn().getResponse().getStatus());
        var draft = replay();
        var body = body(draft, 210, "25000");
        String key = UUID.randomUUID().toString();
        assertEquals(400, submit(1, key, false, "VND", body).getStatus());
        var committed = submit(1, key, true, "VND", body);
        assertEquals(201, committed.getStatus());
        var again = submit(1, key, true, "VND", body);
        assertEquals(200, again.getStatus());
        assertEquals("true", again.getHeader("Idempotency-Replayed"));
        assertEquals(committed.getContentAsString(), again.getContentAsString());
        assertEquals(409, submit(1, UUID.randomUUID().toString(), true, "VND", body).getStatus());
        assertEquals(409, submit(1, key, true, "VND", body(draft, 210, "9999")).getStatus());
    }

    @Test void ownershipCategoryAmountAndCurrencyMustStillBeValidAtSave() throws Exception {
        var draft = replay();
        String key = UUID.randomUUID().toString();
        assertEquals(404, submit(2, key, true, "USD", body(draft, 310, "1")).getStatus());
        var otherSession = mvc.perform(post(URL + "/confirm")
                .header("Authorization", "Bearer " + QaJwt.token(1, "different-session"))
                .header("Idempotency-Key", key).header("Vision-QA-Confirmed", "true")
                .header("Vision-QA-Currency", "VND").contentType("application/json")
                .content(body(draft, 210, "100"))).andReturn().getResponse();
        assertEquals(404, otherSession.getStatus());
        assertEquals(400, submit(1, key, true,"USD", body(draft, 210, "10")).getStatus());
        for (long invalid : new long[]{215,216,310}) {
            assertEquals(400,submit(1,key,true,"VND",body(draft,invalid,"10")).getStatus());
        }
        assertEquals(400,submit(1,key,true,"VND",body(draft,210,"0")).getStatus());
        assertEquals(400,submit(1,key,true,"VND",body(draft,210,"0.5")).getStatus());
        assertEquals(201,submit(1,key,true,"VND",body(draft,211,"100")).getStatus());
    }

    @Test void unapprovedImageDoesNotAllocateAConfirmableDraft() throws Exception {
        var result = mvc.perform(post(URL).header("Authorization", bearer(1)).contentType("application/json")
                .content("{\"confirmedFixtureOnly\":true,\"fixture\":\"wrong-image\"}")).andReturn().getResponse();
        assertEquals(404,result.getStatus());
        var missing = new Draft(UUID.randomUUID().toString(), profileDate());
        assertEquals(404,submit(1,UUID.randomUUID().toString(),true,"VND",body(missing,210,"100")).getStatus());
    }

    private record Draft(String id, String date) {}
    private Draft replay() throws Exception {
        var reply = mvc.perform(post(URL).header("Authorization",bearer(1)).contentType("application/json")
                .content(JSON.writeValueAsString(Map.of("confirmedFixtureOnly",true,"fixture",QA01))))
                .andReturn().getResponse();
        assertEquals(200,reply.getStatus());
        var json=JSON.readTree(reply.getContentAsByteArray());
        assertEquals("Trà sen ít đường",json.path("title").asString());
        assertTrue(json.path("amount").isNull());
        return new Draft(json.path("draftId").asString(),profileDate());
    }
    private String profileDate() throws Exception {
        var reply = mvc.perform(get(URL+"/account").header("Authorization",bearer(1))).andReturn().getResponse();
        assertEquals(200,reply.getStatus());
        return JSON.readTree(reply.getContentAsByteArray()).path("recordingDate").asString();
    }
    private String bearer(long id) { return testSessions.computeIfAbsent(id, user -> "Bearer " + QaJwt.token(user)); }
    private static String body(Draft draft, long category, String amount) {
        return JSON.writeValueAsString(Map.of("clientUuid",draft.id(),"sourceType","PRODUCT_SCAN","title","Trà sen",
                "categoryId",category,"amount",new java.math.BigDecimal(amount),"transactionDate",draft.date()+"T00:00:00"));
    }
    private org.springframework.mock.web.MockHttpServletResponse submit(long user, String key, boolean accepted,
            String currency, String body) throws Exception {
        return mvc.perform(post(URL+"/confirm").header("Authorization",bearer(user))
                .header("Idempotency-Key",key).header("Vision-QA-Confirmed", Boolean.toString(accepted))
                .header("Vision-QA-Currency",currency).contentType("application/json").content(body))
                .andReturn().getResponse();
    }
}
