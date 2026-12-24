package com.moneylens.backend.buddy;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
public class GeminiBuddyProvider implements BuddyProvider {
    private final ObjectMapper mapper;
    private final String key;
    private final String model;
    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    public GeminiBuddyProvider(ObjectMapper mapper,
            @Value("${moneylens.buddy.api-key:}") String key,
            @Value("${moneylens.buddy.model:}") String model) {
        this.mapper = mapper;
        this.key = key;
        this.model = model;
    }

    public record LiveResult(String text, int httpStatus, long latencyMs,
            int promptTokens, int outputTokens, int totalTokens, String finishReason) {}

    @Override
    public String generate(BuddyRequest request) {
        return generateDetailed(request).text();
    }

    public LiveResult generateDetailed(BuddyRequest request) {
        if (key.isBlank() || !model.matches("[a-zA-Z0-9._-]+")) throw new Failure(503);
        String instruction = "translate".equals(request.mode())
                ? "Translate the user's text to " + ("vi".equals(request.targetLanguage()) ? "Vietnamese" : "English")
                    + ". Return only the translation."
                : "Bạn là MoneyLens Buddy. Trả lời tiếng Việt ngắn gọn, kết luận trước. Chỉ giải thích kiến thức chung về quản lý chi tiêu cá nhân. Không suy đoán số liệu tài khoản, không bịa số liệu hoặc cam kết kết quả tài chính. Khi thiếu thông tin, nói rõ giới hạn."
                    ;
        var contents = request.messages().stream().map(message -> Map.of(
                "role", "assistant".equals(message.role()) ? "model" : "user",
                "parts", List.of(Map.of("text", message.text())))).toList();
        var payload = Map.of(
                "systemInstruction", Map.of("parts", List.of(Map.of("text", instruction))),
                "contents", contents,
                "generationConfig", Map.of("maxOutputTokens", request.maxOutputTokens()));
        try {
            var httpRequest = HttpRequest.newBuilder()
                    .uri(URI.create("https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent"))
                    .timeout(Duration.ofSeconds(12))
                    .header("Content-Type", "application/json")
                    .header("x-goog-api-key", key)
                    .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(payload)))
                    .build();
            long started = System.nanoTime();
            var response = client.send(httpRequest, HttpResponse.BodyHandlers.ofString());
            long latencyMs = Duration.ofNanos(System.nanoTime() - started).toMillis();
            if (response.statusCode() == 429) throw new Failure(429);
            if (response.statusCode() != 200) throw new Failure(503);
            JsonNode root = mapper.readTree(response.body());
            JsonNode parts = root.path("candidates").path(0).path("content").path("parts");
            StringBuilder text = new StringBuilder();
            for (JsonNode part : parts) {
                if (!part.path("thought").asBoolean(false)) text.append(part.path("text").asText(""));
            }
            if (text.isEmpty()) throw new Failure(503);
            JsonNode usage = root.path("usageMetadata");
            String answer = text.toString();
            return new LiveResult(answer, response.statusCode(), latencyMs,
                    usage.path("promptTokenCount").asInt(-1),
                    usage.path("candidatesTokenCount").asInt(-1),
                    usage.path("totalTokenCount").asInt(-1),
                    root.path("candidates").path(0).path("finishReason").asText("UNKNOWN"));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Failure(503);
        } catch (IOException | RuntimeException e) {
            if (e instanceof Failure failure) throw failure;
            throw new Failure(503);
        }
    }
}
