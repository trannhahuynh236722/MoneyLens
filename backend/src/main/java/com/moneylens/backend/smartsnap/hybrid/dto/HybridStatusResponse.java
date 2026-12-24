package com.moneylens.backend.smartsnap.hybrid.dto;

public record HybridStatusResponse(
        boolean hybridEnabled,
        boolean providerReady,
        String providerType,
        String modelName,
        boolean killSwitchActive,
        boolean requiresConsentAndAge18,
        int maxImageBytes,
        int projectRpmLimit,
        int projectRpdLimit,
        int projectRpdRemaining,
        int accountDailyRemaining,
        Integer creditsRemaining,
        String noticeVi
) {}
