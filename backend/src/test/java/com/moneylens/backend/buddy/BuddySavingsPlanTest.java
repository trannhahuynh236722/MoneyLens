package com.moneylens.backend.buddy;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class BuddySavingsPlanTest {
    @Test void computesHypotheticalDailyMinimumWithVietnameseGrouping() {
        assertEquals("Kế hoạch giả định: 500.000đ trong 30 ngày; cần tối thiểu 16.667đ/ngày (làm tròn lên).",
                BuddySavingsPlan.forQuestion("Ví dụ giả định: cách tiết kiệm 500.000đ trong 30 ngày?"));
        assertEquals("Kế hoạch giả định: 600.000đ trong 30 ngày; cần tối thiểu 20.000đ/ngày (làm tròn lên).",
                BuddySavingsPlan.forQuestion("Giả định tiết kiệm 600,000 VND trong 30 ngày"));
    }

    @Test void savedMockResponseHasCompleteFinishReasonAndCanonicalNumbers() throws Exception {
        var mapper = new tools.jackson.databind.ObjectMapper();
        var fixture = mapper.readTree(java.nio.file.Files.readString(
                java.nio.file.Path.of("../qa/buddy-ai-03b1-mock-response.json")));
        assertEquals("mock-offline", fixture.path("source").asText());
        assertEquals("STOP", fixture.path("finishReason").asText());
        assertEquals(384, fixture.path("maxOutputTokens").asInt());
        assertTrue(fixture.path("text").asText().startsWith(
                BuddySavingsPlan.forQuestion("Ví dụ giả định: tiết kiệm 500.000đ trong 30 ngày")));
    }

    @Test void refusesPersonalOrIncompleteAmounts() {
        assertNull(BuddySavingsPlan.forQuestion("Tôi cần tiết kiệm 500.000đ trong 30 ngày"));
        assertNull(BuddySavingsPlan.forQuestion("Ví dụ tiết kiệm 500.000đ"));
        assertNull(BuddySavingsPlan.forQuestion("Ví dụ tiết kiệm 500.000đ trong 0 ngày"));
    }
}
