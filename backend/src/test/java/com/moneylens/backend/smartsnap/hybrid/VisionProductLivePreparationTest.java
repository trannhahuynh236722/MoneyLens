package com.moneylens.backend.smartsnap.hybrid;

import com.moneylens.backend.smartsnap.hybrid.dto.HybridAnalyzeRequest.CloudConsentAttestation;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.http.HttpRequest;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class VisionProductLivePreparationTest {
    private static final String SHA = "412721c244ba49bf9a9046b30bcf2fe9c81c67e5de51516cab81227740870378";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final SmartSnapHybridProperties properties = mock(SmartSnapHybridProperties.class);
    private final ProviderBudgetGuard budget = mock(ProviderBudgetGuard.class);
    private final ProviderBudgetGuard.DispatchPermit permit = mock(ProviderBudgetGuard.DispatchPermit.class);
    private final VisionProductLivePreparation.DraftAccess drafts = mock(VisionProductLivePreparation.DraftAccess.class);
    private final VisionProductLivePreparation verifier = new VisionProductLivePreparation(properties,
            new CloudPrivacySanitizer(), new ProcessingConsentService(), budget, drafts);
    private String jpeg;

    @BeforeEach void setup() throws IOException {
        jpeg = Base64.getEncoder().encodeToString(Files.readAllBytes(Path.of(
                "../docs/evaluation/gate3c-qa-products/crops/QA01.jpg")));
        when(properties.isRealProviderConfigured()).thenReturn(true);
        when(properties.modelName()).thenReturn("gemini-3.5-flash-lite");
        when(properties.apiKey()).thenReturn("fake-test-key-never-sent");
        when(properties.privacyNoticeVersion()).thenReturn("test-v1");
        when(properties.maxImageBytes()).thenReturn(250000);
        when(properties.readTimeoutMs()).thenReturn(3500);
        when(drafts.belongsTo(1,"draft")).thenReturn(true);
        var sanitized = new CloudPrivacySanitizer().sanitizeAndValidate(jpeg, null, null, 250000);
        when(drafts.hasPayloadApproval(1, "draft", VisionProductLivePreparation.SCOPE, "test-v1",
                SHA, sanitized.sha256Hex())).thenReturn(true);
        when(drafts.activeCategories(1)).thenReturn(Map.of("210","Đồ uống"));
        when(drafts.claimOnce(1,"draft","request-123")).thenReturn(true,false);
        when(budget.reserveForDispatch(eq(1L), anyInt())).thenReturn(permit);
    }

    @Test void fakeTransportSeesSingleSanitizedImageAndFlatSchema() throws Exception {
        var parsed = verifier.verifyWithTransport(1, input("image/jpeg", SHA), request -> {
            assertEquals("https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash-lite:generateContent",
                    request.uri().toString());
            assertEquals(3500,request.timeout().orElseThrow().toMillis());
            var body = JSON.readTree(readBody(request));
            var generation = body.path("generationConfig");
            assertEquals(8,generation.path("responseJsonSchema").path("properties").size());
            assertEquals(1200,generation.path("maxOutputTokens").asInt());
            assertEquals(2,body.path("contents").get(0).path("parts").size());
            String prompt = body.path("contents").get(0).path("parts").get(0).path("text").asString();
            assertTrue(prompt.contains("exact canonical ID"));
            assertTrue(prompt.contains("never its display label"));
            assertTrue(prompt.contains("ID -> display label"));
            assertFalse(prompt.contains("RW-ELEC-01"));
            assertFalse(prompt.contains("expected_"));
            assertFalse(prompt.contains("Sea Makeup"));
            var image=body.path("contents").get(0).path("parts").get(1).path("inlineData");
            assertEquals("image/jpeg",image.path("mimeType").asString());
            assertTrue(image.path("data").asString().startsWith("/9j/"));
            assertFalse(body.toString().contains("fake-test-key-never-sent"));
            return new VisionProductLivePreparation.Reply(200,success("210",400,65));
        });
        assertEquals("210",parsed.category());
        assertNull(parsed.amount());
        assertTrue(parsed.needsUserReview());
        verify(budget).finishDispatch(permit,465,false);
        assertThrows(IllegalStateException.class,
                () -> verifier.verifyWithTransport(1,input("image/jpeg",SHA), request -> fail("Duplicate sent")));
    }

    @Test void blocksWrongOwnerMimeAndConsentHashBeforeAnyAttempt() {
        assertThrows(IllegalArgumentException.class,
                () -> verifier.verifyWithTransport(2,input("image/jpeg",SHA), request -> fail("Foreign owner sent")));
        assertThrows(IllegalArgumentException.class,
                () -> verifier.verifyWithTransport(1,input("image/png",SHA), request -> fail("Unsupported type sent")));
        assertThrows(SmartSnapHybridException.class,
                () -> verifier.verifyWithTransport(1,input("image/jpeg","a".repeat(64)), request -> fail("Wrong consent sent")));
        verifyNoInteractions(budget);
    }

    @Test void sourceConsentAloneDoesNotAuthorizeSanitizedPayload() {
        when(drafts.hasPayloadApproval(eq(1L), eq("draft"), anyString(), anyString(),
                eq(SHA), anyString())).thenReturn(false);
        assertThrows(IllegalArgumentException.class,
                () -> verifier.verifyWithTransport(1, input("image/jpeg", SHA), request -> fail("Unapproved payload sent")));
        verify(drafts, never()).claimOnce(anyLong(), anyString(), anyString());
        verifyNoInteractions(budget);
    }

    @Test void timeoutConsumesExactlyOneAttemptAndDoesNotRetry() {
        var attempted = new AtomicInteger();
        assertThrows(HttpTimeoutException.class, () -> verifier.verifyWithTransport(1,input("image/jpeg",SHA), request -> {
            attempted.incrementAndGet();
            throw new HttpTimeoutException("fake timeout");
        }));
        assertEquals(1,attempted.get());
        verify(budget).finishDispatch(permit,null,false);
    }

    @Test void rateLimitSettlesBudgetAndDoesNotRetry() {
        var attempted = new AtomicInteger();
        assertThrows(IOException.class, () -> verifier.verifyWithTransport(1,input("image/jpeg",SHA), request -> {
            attempted.incrementAndGet();
            return new VisionProductLivePreparation.Reply(429,"{}");
        }));
        assertEquals(1,attempted.get());
        verify(budget).finishDispatch(permit,null,true);
    }

    @Test void rejectsUnavailableOversizedAndMalformedReplies() {
        when(drafts.claimOnce(1, "draft", "request-123")).thenReturn(true);
        for (var reply : List.of(new VisionProductLivePreparation.Reply(503, "{}"),
                new VisionProductLivePreparation.Reply(200, "x".repeat(65_537)),
                new VisionProductLivePreparation.Reply(200, "{invalid"))) {
            var attempts = new AtomicInteger();
            assertThrows(IOException.class, () -> verifier.verifyWithTransport(1, input("image/jpeg", SHA), request -> {
                attempts.incrementAndGet();
                return reply;
            }));
            assertEquals(1, attempts.get());
        }
        verify(budget, times(3)).finishDispatch(permit, null, false);
    }

    @Test void fallsBackForUnavailableCategoryAndRejectsUnverifiedOrExcessTokens() throws Exception {
        when(drafts.claimOnce(1,"draft","request-123")).thenReturn(true);
        var manualCategory = verifier.verifyWithTransport(1,input("image/jpeg",SHA),
                request -> new VisionProductLivePreparation.Reply(200,success("other",100,50)));
        assertNull(manualCategory.category());
        assertTrue(manualCategory.needsUserReview());
        assertThrows(IOException.class, () -> verifier.verifyWithTransport(1,input("image/jpeg",SHA),
                request -> new VisionProductLivePreparation.Reply(200,success("210",2501,50))));
        assertThrows(IOException.class, () -> verifier.verifyWithTransport(1,input("image/jpeg",SHA),
                request -> new VisionProductLivePreparation.Reply(200,"{}")));
    }

    @Test void disabledAndInterruptedFailBeforeDispatch() {
        when(properties.isRealProviderConfigured()).thenReturn(false,true);
        assertThrows(IllegalStateException.class,
                () -> verifier.verifyWithTransport(1,input("image/jpeg",SHA), request -> fail("Disabled sent")));
        Thread.currentThread().interrupt();
        try {
            assertThrows(InterruptedException.class,
                    () -> verifier.verifyWithTransport(1,input("image/jpeg",SHA), request -> fail("Cancelled sent")));
        } finally {
            Thread.interrupted();
        }
        verifyNoInteractions(budget);
    }

    private VisionProductLivePreparation.Input input(String mime, String sha) {
        return new VisionProductLivePreparation.Input("draft","request-123",
                VisionProductLivePreparation.SCOPE,mime,jpeg,null,null,
                new CloudConsentAttestation(true,true,true,true,true,false,"test-v1",sha));
    }

    private static String success(String id,int prompt,int output) {
        String text = JSON.writeValueAsString(Map.of("captureType","PRODUCT","name","Trà sen","type","Đồ uống",
                "category",id,"brand","","description","Nhãn sản phẩm","priceEvidencePresent",false,"visiblePriceText",""));
        return JSON.writeValueAsString(Map.of("modelVersion","gemini-3.5-flash-lite",
                "candidates",List.of(Map.of("finishReason","STOP","content",Map.of("parts",
                        List.of(Map.of("text",text,"thoughtSignature","opaque-signature"))))),
                "usageMetadata",Map.of("promptTokenCount",prompt,"candidatesTokenCount",output,"totalTokenCount",prompt+output)));
    }

    private static byte[] readBody(HttpRequest request) {
        var bytes = new ByteArrayOutputStream();
        var done = new CompletableFuture<byte[]>();
        request.bodyPublisher().orElseThrow().subscribe(new Flow.Subscriber<>() {
            @Override public void onSubscribe(Flow.Subscription subscription) { subscription.request(Long.MAX_VALUE); }
            @Override public void onNext(ByteBuffer value) {
                byte[] buffer = new byte[value.remaining()];
                value.get(buffer);
                bytes.writeBytes(buffer);
            }
            @Override public void onError(Throwable error) { done.completeExceptionally(error); }
            @Override public void onComplete() { done.complete(bytes.toByteArray()); }
        });
        try { return done.get(2,TimeUnit.SECONDS); }
        catch (Exception error) { throw new AssertionError(error); }
    }
}
