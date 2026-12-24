package com.moneylens.backend.smartsnap.hybrid;

import com.moneylens.backend.smartsnap.credit.SmartSnapAnalysisMode;

public interface DeepAnalysisProvider {

    String providerType();

    String modelName();

    boolean isAvailable();

    ProviderResult analyze(ProviderRequest request);

    record ProviderRequest(
            SmartSnapAnalysisMode analysisMode,
            byte[] sanitizedImageBytes,
            String mimeType,
            String sanitizedImageSha256,
            String ocrHint,
            String barcodeHint
    ) {}

    sealed interface ProviderResult permits ProviderResult.Success, ProviderResult.Failure {
        record Success(
                String rawJsonText,
                String finishReason,
                Integer inputTokens,
                Integer outputTokens,
                int httpStatus,
                long latencyMs
        ) implements ProviderResult {}

        record Failure(
                FailureKind kind,
                String errorCode,
                String message,
                Integer httpStatus,
                long latencyMs
        ) implements ProviderResult {}
    }

    enum FailureKind {
        DISABLED,
        RATE_LIMITED_429,
        TIMEOUT_UNCERTAIN,
        NETWORK_UNCERTAIN,
        SAFETY_OR_POLICY_BLOCKED,
        BILLING_REQUIRED_402,
        INVALID_OR_EMPTY_RESPONSE,
        UPSTREAM_ERROR
    }
}
