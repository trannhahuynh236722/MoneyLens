package com.moneylens.backend.smartsnap.hybrid.dto;

import java.util.List;

public record GeminiStructuredOutput(
        String productName,
        String brand,
        String variant,
        String packageSize,
        String packageUnit,
        List<String> observedText,
        String productCategoryHint,
        VisiblePriceEvidence visiblePriceEvidence,
        List<String> evidence,
        List<String> uncertainty,
        List<String> warnings
) {
    public record VisiblePriceEvidence(
            Long amountVnd,
            String currency,
            String rawPriceText,
            boolean isUnitPriceOnly
    ) {}
}
