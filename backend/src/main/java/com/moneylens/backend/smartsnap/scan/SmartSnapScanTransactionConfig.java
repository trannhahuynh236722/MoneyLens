package com.moneylens.backend.smartsnap.scan;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(SmartSnapScanTransactionProperties.class)
public class SmartSnapScanTransactionConfig {}
