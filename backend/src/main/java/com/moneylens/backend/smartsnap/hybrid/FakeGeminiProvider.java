package com.moneylens.backend.smartsnap.hybrid;

import java.util.Locale;

/**
 * Deterministic QA/test-only Gemini provider replacement.
 * Clearly marks providerType = "FAKE_QA" and never substitutes for real Gemini in production/live demos.
 * Supports deterministic scenario triggers via ocrHint / barcodeHint markers for comprehensive automated QA.
 */
public class FakeGeminiProvider implements DeepAnalysisProvider {

    private final String modelName;

    public FakeGeminiProvider(String modelName) {
        this.modelName = modelName;
    }

    @Override
    public String providerType() {
        return "FAKE_QA";
    }

    @Override
    public String modelName() {
        return modelName;
    }

    @Override
    public boolean isAvailable() {
        return true;
    }

    @Override
    public ProviderResult analyze(ProviderRequest request) {
        String ocr = request.ocrHint() == null ? "" : request.ocrHint();
        String ocrLower = ocr.toLowerCase(Locale.ROOT);
        String barcode = request.barcodeHint() == null ? "" : request.barcodeHint().trim();

        if (ocrLower.contains("__qa_simulate_429__")) {
            return new ProviderResult.Failure(
                    FailureKind.RATE_LIMITED_429,
                    "PROVIDER_RATE_LIMITED",
                    "Simulated Gemini 429 rate limit",
                    429,
                    12L
            );
        }
        if (ocrLower.contains("__qa_simulate_timeout__")) {
            return new ProviderResult.Failure(
                    FailureKind.TIMEOUT_UNCERTAIN,
                    "PROVIDER_TIMEOUT",
                    "Simulated Gemini HTTP timeout",
                    504,
                    15000L
            );
        }
        if (ocrLower.contains("__qa_simulate_402__")) {
            return new ProviderResult.Failure(
                    FailureKind.BILLING_REQUIRED_402,
                    "PROVIDER_BILLING_REQUIRED",
                    "Simulated Gemini HTTP 402 billing required",
                    402,
                    15L
            );
        }
        if (ocrLower.contains("__qa_simulate_safety__")) {
            return new ProviderResult.Success(
                    "{}",
                    "SAFETY",
                    180,
                    0,
                    200,
                    14L
            );
        }
        if (ocrLower.contains("__qa_simulate_truncated__")) {
            return new ProviderResult.Success(
                    "{\"productName\":\"Sua tuoi\"",
                    "MAX_TOKENS",
                    200,
                    512,
                    200,
                    18L
            );
        }
        if (ocrLower.contains("__qa_simulate_malformed__")) {
            return new ProviderResult.Success(
                    "not-json-response",
                    "STOP",
                    200,
                    24,
                    200,
                    11L
            );
        }
        if (ocrLower.contains("__qa_simulate_extra_field__")) {
            return new ProviderResult.Success(
                    """
                    {
                      "productName": "Sữa tươi Vinamilk 100%",
                      "transactionId": 99999,
                      "evidence": ["QA injected forbidden field"]
                    }
                    """,
                    "STOP",
                    210,
                    48,
                    200,
                    11L
            );
        }

        if ("8934673100123".equals(barcode) || ocrLower.contains("vinamilk")
                || Boolean.getBoolean("moneylens.qa.hybrid.fake")) {
            boolean is1L = ocrLower.contains("1l") || ocrLower.contains("1000ml");
            String size = is1L ? "1" : "180";
            String unit = is1L ? "l" : "ml";
            String variant = ocrLower.contains("khong duong") || ocrLower.contains("không đường")
                    ? "Không đường"
                    : "Ít đường";
            String json = """
                    {
                      "productName": "Sữa tươi tiệt trùng Vinamilk 100%% %s %s%s",
                      "brand": "Vinamilk",
                      "variant": "%s",
                      "packageSize": "%s",
                      "packageUnit": "%s",
                      "observedText": ["VINAMILK 100%%", "%s", "%s%s"],
                      "productCategoryHint": "Ăn uống",
                      "visiblePriceEvidence": null,
                      "evidence": ["Nhận diện nhãn hộp Vinamilk và dung tích %s%s từ vùng ảnh đã cắt"],
                      "uncertainty": ["Không thấy tem giá trên bao bì; cần dùng lịch sử hoặc người dùng nhập giá"],
                      "warnings": ["Kết quả giả lập QA (FAKE_QA), không phải Gemini thật"]
                    }
                    """.formatted(variant, size, unit, variant, size, unit, variant, size, unit, size, unit);
            return new ProviderResult.Success(json, "STOP", 280, 120, 200, 15L);
        }

        if (ocrLower.contains("omachi") || ocrLower.contains("hao hao")) {
            String json = """
                    {
                      "productName": "Mì khoai tây Omachi Xốt Bò Hầm 80g",
                      "brand": "Omachi",
                      "variant": "Xốt Bò Hầm",
                      "packageSize": "80",
                      "packageUnit": "g",
                      "observedText": ["OMACHI", "XOT BO HAM", "80g"],
                      "productCategoryHint": "Ăn uống",
                      "visiblePriceEvidence": {
                        "amountVnd": 9500,
                        "currency": "VND",
                        "rawPriceText": "9.500đ",
                        "isUnitPriceOnly": true
                      },
                      "evidence": ["Đọc rõ logo Omachi và tem giá 9.500đ trên gói mì"],
                      "uncertainty": ["Đơn giá cho 1 gói; kiểm tra lại nếu mua nhiều gói"],
                      "warnings": ["Kết quả giả lập QA (FAKE_QA)"]
                    }
                    """;
            return new ProviderResult.Success(json, "STOP", 295, 130, 200, 16L);
        }

        String json = """
                {
                  "productName": null,
                  "brand": null,
                  "variant": null,
                  "packageSize": null,
                  "packageUnit": null,
                  "observedText": [],
                  "productCategoryHint": null,
                  "visiblePriceEvidence": null,
                  "evidence": [],
                  "uncertainty": ["Không nhận diện được sản phẩm rõ ràng từ vùng ảnh đã cắt"],
                  "warnings": ["Kết quả giả lập QA (FAKE_QA)"]
                }
                """;
        return new ProviderResult.Success(json, "STOP", 260, 75, 200, 10L);
    }
}
