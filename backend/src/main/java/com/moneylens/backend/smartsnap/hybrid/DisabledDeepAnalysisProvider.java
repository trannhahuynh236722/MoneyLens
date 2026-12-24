package com.moneylens.backend.smartsnap.hybrid;

public class DisabledDeepAnalysisProvider implements DeepAnalysisProvider {

    private final String modelName;

    public DisabledDeepAnalysisProvider(String modelName) {
        this.modelName = modelName;
    }

    @Override
    public String providerType() {
        return "DISABLED";
    }

    @Override
    public String modelName() {
        return modelName;
    }

    @Override
    public boolean isAvailable() {
        return false;
    }

    @Override
    public ProviderResult analyze(ProviderRequest request) {
        return new ProviderResult.Failure(
                FailureKind.DISABLED,
                "HYBRID_PROVIDER_DISABLED",
                "Cloud Deep Analysis provider is disabled",
                503,
                0L
        );
    }
}
