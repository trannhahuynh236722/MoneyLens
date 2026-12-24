package com.moneylens.backend.smartsnap.hybrid.dto;

import com.moneylens.backend.smartsnap.credit.SmartSnapAnalysisMode;
import com.moneylens.backend.smartsnap.credit.SmartSnapRequestStatus;
import java.util.List;

public record HybridAnalyzeResponse(
        long requestId,
        boolean replayed,
        SmartSnapAnalysisMode analysisMode,
        SmartSnapRequestStatus requestStatus,
        String providerType,
        String modelName,
        GeminiStructuredOutput structuredOutput,
        int creditsRemaining,
        int projectRpdRemaining,
        List<String> warnings
) {}
