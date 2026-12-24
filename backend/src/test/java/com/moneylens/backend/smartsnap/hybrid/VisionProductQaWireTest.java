package com.moneylens.backend.smartsnap.hybrid;

import com.moneylens.backend.config.SecurityConfig;
import com.moneylens.backend.smartsnap.scan.SmartSnapScanTransactionExceptionHandler;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VisionProductQaWireTest {
    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration(excludeName = "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration")
    @Import({SecurityConfig.class, VisionProductQaController.class, SmartSnapHybridExceptionHandler.class,
            SmartSnapScanTransactionExceptionHandler.class, VisionProductQaConfirmationMvcTest.QaJwt.class})
    static class WireApplication {}

    @Test
    @EnabledIfSystemProperty(named = "vision.qa.wire", matches = "true")
    void serveRealSpringQaProfileOverLoopbackWithoutDatabase() throws Exception {
        Path token = Path.of("target/vision02-qa.jwt");
        Path stop = Path.of("target/vision02-qa.stop");
        Files.deleteIfExists(token);
        Files.deleteIfExists(stop);
        try (var application = new SpringApplicationBuilder(WireApplication.class).profiles("vision-qa")
                .run("--spring.config.name=vision02-no-project-config",
                        "--server.address=127.0.0.1", "--server.port=8082",
                        "--moneylens.vision.product-mode=REPLAY_QA", "--spring.main.banner-mode=off")) {
            assertTrue(application.getBeansOfType(DataSource.class).isEmpty());
            Files.writeString(token, VisionProductQaConfirmationMvcTest.QaJwt.token(1));
            System.out.println("VISION02_SPRING_WIRE_READY: active vision-qa, QA JWT, no DataSource");
            long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(8);
            while (System.nanoTime() < deadline && !Files.exists(stop)) Thread.sleep(250);
        } finally {
            Files.deleteIfExists(token);
            Files.deleteIfExists(stop);
        }
    }
}
