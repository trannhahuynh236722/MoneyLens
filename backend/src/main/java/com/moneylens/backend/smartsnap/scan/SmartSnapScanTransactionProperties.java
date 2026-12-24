package com.moneylens.backend.smartsnap.scan;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "moneylens.smartsnap.scan-transactions")
public record SmartSnapScanTransactionProperties(boolean enabled) {}
