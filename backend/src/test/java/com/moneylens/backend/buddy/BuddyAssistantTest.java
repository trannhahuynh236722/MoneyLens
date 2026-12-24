package com.moneylens.backend.buddy;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;

class BuddyAssistantTest {
    private final Clock clock = Clock.fixed(Instant.ofEpochSecond(120), ZoneOffset.UTC);
    private final AtomicInteger calls = new AtomicInteger();
    private final BuddyProvider provider = request -> {
        calls.incrementAndGet();
        return "Reply";
    };

    private BuddyRequest chat() {
        return new BuddyRequest("chat", List.of(
                new BuddyRequest.Message("user", "My cat is May"),
                new BuddyRequest.Message("assistant", "Hello May"),
                new BuddyRequest.Message("user", "What is the name?")), null, 384);
    }

    @Test
    void androidJsonContractAndTranslation() throws Exception {
        var mapper = new ObjectMapper();
        var request = mapper.readValue("""
                {"mode":"translate","messages":[{"role":"user","text":"Good morning"}],
                 "targetLanguage":"vi","maxOutputTokens":384}
                """, BuddyRequest.class);
        var service = new BuddyService(provider, new BuddyQuota(clock, 5, 30), true);
        assertEquals("Reply", service.respond("1", request));
        var json = mapper.readTree(mapper.writeValueAsString(new BuddyController.Reply("Xin chào")));
        assertEquals("Xin chào", json.path("text").asText());
        assertEquals("Reply", service.respond("1", chat()));
        assertEquals(2, calls.get());
    }

    @Test
    void chatNeverForwardsHistoryOrPersonalFinance() {
        var received = new java.util.concurrent.atomic.AtomicReference<BuddyRequest>();
        var service = new BuddyService(request -> { received.set(request); return "Reply"; },
                new BuddyQuota(clock, 5, 30), true);
        service.respond("1", chat());
        assertEquals(List.of(new BuddyRequest.Message("user", "What is the name?")), received.get().messages());
        service.respond("1", new BuddyRequest("chat", List.of(new BuddyRequest.Message("user",
                "Quy tắc ngân sách 50/30/20 là gì?")), null, 384));
        assertEquals(1, received.get().messages().size());
        received.set(null);
        assertThrows(IllegalArgumentException.class, () -> service.respond("1", new BuddyRequest("chat",
                List.of(new BuddyRequest.Message("user", "Tôi đã chi 500.000đ là bao nhiêu?")), null, 384)));
        assertNull(received.get());
    }

    @Test
    void disabledAndInvalidRequestsNeverCallProvider() {
        var quota = new BuddyQuota(clock, 5, 30);
        var disabled = new BuddyService(provider, quota, false);
        assertEquals(503, assertThrows(BuddyProvider.Failure.class, () -> disabled.respond("1", chat())).status());
        var service = new BuddyService(provider, quota, true);
        assertThrows(IllegalArgumentException.class, () -> service.respond("1",
                new BuddyRequest("chat", chat().messages(), null, 385)));
        assertThrows(IllegalArgumentException.class, () -> service.respond("1",
                new BuddyRequest("translate", chat().messages(), "vi", 384)));
        assertThrows(IllegalArgumentException.class, () -> service.respond("1",
                new BuddyRequest("chat", List.of(new BuddyRequest.Message("system", "x")), null, 384)));
        assertThrows(IllegalArgumentException.class, () -> service.respond("1",
                new BuddyRequest("chat", List.of(new BuddyRequest.Message("user", "x".repeat(1001))), null, 384)));
        assertEquals(0, calls.get());
    }

    @Test
    void quotaIsIndependentAndFailuresAreNotRetried() {
        var quota = new BuddyQuota(clock, 1, 2);
        var service = new BuddyService(provider, quota, true);
        service.respond("1", chat());
        assertEquals(429, assertThrows(BuddyProvider.Failure.class, () -> service.respond("1", chat())).status());
        service.respond("2", chat());
        assertEquals(429, assertThrows(BuddyProvider.Failure.class, () -> service.respond("3", chat())).status());
        assertEquals(2, calls.get());
        for (int status : new int[]{429, 503}) {
            var failing = new BuddyService(request -> {
                calls.incrementAndGet();
                throw new BuddyProvider.Failure(status);
            }, new BuddyQuota(clock, 5, 30), true);
            int before = calls.get();
            assertEquals(status, assertThrows(BuddyProvider.Failure.class, () -> failing.respond("1", chat())).status());
            assertEquals(before + 1, calls.get());
        }
    }
}
