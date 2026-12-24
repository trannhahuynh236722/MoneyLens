package com.moneylens.backend.smartsnap.hybrid;

import com.moneylens.backend.config.SecurityConfig;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;

class VisionProductQaImageWireTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String ROUTE = "/api/v1/smart-snap/vision-product-qa/image";
    @TempDir(factory = WorkspaceTempDirectory.class) Path directory;

    public static class WorkspaceTempDirectory implements org.junit.jupiter.api.io.TempDirFactory {
        @Override
        public Path createTempDirectory(org.junit.jupiter.api.extension.AnnotatedElementContext element,
                                        org.junit.jupiter.api.extension.ExtensionContext context) throws java.io.IOException {
            return Files.createTempDirectory(Path.of("target").toAbsolutePath(), "vision-m3-");
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration(excludeName = "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration")
    @Import({SecurityConfig.class, VisionProductQaController.class, VisionProductQaImageController.class,
            SmartSnapHybridExceptionHandler.class, VisionProductQaConfirmationMvcTest.QaJwt.class})
    static class WireApplication {}

    @Test void authenticatedImageToDraftWithDurableDispatchAndCancellation() throws Exception {
        byte[] jpeg = Files.readAllBytes(Path.of("../docs/evaluation/gate3c-qa-products/crops/QA01.jpg"));
        var sanitized = new CloudPrivacySanitizer().sanitizeAndValidate(Base64.getEncoder().encodeToString(jpeg),
                null, null, 250_000);
        String token = VisionProductQaConfirmationMvcTest.QaJwt.token(1);
        String foreign = VisionProductQaConfirmationMvcTest.QaJwt.token(2);
        var calls = new AtomicInteger();
        var redirects = new AtomicInteger();
        var phase = new AtomicInteger();
        var providerEntered = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        var validBytes = new java.util.concurrent.atomic.AtomicBoolean();
        var provider = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            provider.setExecutor(executor);
            provider.createContext("/redirected", exchange -> {
                try (exchange) {
                    redirects.incrementAndGet();
                    exchange.sendResponseHeaders(204, -1);
                }
            });
            provider.createContext("/vision-product", exchange -> {
                try (exchange) {
                    calls.incrementAndGet();
                    var payload = JSON.readTree(exchange.getRequestBody().readNBytes(384 * 1024 + 1));
                    var inline = payload.path("contents").get(0).path("parts").get(1).path("inlineData");
                    validBytes.set(java.util.Arrays.equals(sanitized.imageBytes(),
                            Base64.getDecoder().decode(inline.path("data").asString()))
                            && exchange.getRequestHeaders().getFirst("x-goog-api-key") == null);
                    if (phase.get() == 2) {
                        providerEntered.countDown();
                        try { resume.await(6, TimeUnit.SECONDS); }
                        catch (InterruptedException cancelled) { Thread.currentThread().interrupt(); }
                    }
                    if (phase.get() == 3) {
                        exchange.getResponseHeaders().set("Location", "/redirected");
                        exchange.sendResponseHeaders(307, -1);
                    } else if (phase.get() == 1) {
                        exchange.sendResponseHeaders(200, 0);
                        for (int i = 0; i < 70; i++) exchange.getResponseBody().write(new byte[1024]);
                    } else {
                        byte[] response = envelope();
                        exchange.sendResponseHeaders(200, response.length);
                        exchange.getResponseBody().write(response);
                    }
                }
            });
            provider.start();
            HttpClient http = HttpClient.newHttpClient();
            String successful;
            try (var application = start(provider.getAddress().getPort())) {
                var url = route(application);
                assertEquals(401, send(http, upload(url + "/consent", null, jpeg).build()).statusCode());
                assertEquals(413, send(http, upload(url + "/consent", token, new byte[250_001])
                        .header("Vision-Consent-Scope", VisionProductLivePreparation.SCOPE)
                        .header("Vision-Notice-Version", SmartSnapHybridProperties.DEFAULT_PRIVACY_NOTICE_VERSION)
                        .header("Vision-Source-Sha256", sanitized.rawUploadSha256Hex())
                        .header("Vision-Payload-Sha256", sanitized.sha256Hex())
                        .header("Vision-Consent-Acknowledged", "true").build()).statusCode());
                assertEquals(404, send(http, consent(url, foreign, jpeg, sanitized, sanitized.sha256Hex())).statusCode());
                assertEquals(400, send(http, consent(url, token, jpeg, sanitized, "0".repeat(64))).statusCode());
                byte[] other = Files.readAllBytes(Path.of("../docs/evaluation/gate3c-qa-products/crops/QA03.jpg"));
                assertEquals(404, send(http, consent(url, token, other, sanitized, sanitized.sha256Hex())).statusCode());
                successful = approve(http, url, token, jpeg, sanitized);
                String anotherSession = VisionProductQaConfirmationMvcTest.QaJwt.token(1);
                if (anotherSession.equals(token)) {
                    Thread.sleep(1100);
                    anotherSession = VisionProductQaConfirmationMvcTest.QaJwt.token(1);
                }
                assertNotEquals(token, anotherSession);
                var analyze = url + "/" + successful;
                assertEquals(404, send(http, upload(analyze, anotherSession, jpeg).build()).statusCode());
                assertEquals(404, send(http, upload(analyze, foreign, jpeg).build()).statusCode());
                assertEquals(0, calls.get());
                var request = upload(analyze, token, jpeg).build();
                var one = http.sendAsync(request, HttpResponse.BodyHandlers.ofString());
                var two = http.sendAsync(request, HttpResponse.BodyHandlers.ofString());
                var first = one.get(12, TimeUnit.SECONDS);
                var second = two.get(12, TimeUnit.SECONDS);
                assertEquals(java.util.List.of(200, 409),
                        java.util.stream.Stream.of(first.statusCode(), second.statusCode()).sorted().toList());
                var result = JSON.readTree(first.statusCode() == 200 ? first.body() : second.body());
                assertEquals("Đồ uống", result.path("title").asString());
                assertTrue(result.path("modelObservation").asString().contains("Trà sen"));
                assertEquals("210", result.path("category").asString());
                assertEquals("SYNTHETIC_FAKE", result.path("source").asString());
                assertTrue(result.path("amount").isNull());
                assertFalse(result.path("draftId").asString().isBlank());
                assertEquals(1, calls.get());
                assertTrue(validBytes.get());
                assertNoQaTransactions(application);
            }
            try (var restarted = start(provider.getAddress().getPort())) {
                var url = route(restarted);
                assertEquals(409, send(http, upload(url + "/" + successful, token, jpeg).build()).statusCode());
                assertEquals(1, calls.get());
                phase.set(1);
                var oversized = approve(http, url, token, jpeg, sanitized);
                assertEquals(502, send(http, upload(url + "/" + oversized, token, jpeg).build()).statusCode());
                assertEquals(409, send(http, upload(url + "/" + oversized, token, jpeg).build()).statusCode());
                assertEquals(2, calls.get());
                phase.set(2);
                var cancelled = approve(http, url, token, jpeg, sanitized);
                var target = url + "/" + cancelled;
                var pending = http.sendAsync(upload(target, token, jpeg).build(), HttpResponse.BodyHandlers.ofString());
                try {
                    assertTrue(providerEntered.await(5, TimeUnit.SECONDS));
                    assertEquals(204, send(http, HttpRequest.newBuilder(URI.create(target))
                            .header("Authorization", "Bearer " + token).DELETE().build()).statusCode());
                    assertEquals(409, pending.get(3, TimeUnit.SECONDS).statusCode());
                } finally {
                    resume.countDown();
                }
                assertEquals(404, send(http, upload(target, token, jpeg).build()).statusCode());
                assertEquals(3, calls.get());
                phase.set(3);
                var redirect = approve(http, url, token, jpeg, sanitized);
                assertEquals(502, send(http, upload(url + "/" + redirect, token, jpeg).build()).statusCode());
                assertEquals(4, calls.get());
                assertEquals(0, redirects.get());
                assertNoQaTransactions(restarted);
            }
        } finally {
            provider.stop(0);
        }
    }

    @Test void expiredAndUncertainClaimsStayClosedOnReopen() throws Exception {
        var now = Instant.parse("2026-12-15T00:00:00Z");
        var clock = Clock.fixed(now, ZoneOffset.UTC);
        var store = new VisionProductQaConsentStore(directory, clock);
        var draft = UUID.randomUUID();
        var grant = new VisionProductQaConsentStore.Grant(1, "qa-session", "scope", "notice",
                "source", "payload", now.plusSeconds(10).toEpochMilli());
        store.grant(draft, grant);
        assertTrue(store.claim(draft, grant));
        assertFalse(new VisionProductQaConsentStore(directory, clock).claim(draft, grant));
        var expired = new VisionProductQaConsentStore(directory, Clock.offset(clock, Duration.ofSeconds(15)));
        assertFalse(expired.approved(draft, grant));
        assertFalse(expired.claim(draft, grant));
    }

    private org.springframework.context.ConfigurableApplicationContext start(int mockPort) {
        var context = new SpringApplicationBuilder(WireApplication.class).profiles("vision-qa")
                .run("--spring.config.name=vision02-no-project-config", "--server.address=127.0.0.1", "--server.port=0",
                        "--moneylens.vision.product-mode=FAKE_QA", "--moneylens.vision.image-qa-enabled=true",
                        "--moneylens.vision.image-qa-storage=" + directory, "--moneylens.vision.image-qa-port=" + mockPort);
        assertTrue(context.getBeansOfType(DataSource.class).isEmpty());
        return context;
    }

    private static void assertNoQaTransactions(org.springframework.context.ConfigurableApplicationContext context) {
        var review = context.getBean(VisionProductQaController.class);
        var store = org.springframework.test.util.ReflectionTestUtils.getField(review, "confirmations");
        assertNotNull(store);
        var transactions = (Map<?, ?>) org.springframework.test.util.ReflectionTestUtils.getField(store, "savedByDraft");
        assertNotNull(transactions);
        assertTrue(transactions.isEmpty());
    }

    private static String route(org.springframework.context.ConfigurableApplicationContext context) {
        return "http://127.0.0.1:" + ((WebServerApplicationContext) context).getWebServer().getPort() + ROUTE;
    }

    private static String approve(HttpClient http, String url, String token, byte[] jpeg,
                                  CloudPrivacySanitizer.SanitizedCloudPayload image) throws Exception {
        var reply = send(http, consent(url, token, jpeg, image, image.sha256Hex()));
        assertEquals(201, reply.statusCode(), reply.body());
        return JSON.readTree(reply.body()).path("draftId").asString();
    }

    private static HttpRequest consent(String url, String token, byte[] jpeg,
                                       CloudPrivacySanitizer.SanitizedCloudPayload image, String payload) {
        return upload(url + "/consent", token, jpeg)
                .header("Vision-Consent-Scope", VisionProductLivePreparation.SCOPE)
                .header("Vision-Notice-Version", SmartSnapHybridProperties.DEFAULT_PRIVACY_NOTICE_VERSION)
                .header("Vision-Source-Sha256", image.rawUploadSha256Hex())
                .header("Vision-Payload-Sha256", payload)
                .header("Vision-Consent-Acknowledged", "true").build();
    }

    private static HttpRequest.Builder upload(String url, String token, byte[] jpeg) {
        var request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(12))
                .header("Content-Type", "image/jpeg").POST(HttpRequest.BodyPublishers.ofByteArray(jpeg));
        if (token != null) request.header("Authorization", "Bearer " + token);
        return request;
    }

    private static HttpResponse<String> send(HttpClient http, HttpRequest request) throws Exception {
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static byte[] envelope() {
        String text = JSON.writeValueAsString(Map.of("name", "Trà sen", "type", "Đồ uống",
                "category", "210", "brand", "", "description", "Nhãn sản phẩm",
                "captureType", "PRODUCT", "priceEvidencePresent", false, "visiblePriceText", ""));
        return JSON.writeValueAsString(Map.of("candidates", java.util.List.of(Map.of("finishReason", "STOP",
                        "content", Map.of("parts", java.util.List.of(Map.of("text", text, "thoughtSignature", "qa-wire"))))),
                "usageMetadata", Map.of("promptTokenCount", 400, "candidatesTokenCount", 60, "totalTokenCount", 460)))
                .getBytes(StandardCharsets.UTF_8);
    }
}
