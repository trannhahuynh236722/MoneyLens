package com.moneylens.backend.smartsnap.hybrid.dto;

import com.moneylens.backend.smartsnap.credit.SmartSnapAnalysisMode;

public record HybridAnalyzeRequest(
        SmartSnapAnalysisMode analysisMode,
        String croppedImageBase64,
        String ocrHint,
        String barcodeHint,
        CloudConsentAttestation consent,
        String clientRequestId
) {
    public HybridAnalyzeRequest(
            SmartSnapAnalysisMode analysisMode,
            String croppedImageBase64,
            String ocrHint,
            String barcodeHint,
            CloudConsentAttestation consent
    ) {
        this(analysisMode, croppedImageBase64, ocrHint, barcodeHint, consent, null);
    }

    public record CloudConsentAttestation(
            boolean cloudConsentAccepted,
            boolean age18Confirmed,
            boolean cropPreviewConfirmed,
            boolean privacyNoticeAcknowledged,
            boolean regionNotEeaUkChConfirmed,
            boolean trainingConsentIncluded,
            String privacyNoticeVersion,
            String cropSha256
    ) {
        public CloudConsentAttestation(
                boolean cloudConsentAccepted,
                boolean age18Confirmed,
                boolean cropPreviewConfirmed,
                boolean privacyNoticeAcknowledged,
                boolean regionNotEeaUkChConfirmed,
                boolean trainingConsentIncluded
        ) {
            this(
                    cloudConsentAccepted,
                    age18Confirmed,
                    cropPreviewConfirmed,
                    privacyNoticeAcknowledged,
                    regionNotEeaUkChConfirmed,
                    trainingConsentIncluded,
                    null,
                    null
            );
        }
    }
}
