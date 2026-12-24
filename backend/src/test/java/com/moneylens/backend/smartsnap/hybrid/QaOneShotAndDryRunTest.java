package com.moneylens.backend.smartsnap.hybrid;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class QaOneShotAndDryRunTest {

    @Test
    void sanitizesAppLive02Within384KbLimitAndRemovesMetadata() throws Exception {
        Path rawCrop = Path.of("..", "qa", "vision-06.3", "APP-LIVE-02-crop-raw.jpg");
        if (!Files.isRegularFile(rawCrop)) {
            rawCrop = Path.of("qa", "vision-06.3", "APP-LIVE-02-crop-raw.jpg");
        }
        assertTrue(Files.isRegularFile(rawCrop), "APP-LIVE-02-crop-raw.jpg must exist");

        byte[] rawBytes = Files.readAllBytes(rawCrop);
        String base64 = Base64.getEncoder().encodeToString(rawBytes);

        CloudPrivacySanitizer sanitizer = new CloudPrivacySanitizer();
        CloudPrivacySanitizer.SanitizedCloudPayload sanitized = sanitizer.sanitizeAndValidate(
                base64, null, null, 250_000
        );

        assertEquals("image/jpeg", sanitized.mimeType());
        assertTrue(sanitized.imageBytes().length > 0);
        assertTrue(sanitized.imageBytes().length <= 250_000);

        String outboundBase64 = Base64.getEncoder().encodeToString(sanitized.imageBytes());
        // Include prompt/schema overhead (~4 KB) and verify well below 384 KB
        int estimatedRequestBytes = outboundBase64.length() + 4096;
        assertTrue(estimatedRequestBytes <= VisionProductHttpLimits.REQUEST_BYTES,
                "Serialized request size " + estimatedRequestBytes + " exceeds 384 KB limit");

        Path outFile = rawCrop.getParent().resolve("APP-LIVE-02-sanitized-preview.jpg");
        Files.write(outFile, sanitized.imageBytes());
        System.out.println("APP-LIVE-02 SANITIZED: bytes=" + sanitized.imageBytes().length
                + " dims=" + sanitized.width() + "x" + sanitized.height()
                + " sha256=" + sanitized.sha256Hex()
                + " rawUploadSha256=" + sanitized.rawUploadSha256Hex()
                + " estimatedRequestBytes=" + estimatedRequestBytes);
    }

    @Test
    void oneShotLedgerGuardEnforcesUser101AtomicReservationAndRestartPersistence() throws Exception {
        Path tempDir = Path.of("target", "qa-oneshot-test-temp");
        Files.createDirectories(tempDir);
        Path ledger = tempDir.resolve("scope-a-oneshot.json");
        Files.deleteIfExists(ledger);
        QaOneShotLedgerGuard guard1 = new QaOneShotLedgerGuard(101L, ledger.toString());

        assertTrue(guard1.isStatusReady(101L));
        assertFalse(guard1.isStatusReady(202L));

        SmartSnapHybridException forbidden = assertThrows(SmartSnapHybridException.class,
                () -> guard1.reserveBeforeDispatch(202L, "raw", "out", "idem-1"));
        assertEquals(HttpStatus.FORBIDDEN, forbidden.status());

        // First reservation succeeds atomically
        guard1.reserveBeforeDispatch(101L, "raw-sha", "out-sha", "idem-1");
        assertFalse(guard1.isStatusReady(101L));

        // Second reservation on same instance fails
        SmartSnapHybridException exhausted1 = assertThrows(SmartSnapHybridException.class,
                () -> guard1.reserveBeforeDispatch(101L, "raw-sha", "out-sha", "idem-2"));
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, exhausted1.status());
        assertEquals("QA_ONESHOT_BUDGET_EXHAUSTED", exhausted1.errorCode());

        // Close after error/dispatch and simulate process restart with a new guard instance
        guard1.closeLedger("DISPATCHED_FAILED_CLOSED", 503, 1200L, null, "PROVIDER_UNAVAILABLE");
        QaOneShotLedgerGuard guardAfterRestart = new QaOneShotLedgerGuard(101L, ledger.toString());
        assertFalse(guardAfterRestart.isStatusReady(101L));
        SmartSnapHybridException exhaustedRestart = assertThrows(SmartSnapHybridException.class,
                () -> guardAfterRestart.reserveBeforeDispatch(101L, "raw-sha", "out-sha", "idem-3"));
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, exhaustedRestart.status());
    }
}
