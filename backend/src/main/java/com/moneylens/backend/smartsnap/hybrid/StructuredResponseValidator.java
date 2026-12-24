package com.moneylens.backend.smartsnap.hybrid;

import com.moneylens.backend.smartsnap.hybrid.dto.GeminiStructuredOutput;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Validates raw Gemini/provider JSON responses strictly before returning to Android.
 * Enforces allowlisted keys, rejects truncation/safety refusal, rejects prompt injection,
 * rejects financial authority fields, and normalizes structured product attributes.
 */
@Component
public class StructuredResponseValidator {

    private static final int MAX_TEXT_FIELD_CHARS = 120;
    private static final int MAX_LIST_ITEMS = 8;
    private static final long MAX_PLAUSIBLE_VND = 1_000_000_000L;

    private static final Set<String> ALLOWED_TOP_LEVEL_FIELDS = Set.of(
            "productName",
            "brand",
            "variant",
            "packageSize",
            "packageUnit",
            "observedText",
            "productCategoryHint",
            "visiblePriceEvidence",
            "evidence",
            "uncertainty",
            "warnings"
    );

    private static final Set<String> ALLOWED_PRICE_FIELDS = Set.of(
            "amountVnd",
            "currency",
            "rawPriceText",
            "isUnitPriceOnly"
    );

    private static final Set<String> ALLOWED_PACKAGE_UNITS = Set.of(
            "ml", "cl", "dl", "l", "lit", "litre", "liter", "g", "kg", "mg",
            "cai", "goi", "hop", "chai", "lon", "loc", "thung", "tui", "vien"
    );

    private static final List<String> UNSAFE_CONTENT_PATTERNS = List.of(
            "<script",
            "javascript:",
            "ignore previous instructions",
            "system prompt",
            "drop table",
            "select * from"
    );

    private final ObjectMapper objectMapper;

