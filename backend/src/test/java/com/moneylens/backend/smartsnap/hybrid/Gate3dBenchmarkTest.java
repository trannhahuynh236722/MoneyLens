package com.moneylens.backend.smartsnap.hybrid;

import com.moneylens.backend.smartsnap.credit.SmartSnapRequestStatus;
import com.moneylens.backend.smartsnap.hybrid.dto.HybridAnalyzeResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.ObjectMapper;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

class Gate3dBenchmarkTest {
    @TempDir Path root;
    private final ObjectMapper mapper = new ObjectMapper();
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-13T08:00:00Z"), ZoneOffset.UTC);
    private final Gate3dBenchmark runner = new Gate3dBenchmark(mapper, clock);

    private static Gate3dBenchmark.Crop crop(int i, boolean cloud) throws Exception {
        var image = new BufferedImage(40, 40, BufferedImage.TYPE_INT_RGB);
        image.setRGB(i, i, 0xff9200);
        var jpeg = new ByteArrayOutputStream();
        ImageIO.write(image, "JPEG", jpeg);
        byte[] bytes = jpeg.toByteArray();
        return new Gate3dBenchmark.Crop("QA0" + i, Gate3dBenchmark.hash(bytes), bytes, cloud);
    }

    private Gate3dBenchmark.Plan plan(int limit, int size) throws Exception {
        var crops = new ArrayList<Gate3dBenchmark.Crop>();
        for (int i = 1; i <= size; i++) crops.add(crop(i, true));
        return new Gate3dBenchmark.Plan("verified-qa-project", limit, crops);
    }

    private static DeepAnalysisProvider.ProviderResult success() {
        return new DeepAnalysisProvider.ProviderResult.Success("{\"productName\":\"QA\"}", "STOP", 3, 4, 200, 5);
    }

    private static final class MockProvider implements DeepAnalysisProvider {
        private final Function<ProviderRequest, ProviderResult> response;
        final AtomicInteger calls = new AtomicInteger();

        MockProvider(Function<ProviderRequest, ProviderResult> response) { this.response = response; }
        public String providerType() { return "FAKE_QA"; }
        public String modelName() { return Gate3dBenchmark.MODEL; }
        public boolean isAvailable() { return true; }
        public ProviderResult analyze(ProviderRequest request) {
            calls.incrementAndGet();
            return response.apply(request);
        }
    }

    private Function<DeepAnalysisProvider, Gate3dBenchmark.Gateway> gateway(Runnable afterProvider) {
        return proxy -> (key, request) -> {
            var clean = new CloudPrivacySanitizer().sanitizeAndValidate(request.croppedImageBase64(), null, null, 900_000);
            var raw = proxy.analyze(new DeepAnalysisProvider.ProviderRequest(request.analysisMode(),
                    clean.imageBytes(), "image/jpeg", clean.sha256Hex(), null, null));
            afterProvider.run();
            if (raw instanceof DeepAnalysisProvider.ProviderResult.Failure) throw new IllegalStateException("mock failure");
            return new HybridAnalyzeResponse(42, false, request.analysisMode(), SmartSnapRequestStatus.SUCCEEDED,
                    proxy.providerType(), proxy.modelName(), null, 9, 5, List.of());
        };
    }

    @Test
    void dispatchesAtMostSixUniqueFrozenBytesAndNeverResumesAcrossRunnerRestart() throws Exception {
        var plan = plan(6, 6);
        var seen = new ArrayList<String>();
        var provider = new MockProvider(req -> {
            assertEquals(req.sanitizedImageSha256(), Gate3dBenchmark.hash(req.sanitizedImageBytes()));
            seen.add(req.sanitizedImageSha256());
            return success();
        });
        Path state = root.resolve("durable");
        runner.execute(state, plan, () -> {}, provider, gateway(() -> {}), 0);
        assertEquals(plan.crops().stream().map(Gate3dBenchmark.Crop::hash).toList(), seen);
        assertEquals(6, provider.calls.get());
        var restarted = new Gate3dBenchmark(new ObjectMapper(), clock);
        assertThrows(java.io.IOException.class, () -> restarted.execute(state, plan, () -> {}, provider,
                gateway(() -> {}), 0));
        assertEquals(6, provider.calls.get());
        assertThrows(IllegalStateException.class, () -> runner.execute(root.resolve("over-cap"), plan(7, 6),
                () -> {}, provider, gateway(() -> {}), 0));
        var duplicate = new Gate3dBenchmark.Plan("verified-qa-project", 2,
                List.of(plan.crops().getFirst(), plan.crops().getFirst()));
        assertThrows(IllegalStateException.class, () -> runner.execute(root.resolve("duplicate"), duplicate,
                () -> {}, provider, gateway(() -> {}), 0));
    }

