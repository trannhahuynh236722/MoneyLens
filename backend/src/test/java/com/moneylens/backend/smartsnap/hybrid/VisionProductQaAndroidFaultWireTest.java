package com.moneylens.backend.smartsnap.hybrid;

import com.moneylens.backend.config.SecurityConfig;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** Optional loopback-only fault server for targeted instrumentation. No transaction endpoints. */
class VisionProductQaAndroidFaultWireTest {
    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration(excludeName = "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration")
    @Import({SecurityConfig.class, Faults.class, VisionProductQaConfirmationMvcTest.QaJwt.class})
    static class WireApplication {}

    @RestController
    @RequestMapping("/api/v1/smart-snap/vision-product-qa")
    static class Faults {
        private final Map<String, AtomicInteger> requests = new ConcurrentHashMap<>();
        private final Map<String, CountDownLatch> gates = new ConcurrentHashMap<>();
        private final JsonMapper json = JsonMapper.builder().build();

        @PostMapping
        ResponseEntity<String> recognize(@RequestBody Map<String, Object> body) throws InterruptedException {
            String fixture = String.valueOf(body.get("fixture"));
            if (!java.util.Set.of("synthetic_503", "timeout", "malformed", "invalid", "category", "empty", "cancel", "old-session")
                    .contains(fixture)) return ResponseEntity.badRequest().build();
            requests.computeIfAbsent(fixture, ignored -> new AtomicInteger()).incrementAndGet();
            return switch (fixture) {
                case "synthetic_503" -> ResponseEntity.status(503).build();
                case "timeout" -> {
                    Thread.sleep(23_000);
                    yield reply(valid("qa-drinks"));
                }
                case "malformed" -> reply("{\"title\":");
                case "invalid" -> reply("{\"unexpectedEnvelope\":true}");
                case "category" -> reply(valid("not-in-qa-allowlist"));
                case "empty" -> reply("{\"candidates\":[]}");
                case "cancel", "old-session" -> {
                    gates.computeIfAbsent(fixture, ignored -> new CountDownLatch(1)).await(17, TimeUnit.SECONDS);
                    yield reply(valid("qa-drinks"));
                }
                default -> throw new IllegalStateException();
            };
        }

        @GetMapping("/fault-count/{fixture}")
        Map<String, Integer> count(@PathVariable String fixture) {
            var value = requests.get(fixture);
            return Map.of("count", value == null ? 0 : value.get());
        }

        @PostMapping("/fault-release/{fixture}")
        ResponseEntity<Void> release(@PathVariable String fixture) {
            if (!java.util.Set.of("cancel", "old-session").contains(fixture)) return ResponseEntity.badRequest().build();
            gates.computeIfAbsent(fixture, ignored -> new CountDownLatch(1)).countDown();
            return ResponseEntity.noContent().build();
        }

        private ResponseEntity<String> reply(String body) {
            return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(body);
        }

        private String valid(String category) {
            return json.writeValueAsString(Map.of("title", "Unwanted old QA result", "category", category,
                    "needsUserReview", true, "source", "SYNTHETIC_FAKE"));
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "vision.qa.android.faults", matches = "true")
    void serveFaultsWithoutDatabaseOrProvider() throws Exception {
        Path token = Path.of("target/vision-m4-fault.jwt");
        Path stop = Path.of("target/vision-m4-fault.stop");
        Files.deleteIfExists(token);
        Files.deleteIfExists(stop);
        try (var application = new SpringApplicationBuilder(WireApplication.class).profiles("vision-qa")
                .run("--spring.config.name=vision02-no-project-config", "--server.address=127.0.0.1",
                        "--server.port=8082", "--spring.main.banner-mode=off")) {
            assertTrue(application.getBeansOfType(DataSource.class).isEmpty());
            Files.writeString(token, VisionProductQaConfirmationMvcTest.QaJwt.token(1));
            System.out.println("VISION_M4_FAULT_READY: loopback only, no DataSource");
            long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(6);
            while (System.nanoTime() < deadline && !Files.exists(stop)) Thread.sleep(250);
        } finally {
            Files.deleteIfExists(token);
            Files.deleteIfExists(stop);
        }
    }
}
