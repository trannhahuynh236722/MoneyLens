package com.moneylens.backend.smartsnap.hybrid;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.*;

class StructuredResponseValidatorTest {

    private final StructuredResponseValidator validator = new StructuredResponseValidator(new ObjectMapper());

    @Test
    void acceptsValidStructuredProductJson() {
        String validJson = """
                {
                  "productName": "Sữa tươi Vinamilk 100% Ít đường 180ml",
                  "brand": "Vinamilk",
                  "variant": "Ít đường",
                  "packageSize": 180,
                  "packageUnit": "ml",
                  "observedText": ["VINAMILK 100%", "Ít đường", "180ml"],
                  "productCategoryHint": "Ăn uống",
                  "visiblePriceEvidence": {
                    "amountVnd": 7500,
                    "currency": "VND",
                    "rawPriceText": "7.500đ",
                    "isUnitPriceOnly": true
                  },
                  "evidence": ["Thấy chữ Vinamilk và 180ml trên mặt hộp"],
                  "uncertainty": [],
                  "warnings": []
                }
                """;

        var outcome = validator.validateRawJson(validJson, "STOP");
        assertTrue(outcome.accepted());
        assertNotNull(outcome.output());
        assertEquals("Vinamilk", outcome.output().brand());
        assertEquals("180", outcome.output().packageSize());
        assertEquals("ml", outcome.output().packageUnit());
        assertEquals(7500L, outcome.output().visiblePriceEvidence().amountVnd());
    }

    @Test
    void verifiesDecimalPackageUnitsAndMalformedJson() {
        for (var unit : java.util.List.of("dl", "cl", "ml", "L", "g", "kg")) {
            var result = validator.validateRawJson(
                    "{\"productName\":\"QA\",\"packageSize\":2.5,\"packageUnit\":\"" + unit + "\"}", "STOP");
            assertTrue(result.accepted(), unit);
            assertEquals("2.5", result.output().packageSize());
        }
        assertFalse(validator.validateRawJson(
                "{\"productName\":\"QA\",\"packageSize\":2.5,\"packageUnit\":\"not-a-unit\"}", "STOP").accepted());
        assertFalse(validator.validateRawJson("not-json", "STOP").accepted());
    }

    @Test
    void rejectsUnknownOrFinancialAuthorityFields() {
        String injectedJson = """
                {
                  "productName": "Sữa tươi Vinamilk",
                  "categoryId": 99,
                  "officialAmount": 50000,
                  "evidence": ["test"]
                }
                """;
        var outcome = validator.validateRawJson(injectedJson, "STOP");
        assertFalse(outcome.accepted());
        assertEquals("PROVIDER_UNKNOWN_FIELD", outcome.errorCode());
    }

    @Test
    void rejectsMaxTokensTruncationSafetyRefusalAndInjection() {
        var truncated = validator.validateRawJson("{\"productName\":\"Vinamilk\"", "MAX_TOKENS");
        assertFalse(truncated.accepted());
        assertEquals("PROVIDER_OUTPUT_TRUNCATED", truncated.errorCode());

        var safety = validator.validateRawJson("{}", "SAFETY");
        assertFalse(safety.accepted());
        assertEquals("PROVIDER_FINISH_SAFETY", safety.errorCode());

        var xss = validator.validateRawJson("""
                {
                  "productName": "<script>alert(1)</script>",
                  "evidence": ["x"]
                }
                """, "STOP");
        assertFalse(xss.accepted());
        assertEquals("PROVIDER_INVALID_SCHEMA", xss.errorCode());
    }

    @Test
    void replaysCocoonResponseWithinCapAndAlignsGeminiResponseSchemaMaxItems() {
        var schema = GeminiDeepAnalysisProvider.buildResponseSchema();
        @SuppressWarnings("unchecked")
        var props = (java.util.Map<String, java.util.Map<String, Object>>) schema.get("properties");
        assertEquals(8, props.get("observedText").get("maxItems"));
        assertEquals(6, props.get("evidence").get("maxItems"));
        assertEquals(6, props.get("uncertainty").get("maxItems"));
        assertEquals(6, props.get("warnings").get("maxItems"));

        String cocoonWithinCap = """
                {
                  "productName": "Nước tẩy trang sen Hậu Giang Cocoon",
                  "brand": "Cocoon",
                  "variant": "Sen Hậu Giang",
                  "packageSize": null,
                  "packageUnit": null,
                  "observedText": [
                    "the cocoon",
                    "ORIGINAL VIETNAM",
                    "Nước tẩy trang",
                    "sen Hậu Giang",
                    "Hau Giang lotus",
                    "soothing micellar water",
                    "NATRAGEM S150",
                    "PREBIOTICS COMPLEX"
                  ],
                  "productCategoryHint": "Mỹ phẩm",
                  "visiblePriceEvidence": null,
                  "evidence": ["Nhãn chai Cocoon Nước tẩy trang sen Hậu Giang"],
                  "uncertainty": ["Không thấy giá bán và dung tích in trên phần nhãn nhìn thấy"],
                  "warnings": []
                }
                """;
        var ok = validator.validateRawJson(cocoonWithinCap, "STOP");
        assertTrue(ok.accepted());
        assertEquals("Nước tẩy trang sen Hậu Giang Cocoon", ok.output().productName());
        assertEquals("Cocoon", ok.output().brand());
        assertEquals("Sen Hậu Giang", ok.output().variant());
        assertEquals("Mỹ phẩm", ok.output().productCategoryHint());
        assertNull(ok.output().visiblePriceEvidence());

        String cocoonExceedsCap = """
                {
                  "productName": "Nước tẩy trang sen Hậu Giang Cocoon",
                  "observedText": ["1","2","3","4","5","6","7","8","9"],
                  "evidence": ["ok"],
                  "uncertainty": [],
                  "warnings": []
                }
                """;
        var rejected = validator.validateRawJson(cocoonExceedsCap, "STOP");
        assertFalse(rejected.accepted());
        assertEquals("PROVIDER_INVALID_SCHEMA", rejected.errorCode());
        assertTrue(rejected.errorMessage().contains("Array exceeds max items: 8"));
    }
}
