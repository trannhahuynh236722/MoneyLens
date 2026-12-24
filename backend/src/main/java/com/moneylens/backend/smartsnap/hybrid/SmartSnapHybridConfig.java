package com.moneylens.backend.smartsnap.hybrid;

import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.ObjectMapper;

@Configuration
@EnableConfigurationProperties(SmartSnapHybridProperties.class)
public class SmartSnapHybridConfig {

    @Bean
    public DeepAnalysisProvider deepAnalysisProvider(
            SmartSnapHybridProperties properties,
            ObjectMapper objectMapper
    ) {
        if (!properties.enabled() || properties.killSwitchActive()) {
            return new DisabledDeepAnalysisProvider(properties.modelName());
        }
        return switch (properties.providerMode()) {
            case FAKE_QA -> new FakeGeminiProvider(properties.modelName());
            case GEMINI -> {
                if (!properties.isRealProviderConfigured()) {
                    yield new DisabledDeepAnalysisProvider(properties.modelName());
                }
                HttpClient httpClient = HttpClient.newBuilder()
                        .connectTimeout(Duration.ofMillis(properties.connectTimeoutMs()))
                        .build();
                yield new GeminiDeepAnalysisProvider(properties, objectMapper, httpClient);
            }
            case DISABLED -> new DisabledDeepAnalysisProvider(properties.modelName());
        };
    }
}
