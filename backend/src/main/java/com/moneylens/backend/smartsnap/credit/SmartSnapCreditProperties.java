package com.moneylens.backend.smartsnap.credit;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "moneylens.smartsnap.credits")
public record SmartSnapCreditProperties(
        boolean enabled,
        int leaseSeconds,
        int recoveryBatchSize,
        int defaultHistoryLimit,
        int maxHistoryLimit,
        boolean geminiConfigured
) {
    public SmartSnapCreditProperties {
        if (leaseSeconds <= 0) {
            leaseSeconds = 60;
        }
        if (recoveryBatchSize <= 0) {
            recoveryBatchSize = 50;
        }
        if (defaultHistoryLimit <= 0) {
            defaultHistoryLimit = 50;
        }
        if (maxHistoryLimit <= 0) {
            maxHistoryLimit = 100;
        }
    }
}