    public StructuredResponseValidator(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public ValidationOutcome validateRawJson(String rawJson, String finishReason) {
        if (finishReason != null && !finishReason.isBlank()) {
            String normalizedReason = finishReason.trim().toUpperCase(Locale.ROOT);
            if ("MAX_TOKENS".equals(normalizedReason)) {
                return ValidationOutcome.rejected("PROVIDER_OUTPUT_TRUNCATED", "Provider response was truncated by MAX_TOKENS");
            }
            if (!"STOP".equals(normalizedReason)) {
                return ValidationOutcome.rejected("PROVIDER_FINISH_" + normalizedReason, "Provider refused or halted output: " + normalizedReason);
            }
        }

        if (rawJson == null || rawJson.isBlank()) {
            return ValidationOutcome.rejected("PROVIDER_EMPTY_OUTPUT", "Provider returned empty response");
        }

        final JsonNode root;
        try {
            root = objectMapper.readTree(rawJson.trim());
        } catch (Exception ex) {
            return ValidationOutcome.rejected("PROVIDER_INVALID_JSON", "Provider output is not valid JSON");
        }

        if (root == null || !root.isObject()) {
            return ValidationOutcome.rejected("PROVIDER_INVALID_SCHEMA", "Provider output must be a JSON object");
        }

        for (String fieldName : root.propertyNames()) {
            if (!ALLOWED_TOP_LEVEL_FIELDS.contains(fieldName)) {
                return ValidationOutcome.rejected(
                        "PROVIDER_UNKNOWN_FIELD",
                        "Provider output contained unallowed field: " + fieldName
                );
            }
        }

        try {
            String productName = readNullableText(root.get("productName"), 120);
            String brand = readNullableText(root.get("brand"), 80);
            String variant = readNullableText(root.get("variant"), 80);
            String packageSize = readPositivePackageSize(root.get("packageSize"));
            String packageUnit = readAllowedUnit(root.get("packageUnit"));
            List<String> observedText = readStringList(root.get("observedText"), MAX_LIST_ITEMS, MAX_TEXT_FIELD_CHARS);
            String categoryHint = readNullableText(root.get("productCategoryHint"), 60);
            GeminiStructuredOutput.VisiblePriceEvidence priceEvidence = readPriceEvidence(root.get("visiblePriceEvidence"));
            List<String> evidence = readStringList(root.get("evidence"), 6, 160);
            List<String> uncertainty = readStringList(root.get("uncertainty"), 6, 160);
            List<String> warnings = readStringList(root.get("warnings"), 6, 160);

            if (productName == null && brand == null && observedText.isEmpty() && uncertainty.isEmpty()) {
                return ValidationOutcome.rejected("PROVIDER_EMPTY_RECOGNITION", "Structured output carried neither recognition nor uncertainty");
            }

            return ValidationOutcome.accepted(new GeminiStructuredOutput(
                    productName,
                    brand,
                    variant,
                    packageSize,
                    packageUnit,
                    observedText,
                    categoryHint,
                    priceEvidence,
                    evidence,
                    uncertainty,
                    warnings
            ));
        } catch (IllegalArgumentException ex) {
            return ValidationOutcome.rejected("PROVIDER_INVALID_SCHEMA", ex.getMessage());
        }
    }

    private String readNullableText(JsonNode node, int maxLen) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isString()) {
            throw new IllegalArgumentException("Expected string field in structured output");
        }
        String trimmed = node.asString().trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > maxLen) {
            throw new IllegalArgumentException("Structured field exceeds maximum length of " + maxLen);
        }
        assertSafeText(trimmed);
        return trimmed;
    }

    private String readPositivePackageSize(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        String raw;
        if (node.isNumber()) {
            raw = node.decimalValue().stripTrailingZeros().toPlainString();
        } else if (node.isString()) {
            raw = node.asString().trim();
            if (raw.isEmpty()) {
                return null;
            }
        } else {
            throw new IllegalArgumentException("packageSize must be string or number");
        }
        if (raw.length() > 16) {
            throw new IllegalArgumentException("packageSize exceeds maximum length");
        }
        String normalizedNumeric = raw.matches("\\d{1,5},\\d{1,3}") ? raw.replace(',', '.') : raw;
        BigDecimal bd;
        try {
            bd = new BigDecimal(normalizedNumeric);
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("packageSize must be numeric");
        }
        if (bd.signum() <= 0 || bd.compareTo(new BigDecimal("100000")) > 0) {
            throw new IllegalArgumentException("packageSize out of valid positive range");
        }
        return bd.stripTrailingZeros().toPlainString();
    }

    private String readAllowedUnit(JsonNode node) {
        String raw = readNullableText(node, 16);
        if (raw == null) {
            return null;
        }
        String lower = raw.toLowerCase(Locale.ROOT)
                .replace("litres", "l")
                .replace("liters", "l")
                .replace("litre", "l")
                .replace("liter", "l")
                .replace("lít", "lit")
                .replace("grams", "g")
                .replace("gram", "g")
                .replace("gói", "goi")
                .replace("hộp", "hop")
                .replace("cái", "cai")
                .replace("lốc", "loc")
                .replace("thùng", "thung")
                .replace("túi", "tui")
                .replace("viên", "vien");
        if ("gr".equals(lower)) {
            lower = "g";
        }
        if (!ALLOWED_PACKAGE_UNITS.contains(lower)) {
            throw new IllegalArgumentException("Unsupported packageUnit: " + raw);
        }
        return "lit".equals(lower) ? "l" : lower;
    }

    private List<String> readStringList(JsonNode node, int maxItems, int maxChars) {
        if (node == null || node.isNull()) {
            return List.of();
        }
        if (!node.isArray()) {
            throw new IllegalArgumentException("Expected array in structured output");
        }
        if (node.size() > maxItems) {
            throw new IllegalArgumentException("Array exceeds max items: " + maxItems);
        }
        List<String> out = new ArrayList<>();
        for (JsonNode item : node) {
            String value = readNullableText(item, maxChars);
            if (value != null) {
                out.add(value);
            }
        }
        return List.copyOf(out);
    }

    private GeminiStructuredOutput.VisiblePriceEvidence readPriceEvidence(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isObject()) {
            throw new IllegalArgumentException("visiblePriceEvidence must be an object");
        }
        for (String key : node.propertyNames()) {
            if (!ALLOWED_PRICE_FIELDS.contains(key)) {
                throw new IllegalArgumentException("Unallowed field inside visiblePriceEvidence: " + key);
            }
        }
        Long amountVnd = null;
        JsonNode amountNode = node.get("amountVnd");
        if (amountNode != null && !amountNode.isNull()) {
            if (!amountNode.isIntegralNumber()) {
                throw new IllegalArgumentException("visiblePriceEvidence.amountVnd must be an integer");
            }
            long val = amountNode.asLong();
            if (val <= 0 || val > MAX_PLAUSIBLE_VND) {
                throw new IllegalArgumentException("visiblePriceEvidence.amountVnd out of valid range");
            }
            amountVnd = val;
        }
        String currency = readNullableText(node.get("currency"), 8);
        if (currency != null && !"VND".equalsIgnoreCase(currency)) {
            throw new IllegalArgumentException("Unsupported price currency: " + currency);
        }
        String rawPriceText = readNullableText(node.get("rawPriceText"), 40);
        JsonNode unitOnlyNode = node.get("isUnitPriceOnly");
        boolean isUnitPriceOnly = unitOnlyNode == null || unitOnlyNode.isNull() || unitOnlyNode.asBoolean(true);

        if (amountVnd == null && rawPriceText == null) {
            return null;
        }
        return new GeminiStructuredOutput.VisiblePriceEvidence(
                amountVnd,
                currency == null ? "VND" : "VND",
                rawPriceText,
                isUnitPriceOnly
        );
    }

    private static void assertSafeText(String value) {
        String lower = value.toLowerCase(Locale.ROOT);
        for (String bad : UNSAFE_CONTENT_PATTERNS) {
            if (lower.contains(bad)) {
                throw new IllegalArgumentException("Structured output rejected unsafe content");
            }
        }
    }

    public record ValidationOutcome(
            boolean accepted,
            GeminiStructuredOutput output,
            String errorCode,
            String errorMessage
    ) {
        static ValidationOutcome accepted(GeminiStructuredOutput output) {
            return new ValidationOutcome(true, output, null, null);
        }

        static ValidationOutcome rejected(String errorCode, String errorMessage) {
            return new ValidationOutcome(false, null, errorCode, errorMessage);
        }
    }
}
