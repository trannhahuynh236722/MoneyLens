package com.moneylens.backend.smartsnap.hybrid;

import com.moneylens.backend.smartsnap.hybrid.dto.HybridAnalyzeRequest;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * Enforces explicit per-request cloud consent, age >= 18 eligibility (Gemini Terms March 23, 2026),
 * crop preview acknowledgement, exact crop SHA-256 + privacy notice version binding,
 * and strict separation from SS-04 training dataset consent.
 */
@Service
public class ProcessingConsentService {

    private static final Pattern CLIENT_REQUEST_ID_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{8,64}$");
    private static final Pattern SHA256_HEX = Pattern.compile("^[0-9a-f]{64}$");

    public void validateOrThrow(HybridAnalyzeRequest.CloudConsentAttestation consent) {
        validateOrThrow(consent, null, null, null, false);
    }

    public void validateOrThrow(
            HybridAnalyzeRequest.CloudConsentAttestation consent,
            String clientRequestId,
            String actualUploadSha256Hex,
            String expectedPrivacyNoticeVersion,
            boolean strictBindingRequired
    ) {
        if (consent == null) {
            throw new SmartSnapHybridException(
                    HttpStatus.BAD_REQUEST,
                    "CLOUD_CONSENT_REQUIRED",
                    "Explicit user consent attestation is required before cloud AI analysis"
            );
        }
        if (!consent.cloudConsentAccepted()) {
            throw new SmartSnapHybridException(
                    HttpStatus.FORBIDDEN,
                    "CLOUD_CONSENT_DECLINED",
                    "User must explicitly opt in before sending the cropped image to Google Gemini"
            );
        }
        if (!consent.cropPreviewConfirmed()) {
            throw new SmartSnapHybridException(
                    HttpStatus.BAD_REQUEST,
                    "CROP_PREVIEW_NOT_CONFIRMED",
                    "User must confirm the exact cropped image region before upload"
            );
        }
        if (!consent.privacyNoticeAcknowledged()) {
            throw new SmartSnapHybridException(
                    HttpStatus.BAD_REQUEST,
                    "PRIVACY_NOTICE_NOT_ACKNOWLEDGED",
                    "Google Gemini Free Tier privacy disclosure must be acknowledged"
            );
        }
        if (!consent.age18Confirmed()) {
            throw new SmartSnapHybridException(
                    HttpStatus.FORBIDDEN,
                    "AGE_18_REQUIRED",
                    "Cloud Gemini processing requires user attestation of age 18 or older"
            );
        }
        if (!consent.regionNotEeaUkChConfirmed()) {
            throw new SmartSnapHybridException(
                    HttpStatus.FORBIDDEN,
                    "REGION_ELIGIBILITY_REQUIRED",
                    "Free Tier Gemini API access requires eligible region confirmation"
            );
        }
        if (consent.trainingConsentIncluded()) {
            throw new SmartSnapHybridException(
                    HttpStatus.BAD_REQUEST,
                    "TRAINING_CONSENT_MUST_BE_SEPARATE",
                    "SS-03 cloud recognition consent must remain strictly separate from SS-04 dataset training consent"
            );
        }

        if (clientRequestId != null && !clientRequestId.isBlank()
                && !CLIENT_REQUEST_ID_PATTERN.matcher(clientRequestId.trim()).matches()) {
            throw new SmartSnapHybridException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_CLIENT_REQUEST_ID",
                    "clientRequestId format is invalid"
            );
        }

        String suppliedVersion = consent.privacyNoticeVersion() == null ? null : consent.privacyNoticeVersion().trim();
        if (expectedPrivacyNoticeVersion != null && !expectedPrivacyNoticeVersion.isBlank()) {
            if (suppliedVersion == null || suppliedVersion.isEmpty()) {
                if (strictBindingRequired) {
                    throw new SmartSnapHybridException(
                            HttpStatus.BAD_REQUEST,
                            "PRIVACY_NOTICE_VERSION_REQUIRED",
                            "Consent must bind explicitly to privacyNoticeVersion"
                    );
                }
            } else if (!expectedPrivacyNoticeVersion.equals(suppliedVersion)) {
                throw new SmartSnapHybridException(
                        HttpStatus.CONFLICT,
                        "PRIVACY_NOTICE_VERSION_MISMATCH",
                        "Privacy notice version is outdated; please review and confirm the current disclosure"
                );
            }
        }

        String suppliedCropSha = consent.cropSha256() == null
                ? null
                : consent.cropSha256().trim().toLowerCase(Locale.ROOT);
        if (suppliedCropSha == null || suppliedCropSha.isEmpty()) {
            if (strictBindingRequired) {
                throw new SmartSnapHybridException(
                        HttpStatus.BAD_REQUEST,
                        "CROP_SHA256_REQUIRED",
                        "Consent must bind explicitly to the confirmed crop SHA-256"
                );
            }
        } else {
            if (!SHA256_HEX.matcher(suppliedCropSha).matches()) {
                throw new SmartSnapHybridException(
                        HttpStatus.BAD_REQUEST,
                        "INVALID_CROP_SHA256",
                        "cropSha256 must be a valid 64-character SHA-256 hex digest"
                );
            }
            if (actualUploadSha256Hex != null && !actualUploadSha256Hex.equals(suppliedCropSha)) {
                throw new SmartSnapHybridException(
                        HttpStatus.CONFLICT,
                        "CROP_CONSENT_MISMATCH",
                        "Uploaded cropped image does not match the crop preview confirmed by the user"
                );
            }
        }
    }
}
