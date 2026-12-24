package com.moneylens.backend.buddy;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.JsonNode;

/** Explicit opt-in; never part of the normal offline test suite. */
class BuddyLiveVerificationManual {
    @Test void runTwoApprovedRequestsOnce() throws Exception {
        assertEquals("true", System.getProperty("buddy.live.approved"), "Live approval gate");
        String key = System.getenv("BUDDY_GEMINI_API_KEY");
        assertNotNull(key, "Load Buddy DPAPI secret into this process first");
        assertFalse(key.isBlank());
        String model = System.getenv().getOrDefault("BUDDY_GEMINI_MODEL", "gemini-3.5-flash-lite");
        assertEquals("gemini-3.5-flash-lite", model);
        ObjectMapper mapper = new ObjectMapper();
        JsonNode requests = mapper.readTree(Files.readString(Path.of("../qa/buddy-ai-03b1-live-preflight.json"))).path("requests");
        assertEquals(2, requests.size());
        GeminiBuddyProvider provider = new GeminiBuddyProvider(mapper, key, model);
        BuddyQuota quota = new BuddyQuota(Clock.systemUTC(), 5, 5);
        String previousReply = null;
        long lastStart = 0;
        for (int i = 0; i < 2; i++) {
            if (lastStart != 0) {
                long wait = 15_000 - (System.currentTimeMillis() - lastStart);
                if (wait > 0) Thread.sleep(wait);
            }
            JsonNode spec = requests.path(i);
            List<BuddyRequest.Message> messages = new ArrayList<>();
            for (JsonNode item : spec.path("messages")) {
                String value = item.path("text").asText();
                if ("assistant".equals(item.path("role").asText()) && i == 1) value = previousReply.substring(0, Math.min(400, previousReply.length()));
                messages.add(new BuddyRequest.Message(item.path("role").asText(), value));
            }
            BuddyRequest request = BuddyService.validate(new BuddyRequest("chat", messages, null, 384));
            assertTrue(quota.acquire("live-qa"));
            lastStart = System.currentTimeMillis();
            GeminiBuddyProvider.LiveResult result;
            try {
                result = provider.generateDetailed(request);
            } catch (BuddyProvider.Failure failure) {
                System.out.printf("Buddy live %d: HTTP %d; stopped; no retry%n", i + 1, failure.status());
                throw failure;
            }
            Path report = Path.of("../qa/buddy-ai-03b1-response-" + (i + 1) + ".json");
            Files.writeString(report, mapper.writeValueAsString(Map.of(
                    "request", i + 1, "httpStatus", result.httpStatus(), "latencyMs", result.latencyMs(),
                    "promptTokens", result.promptTokens(), "outputTokens", result.outputTokens(),
                    "totalTokens", result.totalTokens(), "finishReason", result.finishReason(),
                    "text", result.text())));
            System.out.printf("Buddy live %d: HTTP %d, latency=%dms, input=%d, output=%d, total=%d tokens, finishReason=%s%n",
                    i + 1, result.httpStatus(), result.latencyMs(), result.promptTokens(),
                    result.outputTokens(), result.totalTokens(), result.finishReason());
            assertEquals(200, result.httpStatus());
            assertEquals("STOP", result.finishReason(), "Complete answer required");
            assertTrue(result.text().matches("(?s).*[ăâđêôơưĂÂĐÊÔƠƯáàảãạéèẻẽẹíìỉĩịóòỏõọúùủũụ].*"));
            assertTrue(result.outputTokens() > 0 && result.outputTokens() <= 384);
            if (i == 0) {
                assertTrue(result.text().startsWith("Kế hoạch giả định: 500.000đ trong 30 ngày; cần tối thiểu 16.667đ/ngày"));
            } else {
                assertTrue(result.text().toLowerCase().contains("tuần"), "Follow-up context required");
            }
            previousReply = result.text();
        }
    }
}
