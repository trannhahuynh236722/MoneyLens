package com.moneylens.backend.smartsnap.hybrid;

import com.moneylens.backend.smartsnap.credit.SmartSnapAnalysisMode;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Real Google Gemini REST API client (v1beta generateContent).
 * - Uses API key strictly via `x-goog-api-key` HTTP header (never query string or Android client).
 * - Enforces Free-Tier-eligible model allowlist, HTTPS endpoint validation, zero Grounding/Search/Maps tools,
 *   model-compatible thinkingConfig, bounded maxOutputTokens, strict responseSchema JSON output, and ZERO automatic retries.
 * - Does not fall back to paid models or alternate keys on failure/429/402/503.
 */
public class GeminiDeepAnalysisProvider implements DeepAnalysisProvider {

    private final SmartSnapHybridProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public GeminiDeepAnalysisProvider(
            SmartSnapHybridProperties properties,
            ObjectMapper objectMapper,
            HttpClient httpClient
    ) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.httpClient = httpClient;
    }

    @Override
    public String providerType() {
        return "GEMINI";
    }

    @Override
    public String modelName() {
        return properties.modelName();
    }

    @Override
    public boolean isAvailable() {
        return properties.isRealProviderConfigured();
    }

    record HttpEvidence(int status, long latencyMs, String body) {}

    @Override
    public ProviderResult analyze(ProviderRequest request) {
        return analyzeWithEvidence(request, null);
    }

    // The benchmark supplies a per-attempt sink; production callers retain no raw HTTP body.
    ProviderResult analyzeWithEvidence(ProviderRequest request, Consumer<HttpEvidence> evidenceSink) {
        if (!isAvailable() || !properties.isValidBaseUrlForGemini()) {
            return new ProviderResult.Failure(
                    FailureKind.DISABLED,
                    "GEMINI_NOT_CONFIGURED",
                    "Gemini Free Tier provider is disabled or misconfigured",
                    503,
                    0L
            );
        }
        if (properties.allowGroundings()) {
            return new ProviderResult.Failure(
                    FailureKind.DISABLED,
                    "GROUNDING_FORBIDDEN",
                    "Paid grounding tools are disabled by Zero-Cost policy",
                    503,
                    0L
            );
        }

        long startNs = System.nanoTime();
        String requestBodyJson = buildGenerateContentPayload(request);
        HttpRequest httpRequest = generateContentRequest(properties.baseUrl(), properties.modelName(),
                properties.readTimeoutMs(), properties.apiKey(), requestBodyJson);

        try {
            HttpResponse<String> response = httpClient.send(httpRequest, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            long latencyMs = (System.nanoTime() - startNs) / 1_000_000L;
            int status = response.statusCode();
            if (evidenceSink != null) {
                String body = redactBenchmarkCredentials(response.body(), properties.apiKey());
                evidenceSink.accept(new HttpEvidence(status, latencyMs, body));
            }

            if (status == 429) {
                return new ProviderResult.Failure(
                        FailureKind.RATE_LIMITED_429,
                        "GEMINI_RATE_LIMITED",
                        "Gemini Free Tier rate limit reached (HTTP 429); falling back to local AI",
                        429,
                        latencyMs
                );
            }
            if (status == 402) {
                return new ProviderResult.Failure(
                        FailureKind.BILLING_REQUIRED_402,
                        "GEMINI_BILLING_REQUIRED",
                        "Gemini rejected request with HTTP 402; paid fallback is prohibited",
                        402,
                        latencyMs
                );
            }
            if (status == 503) {
                return new ProviderResult.Failure(
                        FailureKind.UPSTREAM_ERROR,
                        "GEMINI_SERVICE_UNAVAILABLE",
                        "Gemini Free Tier service temporarily unavailable (HTTP 503); falling back to local AI",
                        503,
                        latencyMs
                );
            }
            if (status < 200 || status >= 300) {
                return new ProviderResult.Failure(
                        FailureKind.UPSTREAM_ERROR,
                        "GEMINI_UPSTREAM_ERROR",
                        "Gemini returned upstream status " + status,
                        status,
                        latencyMs
                );
            }

            return parseGeminiResponse(response.body(), status, latencyMs);
        } catch (HttpTimeoutException ex) {
            long latencyMs = (System.nanoTime() - startNs) / 1_000_000L;
            return new ProviderResult.Failure(
                    FailureKind.TIMEOUT_UNCERTAIN,
                    "GEMINI_TIMEOUT",
                    "Gemini request timed out",
                    504,
                    latencyMs
            );
        } catch (IOException ex) {
            long latencyMs = (System.nanoTime() - startNs) / 1_000_000L;
            return new ProviderResult.Failure(
                    FailureKind.NETWORK_UNCERTAIN,
                    "GEMINI_IO_ERROR",
                    "Gemini network communication failed",
                    502,
                    latencyMs
            );
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            long latencyMs = (System.nanoTime() - startNs) / 1_000_000L;
            return new ProviderResult.Failure(
                    FailureKind.NETWORK_UNCERTAIN,
                    "GEMINI_INTERRUPTED",
                    "Gemini request interrupted",
                    502,
                    latencyMs
            );
        }
    }

    String buildGenerateContentPayload(ProviderRequest request) {
        String promptText = buildUserPrompt(request);
        String imageB64 = Base64.getEncoder().encodeToString(request.sanitizedImageBytes());

        Map<String, Object> inlineData = new LinkedHashMap<>();
        inlineData.put("mimeType", request.mimeType());
        inlineData.put("data", imageB64);

        // Place text prompt BEFORE image part per Gemini Image Understanding guidance
        Map<String, Object> textPart = Map.of("text", promptText);
        Map<String, Object> imagePart = Map.of("inlineData", inlineData);

        Map<String, Object> content = new LinkedHashMap<>();
        content.put("role", "user");
        content.put("parts", List.of(textPart, imagePart));

        Map<String, Object> systemInstruction = Map.of(
                "parts", List.of(Map.of("text",
                        "You are MoneyLens product recognition assistant. Return ONLY valid JSON matching the schema. "
                                + "Identify packaged retail products ONLY from actually visible text and packaging clues in the cropped image; list up to 8 key visible tokens (brand, product name, variant, size) in observedText[] (strictly <= 8 items; keep evidence[], uncertainty[], warnings[] concise with <= 6 items each). "
                                + "Return concise productName, brand, variant, and productCategoryHint (e.g. 'Mỹ phẩm', 'Chăm sóc cá nhân', 'Ăn uống', 'Đồ gia dụng') using standard Vietnamese diacritics when clearly identifiable from packaging. "
                                + "Separate brand, variant, packageSize (numeric quantity only, e.g. '180', '1', '80'), and packageUnit (unit only, e.g. 'ml', 'L', 'g', 'kg'). "
                                + "NEVER guess an unseen purchase price (set visiblePriceEvidence=null unless a price tag is clearly printed), NEVER invent a barcode, NEVER decide transaction/wallet/category IDs. "
                                + "NEVER treat a generic label (e.g. 'Drink', 'Bottle', 'Food', 'Can') as a verified SKU; leave productName and other uncertain fields null and list doubts in uncertainty[]."))
        );

        Map<String, Object> thinkingConfig = new LinkedHashMap<>();
        thinkingConfig.put("thinkingLevel", properties.resolvedThinkingLevel().toUpperCase(Locale.ROOT));
        thinkingConfig.put("includeThoughts", false);

        Map<String, Object> generationConfig = new LinkedHashMap<>();
        generationConfig.put("temperature", 0.1);
        generationConfig.put("maxOutputTokens", properties.maxOutputTokens());
        generationConfig.put("thinkingConfig", thinkingConfig);
        generationConfig.put("responseMimeType", "application/json");
        generationConfig.put("responseSchema", buildResponseSchema());

        Map<String, Object> root = new LinkedHashMap<>();
        root.put("systemInstruction", systemInstruction);
        root.put("contents", List.of(content));
        root.put("generationConfig", generationConfig);
        return objectMapper.writeValueAsString(root);
    }

    private static String buildUserPrompt(ProviderRequest request) {
        StringBuilder sb = new StringBuilder();
        sb.append("Analyze this sanitized cropped product image (mode=").append(request.analysisMode().name()).append("). ");
        if (request.barcodeHint() != null && !request.barcodeHint().isBlank()) {
            sb.append("On-device barcode hint: ").append(request.barcodeHint()).append(". ");
        }
        if (request.ocrHint() != null && !request.ocrHint().isBlank()) {
            sb.append("Short non-sensitive OCR excerpt: ").append(request.ocrHint()).append(". ");
        }
        if (request.analysisMode() == SmartSnapAnalysisMode.DEEP_RECEIPT_REDACTED) {
            sb.append("This is a redacted non-sensitive crop; extract only visible product/item descriptions and any visible unit price label.");
        } else {
            sb.append("Extract productName, brand, variant (e.g. flavor/sugar level), packageSize, packageUnit, observedText, productCategoryHint, visiblePriceEvidence (only if a price tag is clearly printed in the image), evidence, uncertainty, warnings.");
        }
        return sb.toString();
    }

    static Map<String, Object> buildResponseSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("productName", Map.of("type", "STRING", "nullable", true));
        props.put("brand", Map.of("type", "STRING", "nullable", true));
        props.put("variant", Map.of("type", "STRING", "nullable", true));
        props.put("packageSize", Map.of("type", "STRING", "nullable", true));
        props.put("packageUnit", Map.of("type", "STRING", "nullable", true));
        props.put("observedText", Map.of("type", "ARRAY", "items", Map.of("type", "STRING"), "maxItems", 8));
        props.put("productCategoryHint", Map.of("type", "STRING", "nullable", true));

        Map<String, Object> priceProps = new LinkedHashMap<>();
        priceProps.put("amountVnd", Map.of("type", "INTEGER", "nullable", true));
        priceProps.put("currency", Map.of("type", "STRING", "nullable", true));
        priceProps.put("rawPriceText", Map.of("type", "STRING", "nullable", true));
        priceProps.put("isUnitPriceOnly", Map.of("type", "BOOLEAN"));
        props.put("visiblePriceEvidence", Map.of(
                "type", "OBJECT",
                "nullable", true,
                "properties", priceProps
        ));

        props.put("evidence", Map.of("type", "ARRAY", "items", Map.of("type", "STRING"), "maxItems", 6));
        props.put("uncertainty", Map.of("type", "ARRAY", "items", Map.of("type", "STRING"), "maxItems", 6));
        props.put("warnings", Map.of("type", "ARRAY", "items", Map.of("type", "STRING"), "maxItems", 6));

        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "OBJECT");
        schema.put("properties", props);
        schema.put("required", List.of("observedText", "evidence", "uncertainty", "warnings"));
        return schema;
    }

    private ProviderResult parseGeminiResponse(String responseBody, int status, long latencyMs) {
        try {
            JsonNode root = objectMapper.readTree(responseBody);
            JsonNode promptFeedback = root.get("promptFeedback");
            if (promptFeedback != null && promptFeedback.hasNonNull("blockReason")) {
                return new ProviderResult.Failure(
                        FailureKind.SAFETY_OR_POLICY_BLOCKED,
                        "GEMINI_PROMPT_BLOCKED",
                        "Prompt blocked by Gemini safety/policy filter",
                        status,
                        latencyMs
                );
            }

            JsonNode candidates = root.get("candidates");
            if (candidates == null || !candidates.isArray() || candidates.isEmpty()) {
                return new ProviderResult.Failure(
                        FailureKind.INVALID_OR_EMPTY_RESPONSE,
                        "GEMINI_NO_CANDIDATES",
                        "Gemini returned no candidate responses",
                        status,
                        latencyMs
                );
            }

            JsonNode first = candidates.get(0);
            String finishReason = first.hasNonNull("finishReason") ? first.get("finishReason").asString() : "STOP";
            StringBuilder textBuilder = new StringBuilder();
            JsonNode parts = first.path("content").path("parts");
            if (parts.isArray()) {
                for (JsonNode part : parts) {
                    if (part.hasNonNull("text")) {
                        textBuilder.append(part.get("text").asString());
                    }
                }
            }

            JsonNode usage = root.get("usageMetadata");
            Integer inputTokens = (usage != null && usage.hasNonNull("promptTokenCount"))
                    ? usage.get("promptTokenCount").asInt()
                    : null;
            Integer candidatesTokens = (usage != null && usage.hasNonNull("candidatesTokenCount"))
                    ? usage.get("candidatesTokenCount").asInt()
                    : null;
            Integer thoughtsTokens = (usage != null && usage.hasNonNull("thoughtsTokenCount"))
                    ? usage.get("thoughtsTokenCount").asInt()
                    : null;
            Integer outputTokens = (candidatesTokens != null || thoughtsTokens != null)
                    ? (candidatesTokens == null ? 0 : candidatesTokens) + (thoughtsTokens == null ? 0 : thoughtsTokens)
                    : null;

            return new ProviderResult.Success(
                    textBuilder.toString(),
                    finishReason,
                    inputTokens,
                    outputTokens,
                    status,
                    latencyMs
            );
        } catch (Exception ex) {
            return new ProviderResult.Failure(
                    FailureKind.INVALID_OR_EMPTY_RESPONSE,
                    "GEMINI_RESPONSE_PARSE_ERROR",
                    "Failed to parse Gemini API envelope",
                    status,
                    latencyMs
            );
        }
    }

    String redactForEvidence(String text) {
        return redactBenchmarkCredentials(text, properties.apiKey());
    }

    static String redactBenchmarkCredentials(String text, String apiKey) {
        return text.replace(apiKey, "[REDACTED]")
                .replaceAll("(?i)Bearer\\s+[A-Za-z0-9._~+/=-]+", "Bearer [REDACTED]")
                .replaceAll("(?i)(\"(?:access_token|refresh_token|id_token|api[_-]?key|x-goog-api-key|authorization)\"\\s*:\\s*\")[^\"]*",
                        "$1[REDACTED]");
    }

    static HttpRequest generateContentRequest(String baseUrl, String model, int timeoutMs, String key, String json) {
        return HttpRequest.newBuilder().uri(URI.create(buildEndpointUrl(baseUrl, model)))
                .timeout(Duration.ofMillis(timeoutMs))
                .header("Content-Type", "application/json; charset=utf-8")
                .header("x-goog-api-key", key)
                .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8)).build();
    }

    private static String buildEndpointUrl(String baseUrl, String modelName) {
        String trimmed = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        return trimmed + "/v1beta/models/" + modelName + ":generateContent";
    }
}
