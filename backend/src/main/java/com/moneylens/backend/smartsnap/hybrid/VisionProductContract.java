package com.moneylens.backend.smartsnap.hybrid;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

final class VisionProductContract {
    private static final Set<String> LEGACY_FIELDS = Set.of("name", "type", "category", "brand", "description");
    private static final Set<String> CANDIDATE_FIELDS = Set.of(
            "captureType", "name", "type", "category", "brand", "description", "priceEvidencePresent", "visiblePriceText");
    private static final Set<String> TEXT_FIELDS = Set.of("name", "type", "category", "brand", "description");
    private static final Pattern UNSUPPORTED = Pattern.compile(
            "[₫$€£¥₹]|\\b(?:vnd|vnđ|usd|eur|jpy|đơn giá|thành tiền|tổng tiền|số tiền|thanh toán|"
            + "giảm giá|miễn phí|price|cost|paid|đã mua|ngày mua|hóa đơn|hoá đơn|receipt|invoice)\\b"
            + "|\\bgiá\\s*(?:[:=]|là\\b|\\d)|\\d[\\d.,\\s]*(?:đ(?:ồng)?|k|nghìn|ngàn|triệu|tỷ)\\b"
            + "|\\b(?:một|hai|ba|bốn|năm|sáu|bảy|tám|chín|mười|trăm|nghìn|ngàn|triệu|tỷ)\\s+(?:đồng|đô|euro)\\b"
            + "|^[+-]?\\d[\\d.,\\s]*$", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.UNICODE_CHARACTER_CLASS);
    private static final Pattern PRICE_EVIDENCE_PATTERN = Pattern.compile(
            "(?:[₫$€£¥₹]|\\b(?:vnd|vnđ|usd|eur|jpy|đ|k|nghìn|ngàn|triệu)\\b|\\d[\\d.,]{1,12})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.UNICODE_CHARACTER_CLASS);
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    record ValidatedCandidate(String captureType, String name, String type, String category, String brand,
                              String description, boolean priceEvidencePresent, String visiblePriceText) {}

    record Suggestion(String title, String itemType, String category, String brand, String modelObservation,
                      String source, boolean needsUserReview, Long amount, String purchaseDate,
                      String merchantName, String currency, String draftId) {
        Suggestion withDraft(String id) {
            return new Suggestion(title, itemType, category, brand, modelObservation, source, needsUserReview,
                    amount, purchaseDate, merchantName, currency, id);
        }
    }

    static Suggestion parseEnvelope(String raw, Set<String> categories, String source) {
        String candidateText = extractCandidateText(raw);
        ValidatedCandidate validated = validateCandidate(candidateText, categories);
        return mapToSuggestion(validated, source);
    }

    /**
     * New account-aware inference path. Legacy Set-based replay remains strict and unchanged.
     * Category labels are resolved before the same strict validator; all other fields remain untouched.
     */
    static Suggestion parseEnvelope(String raw, Map<String, String> activeCategories, String source) {
        String text = normalizeCategory(extractCandidateText(raw), activeCategories);
        ValidatedCandidate candidate = validateCandidate(text, activeCategories.keySet());
        String title = candidate.name() == null ? null : safeEditableTitle(candidate.type(), candidate.brand());
        // AI-reported brand and detailed name remain observations, not verified draft facts.
        String observation = "AI chưa xác minh: " + JSON.writeValueAsString(Map.of(
                "name", candidate.name() == null ? "" : candidate.name(),
                "brand", candidate.brand() == null ? "" : candidate.brand(),
                "description", candidate.description() == null ? "" : candidate.description()));
        return new Suggestion(title, candidate.type(), candidate.category(), null, observation,
                source, true, null, null, null, null, null);
    }

    static String normalizeCategory(String candidateJson, Map<String, String> activeCategories) {
        JsonNode candidate = parse(candidateJson, 4096);
        // Do not let normalization repair malformed structure, or silently assign/clear UNKNOWN data.
        if (!candidate.isObject() || candidate.size() != CANDIDATE_FIELDS.size()
                || !CANDIDATE_FIELDS.stream().allMatch(candidate::has)) throw invalid();
        JsonNode category = candidate.path("category");
        if (!category.isString()) throw invalid();
        if ("PRODUCT".equals(candidate.path("captureType").asString())) {
            String resolved = VisionProductCategoryNormalizer.resolve(category.asString(), activeCategories).categoryId();
            ((tools.jackson.databind.node.ObjectNode) candidate).put("category", resolved == null ? "" : resolved);
        }
        return JSON.writeValueAsString(candidate);
    }

    private static String safeEditableTitle(String itemType, String reportedBrand) {
        if (itemType == null || itemType.length() > 60
                || (reportedBrand != null && VisionProductCategoryNormalizer.normalize(itemType)
                        .contains(VisionProductCategoryNormalizer.normalize(reportedBrand)))
                || itemType.codePoints().anyMatch(Character::isDigit)
                || java.util.regex.Pattern.compile(
                        "không dây|có dây|bluetooth|wi[ -]?fi|wireless|gaming|\\b(?:pro|max|ultra)\\b",
                        Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE).matcher(itemType).find()) {
            return "Vật phẩm cần xác nhận";
        }
        return itemType;
    }

    /** Envelope parser: validates provider envelope and strips opaque thoughtSignature metadata. */
    static String extractCandidateText(String raw) {
        JsonNode envelope = parse(raw, 65536);
        JsonNode version = envelope.path("modelVersion");
        if (!envelope.isObject() || (!version.isMissingNode()
                && (!version.isString() || !version.asString().matches("gemini-3\\.5-flash-lite(?:-[a-z0-9][a-z0-9.-]{0,39})?")))) {
            throw invalid();
        }
        JsonNode candidates = envelope.path("candidates");
        if (!candidates.isArray() || candidates.size() != 1) throw invalid();
        JsonNode candidate = candidates.get(0);
        JsonNode parts = candidate.path("content").path("parts");
        if (!"STOP".equals(candidate.path("finishReason").asString("")) || !parts.isArray() || parts.size() != 1) {
            throw invalid();
        }
        JsonNode part = parts.get(0);
        if (!part.isObject() || !part.path("text").isString()
                || !Set.of("text", "thoughtSignature").containsAll(part.propertyNames())) throw invalid();
        JsonNode signature = part.path("thoughtSignature");
        if (!signature.isMissingNode() && (!signature.isString() || signature.asString().isEmpty()
                || !signature.asString().chars().allMatch(ch -> ch >= 33 && ch <= 126))) throw invalid();
        return part.path("text").asString();
    }

    /** Candidate validator: enforces the 8-field flat schema (plus 5-field legacy QA replay). */
    static ValidatedCandidate validateCandidate(String candidateJson, Set<String> categories) {
        JsonNode product = parse(candidateJson, 4096);
        if (!product.isObject()) throw invalid();
        boolean is8Field = product.size() == CANDIDATE_FIELDS.size() && CANDIDATE_FIELDS.stream().allMatch(product::has);
        boolean isLegacy5Field = product.size() == LEGACY_FIELDS.size() && LEGACY_FIELDS.stream().allMatch(product::has);
        if (!is8Field && !isLegacy5Field) throw invalid();

        String captureType = "PRODUCT";
        boolean priceEvidencePresent = false;
        String visiblePriceText = null;
        if (is8Field) {
            JsonNode capNode = product.get("captureType");
            JsonNode priceFlagNode = product.get("priceEvidencePresent");
            JsonNode priceTextNode = product.get("visiblePriceText");
            if (!capNode.isString() || !priceFlagNode.isBoolean() || !priceTextNode.isString()) throw invalid();
            captureType = capNode.asString().strip();
            if (!"PRODUCT".equals(captureType) && !"UNKNOWN".equals(captureType)) throw invalid();
            priceEvidencePresent = priceFlagNode.asBoolean();
            String rawPrice = priceTextNode.asString().strip();
            if (rawPrice.length() > 120 || hasControlOrFormat(rawPrice)) throw invalid();
            visiblePriceText = rawPrice.isEmpty() ? null : rawPrice;
            if (priceEvidencePresent) {
                if (visiblePriceText == null || !PRICE_EVIDENCE_PATTERN.matcher(visiblePriceText).find()) {
                    throw invalid();
                }
            } else if (visiblePriceText != null) {
                throw invalid();
            }
        }

        Map<String, String> values = new HashMap<>();
        for (String field : TEXT_FIELDS) {
            JsonNode node = product.get(field);
            if (!node.isString()) throw invalid();
            String value = node.asString().strip();
            if (value.length() > ("description".equals(field) ? 240 : 120)
                    || hasControlOrFormat(value)
                    || (!"category".equals(field) && UNSUPPORTED.matcher(value).find())) throw invalid();
            values.put(field, value.isEmpty() ? null : value);
        }
        String category = values.get("category");
        String name = values.get("name");
        if (category != null && !categories.contains(category)) throw invalid();
        if ("UNKNOWN".equals(captureType) && (name != null || category != null || values.get("type") != null || values.get("brand") != null)) {
            throw invalid();
        }
        if ("PRODUCT".equals(captureType) && name == null && (category != null || values.get("type") != null || values.get("brand") != null)) {
            throw invalid();
        }
        return new ValidatedCandidate(captureType, name, values.get("type"), category, values.get("brand"),
                values.get("description"), priceEvidencePresent, visiblePriceText);
    }

    /** Domain mapper: preserves null amount/merchant/date/currency and enforces mandatory user review. */
    static Suggestion mapToSuggestion(ValidatedCandidate candidate, String source) {
        return new Suggestion(candidate.name(), candidate.type(), candidate.category(), candidate.brand(),
                candidate.description(), source, true, null, null, null, null, null);
    }

    private static boolean hasControlOrFormat(String value) {
        return value.codePoints().anyMatch(ch -> Character.isISOControl(ch) || Character.getType(ch) == Character.FORMAT);
    }

    private static JsonNode parse(String data, int maxBytes) {
        if (data == null || data.length() > maxBytes || data.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > maxBytes) {
            throw invalid();
        }
        try {
            JsonNode node = JSON.readTree(data);
            if (node == null) throw invalid();
            return node;
        } catch (tools.jackson.core.JacksonException exception) {
            // Do not propagate parser diagnostics containing fixture or provider input.
            throw invalid();
        }
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Invalid lightweight Vision result");
    }
}
