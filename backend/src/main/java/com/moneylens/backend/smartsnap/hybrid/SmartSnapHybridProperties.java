package com.moneylens.backend.smartsnap.hybrid;

import java.net.URI;
import java.time.DateTimeException;
import java.time.ZoneId;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

@ConfigurationProperties(prefix = "moneylens.smartsnap.hybrid")
public record SmartSnapHybridProperties(
        boolean enabled,
        ProviderMode providerMode,
        boolean killSwitchActive,
        String modelName,
        String apiKey,
        String baseUrl,
        int connectTimeoutMs,
        int readTimeoutMs,
        int maxImageBytes,
        int maxOutputTokens,
        int estimatedTokensPerImage,
        int projectRpmLimit,
        long projectTpmLimit,
        int projectRpdLimit,
        int maxConcurrentCalls,
        int perAccountMinuteLimit,
        int perAccountDailyLimit,
        int cooldownSecondsOn429,
        boolean allowGroundings,
        String budgetStoreFile,
        String thinkingLevel,
        String rpdResetZone,
        String privacyNoticeVersion,
        boolean freeTierAndBillingVerified,
        boolean quotaVerified,
        boolean privacyPolicyAccepted,
        boolean allowLocalTestEndpoint
) {
    public enum ProviderMode {
        DISABLED,
        FAKE_QA,
        GEMINI
    }

    public record ModelFreeTierSpec(
            String modelName,
            int freeTierRpm,
            long freeTierTpm,
            int freeTierRpd,
            String defaultThinkingLevel,
            Set<String> supportedThinkingLevels
    ) {}

    /**
     * Verified Free-Tier-eligible models from official Gemini API docs (ai.google.dev/gemini-api/docs/models, rate-limits, thinking).
     * Flagship paid-only Gemini 4 models (gemini-4-carbon, gemini-4-neon) and deprecated models (gemini-2.5-*) are excluded.
     */
    public static final Map<String, ModelFreeTierSpec> VERIFIED_FREE_TIER_MODELS = Map.of(
            "gemini-3.5-flash-lite", new ModelFreeTierSpec(
                    "gemini-3.5-flash-lite", 15, 250_000L, 500, "minimal", Set.of("minimal", "low", "medium", "high")
            ),
            "gemini-3.8-flash", new ModelFreeTierSpec(
                    "gemini-3.8-flash", 5, 250_000L, 20, "low", Set.of("low", "medium", "high")
            ),
            "gemini-3.6-flash", new ModelFreeTierSpec(
                    "gemini-3.6-flash", 5, 250_000L, 20, "low", Set.of("low", "medium", "high")
            ),
            "gemini-3.1-flash-lite", new ModelFreeTierSpec(
                    "gemini-3.1-flash-lite", 15, 250_000L, 500, "minimal", Set.of("minimal", "low", "medium", "high")
            ),
            "gemini-4-hydrogen", new ModelFreeTierSpec(
                    "gemini-4-hydrogen", 5, 250_000L, 20, "low", Set.of("low", "medium", "high")
            )
    );

    public static final Set<String> ALLOWED_FREE_TIER_MODELS = VERIFIED_FREE_TIER_MODELS.keySet();
    public static final String OFFICIAL_GEMINI_HOST = "generativelanguage.googleapis.com";
    public static final String DEFAULT_PRIVACY_NOTICE_VERSION = "2026-12-v1";
    public static final String DEFAULT_RPD_RESET_ZONE = "America/Los_Angeles";

    @ConstructorBinding
    public SmartSnapHybridProperties {
        if (providerMode == null) {
            providerMode = ProviderMode.DISABLED;
        }
        if (modelName == null || modelName.isBlank()) {
            modelName = "gemini-3.5-flash-lite";
        } else {
            modelName = modelName.trim();
        }
        if (apiKey == null) {
            apiKey = "";
        }
        if (baseUrl == null || baseUrl.isBlank()) {
            baseUrl = "https://" + OFFICIAL_GEMINI_HOST;
        } else {
            baseUrl = baseUrl.trim();
        }
        if (connectTimeoutMs <= 0) {
            connectTimeoutMs = 5000;
        }
        if (readTimeoutMs <= 0) {
            readTimeoutMs = 15000;
        }
        if (maxImageBytes <= 0) {
            maxImageBytes = 1048576; // 1 MiB cropped image cap
        }
        if (maxOutputTokens <= 0) {
            maxOutputTokens = 1024; // Combined cap for thinking + structured JSON output
        }
        if (estimatedTokensPerImage <= 0) {
            estimatedTokensPerImage = 1200; // Fixed conservative single cropped <=1024px image + prompt ceiling
        }
        if (projectRpmLimit <= 0) {
            projectRpmLimit = 10;
        }
        if (projectTpmLimit <= 0) {
            projectTpmLimit = 200_000L;
        }
        if (projectRpdLimit <= 0) {
            projectRpdLimit = 200;
        }
        if (maxConcurrentCalls <= 0) {
            maxConcurrentCalls = 3;
        }
        if (perAccountMinuteLimit <= 0) {
            perAccountMinuteLimit = 3;
        }
        if (perAccountDailyLimit <= 0) {
            perAccountDailyLimit = 20;
        }
        if (cooldownSecondsOn429 <= 0) {
            cooldownSecondsOn429 = 60;
        }
        if (budgetStoreFile == null) {
            budgetStoreFile = "";
        }
        if (rpdResetZone == null || rpdResetZone.isBlank()) {
            rpdResetZone = DEFAULT_RPD_RESET_ZONE;
        } else {
            rpdResetZone = rpdResetZone.trim();
        }
        if (privacyNoticeVersion == null || privacyNoticeVersion.isBlank()) {
            privacyNoticeVersion = DEFAULT_PRIVACY_NOTICE_VERSION;
        } else {
            privacyNoticeVersion = privacyNoticeVersion.trim();
        }
        if (thinkingLevel == null || thinkingLevel.isBlank()) {
            ModelFreeTierSpec spec = VERIFIED_FREE_TIER_MODELS.get(modelName);
            thinkingLevel = spec != null ? spec.defaultThinkingLevel() : "low";
        } else {
            thinkingLevel = thinkingLevel.trim().toLowerCase(Locale.ROOT);
        }
    }

    /** Convenience constructor preserving prior 20-arg callers in tests with safe default hardening gates. */
    public SmartSnapHybridProperties(
            boolean enabled,
            ProviderMode providerMode,
            boolean killSwitchActive,
            String modelName,
            String apiKey,
            String baseUrl,
            int connectTimeoutMs,
            int readTimeoutMs,
            int maxImageBytes,
            int maxOutputTokens,
            int estimatedTokensPerImage,
            int projectRpmLimit,
            long projectTpmLimit,
            int projectRpdLimit,
            int maxConcurrentCalls,
            int perAccountMinuteLimit,
            int perAccountDailyLimit,
            int cooldownSecondsOn429,
            boolean allowGroundings,
            String budgetStoreFile
    ) {
        this(
                enabled,
                providerMode,
                killSwitchActive,
                modelName,
                apiKey,
                baseUrl,
                connectTimeoutMs,
                readTimeoutMs,
                maxImageBytes,
                maxOutputTokens,
                estimatedTokensPerImage,
                projectRpmLimit,
                projectTpmLimit,
                projectRpdLimit,
                maxConcurrentCalls,
                perAccountMinuteLimit,
                perAccountDailyLimit,
                cooldownSecondsOn429,
                allowGroundings,
                budgetStoreFile,
                null,
                DEFAULT_RPD_RESET_ZONE,
                DEFAULT_PRIVACY_NOTICE_VERSION,
                false,
                false,
                false,
                false
        );
    }

    public ZoneId resolveRpdResetZoneId() {
        try {
            return ZoneId.of(rpdResetZone);
        } catch (DateTimeException ex) {
            return ZoneId.of(DEFAULT_RPD_RESET_ZONE);
        }
    }

    public String resolvedThinkingLevel() {
        ModelFreeTierSpec spec = VERIFIED_FREE_TIER_MODELS.get(modelName);
        if (spec == null) {
            return "low";
        }
        return spec.supportedThinkingLevels().contains(thinkingLevel)
                ? thinkingLevel
                : spec.defaultThinkingLevel();
    }

    public int effectiveProjectRpmLimit() {
        ModelFreeTierSpec spec = VERIFIED_FREE_TIER_MODELS.get(modelName);
        return spec == null ? projectRpmLimit : Math.min(projectRpmLimit, spec.freeTierRpm());
    }

    public long effectiveProjectTpmLimit() {
        ModelFreeTierSpec spec = VERIFIED_FREE_TIER_MODELS.get(modelName);
        return spec == null ? projectTpmLimit : Math.min(projectTpmLimit, spec.freeTierTpm());
    }

    public int effectiveProjectRpdLimit() {
        ModelFreeTierSpec spec = VERIFIED_FREE_TIER_MODELS.get(modelName);
        return spec == null ? projectRpdLimit : Math.min(projectRpdLimit, spec.freeTierRpd());
    }

    public boolean isValidBaseUrlForGemini() {
        try {
            URI uri = URI.create(baseUrl);
            if ("https".equalsIgnoreCase(uri.getScheme()) && OFFICIAL_GEMINI_HOST.equalsIgnoreCase(uri.getHost())) {
                return true;
            }
            if (allowLocalTestEndpoint && uri.getHost() != null) {
                String h = uri.getHost().toLowerCase(Locale.ROOT);
                return "localhost".equals(h) || "127.0.0.1".equals(h) || "::1".equals(h);
            }
            return false;
        } catch (Exception ex) {
            return false;
        }
    }

    public boolean isRealProviderConfigured() {
        if (!enabled || providerMode != ProviderMode.GEMINI || killSwitchActive || allowGroundings) {
            return false;
        }
        if (apiKey.isBlank() || apiKey.startsWith("REPLACE") || "changeme".equalsIgnoreCase(apiKey)) {
            return false;
        }
        ModelFreeTierSpec spec = VERIFIED_FREE_TIER_MODELS.get(modelName);
        if (spec == null) {
            return false;
        }
        if (!isValidBaseUrlForGemini()) {
            return false;
        }
        if (!freeTierAndBillingVerified || !quotaVerified || !privacyPolicyAccepted) {
            return false;
        }
        if (projectRpmLimit > spec.freeTierRpm() || projectRpdLimit > spec.freeTierRpd() || projectTpmLimit > spec.freeTierTpm()) {
            return false;
        }
        return spec.supportedThinkingLevels().contains(thinkingLevel);
    }
}
