package com.moneylens.backend.smartsnap.hybrid;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class VisionProductContractConsolidationTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Set<String> QA_CATS = Set.of(
            "qa-beverage", "qa-food", "qa-personal", "qa-household", "qa-electronics");

    @Test
    void parsesAllFiveRecordedVision033ResponsesWithNullPriceAndThoughtSignature() {
        List<Map<String, Object>> recorded = List.of(
                Map.of("captureType", "PRODUCT", "name", "Nước mơ vị gừng", "type", "Nước mơ",
                        "category", "qa-beverage", "brand", "", "description", "Nước mơ vị gừng đóng chai 25 cl",
                        "priceEvidencePresent", false, "visiblePriceText", ""),
                Map.of("captureType", "PRODUCT", "name", "Bánh gạo vị mè Gạo Mẫu", "type", "Bánh gạo",
                        "category", "qa-food", "brand", "Gạo Mẫu", "description", "Bánh gạo vị mè 90g",
                        "priceEvidencePresent", false, "visiblePriceText", ""),
                Map.of("captureType", "PRODUCT", "name", "Dầu gội đầu", "type", "Dầu gội",
                        "category", "qa-personal", "brand", "", "description", "Hương thảo mộc 300 ml",
                        "priceEvidencePresent", false, "visiblePriceText", ""),
                Map.of("captureType", "PRODUCT", "name", "Khăn lau bếp", "type", "Khăn lau",
                        "category", "qa-household", "brand", "", "description", "Sợi mềm 2 chiếc",
                        "priceEvidencePresent", false, "visiblePriceText", ""),
                Map.of("captureType", "PRODUCT", "name", "Tai nghe không dây", "type", "Thiết bị điện tử",
                        "category", "qa-electronics", "brand", "", "description", "Tai nghe không dây màu đen",
                        "priceEvidencePresent", false, "visiblePriceText", "")
        );

        for (Map<String, Object> item : recorded) {
            String envelope = JSON.writeValueAsString(Map.of(
                    "modelVersion", "gemini-3.5-flash-lite",
                    "candidates", List.of(Map.of("finishReason", "STOP", "content", Map.of("parts", List.of(
                            Map.of("text", JSON.writeValueAsString(item), "thoughtSignature", "sig-opaque-123")))))));
            var draft = VisionProductContract.parseEnvelope(envelope, QA_CATS, "HISTORICAL_RESPONSE_REPLAY");
            assertEquals(item.get("name"), draft.title());
            assertEquals(item.get("category"), draft.category());
            assertNull(draft.amount());
            assertNull(draft.merchantName());
            assertNull(draft.purchaseDate());
            assertNull(draft.currency());
            assertTrue(draft.needsUserReview());
            assertFalse(JSON.writeValueAsString(draft).contains("sig-opaque-123"));
            if (((String) item.get("brand")).isEmpty()) {
                assertNull(draft.brand());
            } else {
                assertEquals(item.get("brand"), draft.brand());
            }
        }
    }

    @Test
    void rejectsInvalidCandidateTypesMissingFieldsUnknownCategoryAndMalformedEnvelopes() {
        String valid = "{\"captureType\":\"PRODUCT\",\"name\":\"Nước mơ\",\"type\":\"Nước mơ\",\"category\":\"qa-beverage\",\"brand\":\"\",\"description\":\"\",\"priceEvidencePresent\":false,\"visiblePriceText\":\"\"}";

        // Unknown category
        assertThrows(IllegalArgumentException.class, () ->
                VisionProductContract.validateCandidate(valid.replace("qa-beverage", "bad-cat"), QA_CATS));
        // Invalid data type (priceEvidencePresent string instead of boolean)
        assertThrows(IllegalArgumentException.class, () ->
                VisionProductContract.validateCandidate(valid.replace("\"priceEvidencePresent\":false", "\"priceEvidencePresent\":\"false\""), QA_CATS));
        // Missing field
        assertThrows(IllegalArgumentException.class, () ->
                VisionProductContract.validateCandidate(valid.replace(",\"visiblePriceText\":\"\"", ""), QA_CATS));
        // Duplicate key
        assertThrows(IllegalArgumentException.class, () ->
                VisionProductContract.validateCandidate(valid.replace("\"brand\":\"\"", "\"brand\":\"\",\"brand\":\"\""), QA_CATS));
        // Malformed JSON
        assertThrows(IllegalArgumentException.class, () ->
                VisionProductContract.validateCandidate("{broken", QA_CATS));
        // Unexpected metadata in part
        String badPart = JSON.writeValueAsString(Map.of("candidates", List.of(Map.of(
                "finishReason", "STOP",
                "content", Map.of("parts", List.of(Map.of("text", valid, "functionCall", Map.of())))))));
        assertThrows(IllegalArgumentException.class, () ->
                VisionProductContract.parseEnvelope(badPart, QA_CATS, "SYNTHETIC_FAKE"));
        // Non-STOP finishReason
        String badFinish = JSON.writeValueAsString(Map.of("candidates", List.of(Map.of(
                "finishReason", "MAX_TOKENS",
                "content", Map.of("parts", List.of(Map.of("text", valid)))))));
        assertThrows(IllegalArgumentException.class, () ->
                VisionProductContract.parseEnvelope(badFinish, QA_CATS, "SYNTHETIC_FAKE"));
    }

    @Test
    void unknownCaptureTypeRequiresEmptyIdentityAndPriceEvidenceNeverSetsTransactionAmount() {
        String unknown = "{\"captureType\":\"UNKNOWN\",\"name\":\"\",\"type\":\"\",\"category\":\"\",\"brand\":\"\",\"description\":\"Mờ\",\"priceEvidencePresent\":false,\"visiblePriceText\":\"\"}";
        var unkDraft = VisionProductContract.mapToSuggestion(
                VisionProductContract.validateCandidate(unknown, QA_CATS), "SYNTHETIC_FAKE");
        assertNull(unkDraft.title());
        assertNull(unkDraft.amount());
        assertTrue(unkDraft.needsUserReview());

        String withPriceEvidence = "{\"captureType\":\"PRODUCT\",\"name\":\"Nước mơ\",\"type\":\"Nước mơ\",\"category\":\"qa-beverage\",\"brand\":\"\",\"description\":\"Có nhãn giá\",\"priceEvidencePresent\":true,\"visiblePriceText\":\"25.000 đ\"}";
        var pricedDraft = VisionProductContract.mapToSuggestion(
                VisionProductContract.validateCandidate(withPriceEvidence, QA_CATS), "SYNTHETIC_FAKE");
        assertNull(pricedDraft.amount());
        assertTrue(pricedDraft.needsUserReview());
    }
}