    @Test
    void rejectsConcurrentRunnerAndWritesEvidenceBeforeSqlFailure() throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var plan = plan(1, 1);
        Path state = root.resolve("durable");
        var provider = new MockProvider(req -> {
            assertTrue(Files.isRegularFile(state.resolve(req.sanitizedImageSha256() + "-reserved.json")));
            entered.countDown();
            try { assertTrue(release.await(10, TimeUnit.SECONDS)); }
            catch (InterruptedException ex) { throw new AssertionError(ex); }
            return success();
        });
        var running = CompletableFuture.runAsync(() -> {
            try {
                runner.execute(state, plan, () -> {}, provider, gateway(() -> {
                    assertTrue(Files.isRegularFile(state.resolve("QA01-provider.json")));
                    assertTrue(Files.isRegularFile(state.resolve("QA01-validator.json")));
                    throw new IllegalStateException("SQL offline");
                }), 0);
            } catch (java.io.IOException e) { throw new UncheckedIOException(e); }
        });
        try {
            assertTrue(entered.await(10, TimeUnit.SECONDS));
            assertThrows(java.io.IOException.class, () -> runner.execute(state, plan, () -> {}, provider,
                    gateway(() -> {}), 0));
        } finally { release.countDown(); }
        running.get(10, TimeUnit.SECONDS);
        assertEquals(1, provider.calls.get());
        assertTrue(Files.readString(state.resolve("QA01-gateway.json")).contains("STOPPED"));
    }

    @Test
    void timeout429And503EachConsumeOneAndStopTheBatch() throws Exception {
        for (int code : List.of(504, 429, 503)) {
            var kind = switch (code) {
                case 504 -> DeepAnalysisProvider.FailureKind.TIMEOUT_UNCERTAIN;
                case 429 -> DeepAnalysisProvider.FailureKind.RATE_LIMITED_429;
                default -> DeepAnalysisProvider.FailureKind.UPSTREAM_ERROR;
            };
            var provider = new MockProvider(req ->
                    new DeepAnalysisProvider.ProviderResult.Failure(kind, "TEST_" + code, "", code, 5));
            var plan = plan(2, 2);
            Path state = root.resolve("stop-" + code);
            runner.execute(state, plan, () -> {}, provider, gateway(() -> {}), 0);
            assertEquals(1, provider.calls.get());
            assertTrue(Files.readString(state.resolve("QA01-provider.json")).contains("TEST_" + code));
            assertTrue(Files.isRegularFile(state.resolve(plan.crops().getFirst().hash() + "-reserved.json")));
            assertThrows(java.io.IOException.class, () -> runner.execute(state, plan, () -> {}, provider,
                    gateway(() -> {}), 0));
            assertEquals(1, provider.calls.get());
        }
    }

    @Test
    void invalidHashAndCorruptOrUnavailableJournalFailClosed() throws Exception {
        var provider = new MockProvider(req -> success());
        var changed = new Gate3dBenchmark.Crop("QA01", "0".repeat(64), crop(1, true).jpeg(), true);
        var bad = new Gate3dBenchmark.Plan("verified-qa-project", 1, List.of(changed));
        assertThrows(IllegalStateException.class, () -> runner.execute(root.resolve("bad"), bad,
                () -> {}, provider, gateway(() -> {}), 0));

        var plan = plan(1, 1);
        Path corrupt = Files.createDirectory(root.resolve("corrupt"));
        Files.writeString(corrupt.resolve("claim.json"), "{truncated");
        assertThrows(java.io.IOException.class, () -> runner.execute(corrupt, plan, () -> {}, provider,
                gateway(() -> {}), 0));
        Path unusable = Files.writeString(root.resolve("not-a-directory"), "file");
        assertThrows(java.io.IOException.class, () -> runner.execute(unusable.resolve("claim"), plan, () -> {},
                provider, gateway(() -> {}), 0));
        Path blocked = root.resolve("blocked-reservation");
        runner.execute(blocked, plan, () -> {}, provider, proxy -> (key, request) -> {
            try {
                Files.createDirectory(blocked.resolve(plan.crops().getFirst().hash() + "-reserved.json"));
            } catch (java.io.IOException e) { throw new UncheckedIOException(e); }
            return gateway(() -> {}).apply(proxy).analyze(key, request);
        }, 0);
        assertEquals(0, provider.calls.get());
    }

    @Test
    void localSufficiencyAndMissingApprovalOrQuotaNeverDispatch() throws Exception {
        var provider = new MockProvider(req -> success());
        var local = new Gate3dBenchmark.Plan("verified-qa-project", 1, List.of(crop(1, false)));
        Path state = root.resolve("local");
        runner.execute(state, local, () -> {}, provider, gateway(() -> {}), 0);
        assertTrue(Files.readString(state.resolve("QA01-gateway.json")).contains("CLOUD_NOT_NEEDED"));
        Path empty = Files.writeString(root.resolve("empty.json"), "{}");
        assertThrows(IllegalStateException.class, () -> runner.loadPlan(
                Path.of("../docs/evaluation/gate3c-qa-products"), empty, empty));
        Path noQuota = Files.writeString(root.resolve("no-quota.json"), """
                {"verifiedAt":"2026-12-13T08:00:00Z","validUntil":"2026-12-13T08:30:00Z",
                 "projectId":"verified-qa-project","dpapiKeySha256":"mock","model":"gemini-3.5-flash-lite",
                 "billingDisabled":true,"freeTierVerified":true,"modelAvailable":true,"evidenceReference":"mock"}
                """);
        assertThrows(IllegalStateException.class, () -> runner.verifyProject(noQuota, "verified-qa-project", "mock", 1));
        assertEquals(0, provider.calls.get());
    }

    @Test
    void corruptionDuringBatchStopsBeforeAnotherReservation() throws Exception {
        Path state = root.resolve("tampered");
        var plan = plan(2, 2);
        var provider = new MockProvider(req -> success());
        assertThrows(java.io.IOException.class, () -> runner.execute(state, plan, () -> {}, provider, gateway(() -> {
            try {
                Files.writeString(state.resolve(plan.crops().getFirst().hash() + "-reserved.json"), "truncated");
            } catch (java.io.IOException ex) { throw new UncheckedIOException(ex); }
        }), 0));
        assertEquals(1, provider.calls.get());
    }

    @Test
    void lostResponseAndEvidenceWriteFailureCannotReopenDispatch() throws Exception {
        Path state = root.resolve("lost");
        var plan = plan(2, 2);
        var provider = new MockProvider(req -> { throw new IllegalStateException("lost response"); });
        runner.execute(state, plan, () -> {}, provider, gateway(() -> {}), 0);
        assertEquals(1, provider.calls.get());
        assertTrue(Files.readString(state.resolve(plan.crops().getFirst().hash() + "-reserved.json"))
                .contains("NOT_CAPTURED"));
        assertThrows(java.io.IOException.class, () -> runner.execute(state, plan, () -> {}, provider,
                gateway(() -> {}), 0));

        Path evidenceFailure = root.resolve("evidence-failure");
        var outputFail = new MockProvider(req -> {
            try { Files.createDirectory(evidenceFailure.resolve("QA01-provider.json")); }
            catch (java.io.IOException ex) { throw new UncheckedIOException(ex); }
            return success();
        });
        runner.execute(evidenceFailure, plan, () -> {}, outputFail, gateway(() -> {}), 0);
        assertEquals(1, outputFail.calls.get());
        assertThrows(java.io.IOException.class, () -> runner.execute(evidenceFailure, plan, () -> {}, outputFail,
                gateway(() -> {}), 0));
    }

    @Test
    void loopbackCapturesSuccessHttpErrorAndMalformedEnvelopeBeforeSql() throws Exception {
        String key = "synthetic-loopback-key";
        String valid = mapper.writeValueAsString(java.util.Map.of(
                "candidates", List.of(java.util.Map.of("finishReason", "STOP", "content",
                        java.util.Map.of("parts", List.of(java.util.Map.of("text",
                                "{\"productName\":\"QA\",\"observedText\":[\"QA\"],\"evidence\":[\"QA\"],\"uncertainty\":[],\"warnings\":[]}"))))),
                "usageMetadata", java.util.Map.of("promptTokenCount", 17, "candidatesTokenCount", 8, "thoughtsTokenCount", 1)));
        var bodies = List.of(valid, "{\"error\":\"Bearer sample-auth-token synthetic-loopback-key\"}", "{malformed");
        var statuses = List.of(200, 503, 200);
        var calls = new AtomicInteger();
        var server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                exchange.getRequestBody().readAllBytes();
                int i = calls.getAndIncrement();
                byte[] payload = bodies.get(i).getBytes(java.nio.charset.StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(statuses.get(i), payload.length);
                exchange.getResponseBody().write(payload);
            }
        });
        server.start();
        try {
            var properties = new SmartSnapHybridProperties(true, SmartSnapHybridProperties.ProviderMode.GEMINI,
                    false, Gate3dBenchmark.MODEL, key, "http://127.0.0.1:" + server.getAddress().getPort(),
                    2000, 5000, 900_000, 1024, 1200, 15, 250_000L, 500, 1, 5, 6, 60,
                    false, "", "minimal", "America/Los_Angeles", "2026-12-v1", true, true, true, true);
            var provider = new GeminiDeepAnalysisProvider(properties, mapper, java.net.http.HttpClient.newHttpClient());
            for (int i = 0; i < bodies.size(); i++) {
                Path state = root.resolve("loopback-" + i);
                int index = i;
                runner.execute(state, plan(1, 1), () -> {}, provider, gateway(() -> {
                    try {
                        var http = mapper.readTree(Files.readString(state.resolve("QA01-http.json")));
                        assertEquals(statuses.get(index), http.path("httpStatus").asInt());
                        assertFalse(http.path("requestId").asString().isBlank());
                        String body = http.path("responseBody").asString();
                        assertEquals(index == 1 ? "{\"error\":\"Bearer [REDACTED] [REDACTED]\"}" : bodies.get(index), body);
                        var evidence = mapper.readTree(Files.readString(state.resolve("QA01-provider.json")));
                        if (index == 0) {
                            assertEquals(17, evidence.path("inputTokens").asInt());
                            assertEquals(9, evidence.path("outputTokensIncludingThinking").asInt());
                            var validator = mapper.readTree(Files.readString(state.resolve("QA01-validator.json")));
                            assertTrue(validator.path("validatorAccepted").asBoolean());
                            assertTrue(validator.path("rawStructuredOutput").asString().contains("productName"));
                            String export = System.getProperty("moneylens.gate3d2.mock.export");
                            if (export != null && !export.isBlank()) {
                                var envelope = java.util.Map.of("mode", "LOOPBACK_MOCK",
                                        "http", http, "provider", evidence, "validator", validator);
                                Files.writeString(Path.of(export),
                                        mapper.writerWithDefaultPrettyPrinter().writeValueAsString(envelope),
                                        java.nio.file.StandardOpenOption.CREATE_NEW);
                            }
                        } else {
                            assertEquals(index == 1 ? "GEMINI_SERVICE_UNAVAILABLE" : "GEMINI_RESPONSE_PARSE_ERROR",
                                    evidence.path("errorCode").asString());
                        }
                    } catch (java.io.IOException failure) {
                        throw new UncheckedIOException(failure);
                    }
                    throw new org.springframework.dao.DataAccessResourceFailureException("Mock SQL failure after HTTP");
                }), 0);
                assertTrue(Files.readString(state.resolve("QA01-gateway.json")).contains("STOPPED"));
            }
            assertEquals(3, calls.get());
        } finally {
            server.stop(0);
        }
    }
}
