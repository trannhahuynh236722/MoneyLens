package com.moneylens.backend.smartsnap.hybrid;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

class VisionProductQaTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PRODUCT = "{\"name\":\"Đồ uống QA\",\"type\":\"Đồ uống\",\"category\":\"drinks\",\"brand\":\"\",\"description\":\"\"}";
    private static final String QA01 = "412721c244ba49bf9a9046b30bcf2fe9c81c67e5de51516cab81227740870378";
    private static final Jwt USER = Jwt.withTokenValue("qa").header("alg", "none").subject("1").build();

    @Test void mapsSignedPartWithoutSignatureOrInventedTransactionData() {
        var draft = parse(PRODUCT, Map.of("thoughtSignature", "opaque-signature"));
        assertEquals("Đồ uống QA", draft.title());
        assertNull(draft.amount());
        assertNull(draft.purchaseDate());
        assertNull(draft.merchantName());
        assertNull(draft.currency());
        assertTrue(draft.needsUserReview());
        assertFalse(JSON.writeValueAsString(draft).contains("opaque-signature"));
    }

    @Test void rejectsInvalidJsonDuplicateKeysInvalidMetadataAndMoney() {
        for (String payload : new String[]{"{", PRODUCT.replace("\"brand\":\"\"", "\"brand\":\"\",\"brand\":\"\""),
                PRODUCT.replace("drinks", "not-allowed"), PRODUCT.replace("\"description\":\"\"", "\"description\":\"20.000đ\""),
                PRODUCT.replace("\"brand\":\"\"", "\"price\":\"5\""), PRODUCT + "{}"}) {
            assertThrows(IllegalArgumentException.class, () -> parse(payload, Map.of()));
        }
        assertThrows(IllegalArgumentException.class, () -> parse(PRODUCT, Map.of("thoughtSignature", 5)));
        assertThrows(IllegalArgumentException.class, () -> parse(PRODUCT, Map.of("functionCall", Map.of())));
    }

    @Test void exactQaDigestReturnsHistoricalReplayAndRejectsOtherImages() {
        var controller = new VisionProductQaController(VisionProductQaController.Mode.REPLAY_QA);
        var draft = controller.recognize(USER, request(QA01)).getBody();
        assertNotNull(draft);
        assertEquals("Trà sen ít đường", draft.title());
        assertEquals("qa-drinks", draft.category());
        assertEquals("HISTORICAL_RESPONSE_REPLAY", draft.source());
        assertThrows(ResponseStatusException.class, () -> controller.recognize(USER, request("other")));
    }

    @Test void approvedHistoricalReplaysUseSafeDraftAndAccountCategories() {
        var controller = new VisionProductQaController(VisionProductQaController.Mode.REPLAY_QA);
        var mouse = controller.recognize(USER, request(
                "8de5059977d638d9d24a2571cacab5064a748ef3e0ebabb2d335a92ef97184ae")).getBody();
        assertNotNull(mouse);
        assertEquals("Chuột", mouse.title());
        assertEquals("214", mouse.category());
        assertNull(mouse.brand());
        assertNull(mouse.amount());
        assertNotNull(mouse.draftId());

        String sprayDigest = "a0cf7f0cc5cc62fb82150e6163bff373aa933548c691b8eaec35d6fb9ee94d0b";
        var spray = controller.recognize(USER, request(sprayDigest)).getBody();
        assertNotNull(spray);
        assertEquals("Xịt khóa nền", spray.title());
        assertEquals("212", spray.category());
        assertNull(spray.brand());
        assertTrue(spray.modelObservation().contains("Sea Makeup"));
        assertNull(spray.amount());
        assertTrue(spray.needsUserReview());
        assertEquals("HISTORICAL_RESPONSE_REPLAY", spray.source());

        var another = Jwt.withTokenValue("qa-other").header("alg", "none").subject("2").build();
        assertNull(controller.recognize(another, request(sprayDigest)).getBody().category());
    }

    @Test void replayModeHandlesSyntheticUnknownAndServiceUnavailable() {
        var controller = new VisionProductQaController(VisionProductQaController.Mode.REPLAY_QA);
        var unknown = controller.recognize(USER, request("unknown")).getBody();
        assertNotNull(unknown);
        assertEquals("SYNTHETIC_FAKE", unknown.source());
        assertNull(unknown.title());
        assertNull(unknown.brand());
        assertNull(unknown.amount());
        assertNull(unknown.draftId());
        assertEquals(503, assertThrows(ResponseStatusException.class,
                () -> controller.recognize(USER, request("synthetic_503"))).getStatusCode().value());
    }

    @Test void requiresAuthenticationAndExplicitFixtureConsent() {
        var controller = new VisionProductQaController(VisionProductQaController.Mode.REPLAY_QA);
        assertThrows(SmartSnapHybridException.class, () -> controller.recognize(null, request(QA01)));
        assertThrows(ResponseStatusException.class, () -> controller.recognize(USER, Map.of("fixture", QA01)));
        assertThrows(ResponseStatusException.class, () -> controller.recognize(USER,
                Map.of("fixture", QA01, "confirmedFixtureOnly", true, "imageBase64", "no")));
    }

    @Test void disabledAndGeminiModesFailClosed() {
        for (var mode : Set.of(VisionProductQaController.Mode.DISABLED, VisionProductQaController.Mode.GEMINI)) {
            var controller = new VisionProductQaController(mode);
            assertEquals(503, assertThrows(ResponseStatusException.class,
                    () -> controller.recognize(USER, request(QA01))).getStatusCode().value());
        }
    }

    @Test void diverseFakesAndFailureAreIsolated() {
        var controller = new VisionProductQaController(VisionProductQaController.Mode.FAKE_QA);
        for (String fixture : Set.of("beverage", "food", "cosmetic", "household", "electronics", "unknown")) {
            var result = controller.recognize(USER, request(fixture)).getBody();
            assertNotNull(result);
            assertEquals("SYNTHETIC_FAKE", result.source());
            if ("unknown".equals(fixture)) assertNull(result.title());
            assertNull(result.amount());
        }
        assertEquals(502, assertThrows(ResponseStatusException.class,
                () -> controller.recognize(USER, request("provider_failure"))).getStatusCode().value());
    }

    private static Map<String,Object> request(String fixture) {
        return Map.of("confirmedFixtureOnly", true, "fixture", fixture);
    }

    private static VisionProductContract.Suggestion parse(String text, Map<String, Object> extra) {
        var part = new java.util.HashMap<>(extra);
        part.put("text", text);
        String raw = JSON.writeValueAsString(Map.of("candidates", new Object[]{
                Map.of("finishReason", "STOP", "content", Map.of("parts", new Object[]{part}))
        }));
        return VisionProductContract.parseEnvelope(raw, Set.of("drinks"), "TEST");
    }
}
