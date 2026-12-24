package com.moneylens.backend.smartsnap.hybrid;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import org.springframework.http.HttpStatus;

/**
 * Durable, atomic one-shot QA ledger guard for isolated GEMINI live acceptance.
 * Enforces user binding, atomic pre-dispatch consumption via CREATE_NEW, and permanent
 * closure across process restarts without touching production configuration.
 */
final class QaOneShotLedgerGuard {

    private final Object lock = new Object();
    private final long allowedUserId;
    private final Path ledgerPath;

    QaOneShotLedgerGuard(long allowedUserId, String ledgerPathValue) {
        this.allowedUserId = allowedUserId;
        this.ledgerPath = (ledgerPathValue == null || ledgerPathValue.isBlank())
                ? null
                : Path.of(ledgerPathValue.trim());
    }

    boolean isStatusReady(long userId) {
        if (allowedUserId > 0 && userId != allowedUserId) {
            return false;
        }
        return ledgerPath == null || !Files.exists(ledgerPath);
    }

    void assertUserAllowed(long userId) {
        if (allowedUserId > 0 && userId != allowedUserId) {
            throw new SmartSnapHybridException(
                    HttpStatus.FORBIDDEN,
                    "ACCOUNT_NOT_AUTHORIZED_FOR_QA_GEMINI",
                    "Only the authorized QA account may dispatch live Gemini requests"
            );
        }
    }

    void reserveBeforeDispatch(
            long userId,
            String rawUploadSha256,
            String outboundSha256,
            String idempotencyKey
    ) {
        assertUserAllowed(userId);
        if (ledgerPath == null) {
            return;
        }
        synchronized (lock) {
            try {
                Path parent = ledgerPath.getParent();
                if (parent != null) {
                    Files.createDirectories(parent);
                }
                String payload = """
                        {
                          "state": "RESERVED_BEFORE_DISPATCH",
                          "userId": %d,
                          "rawUploadSha256": "%s",
                          "outboundSha256": "%s",
                          "idempotencyKey": "%s",
                          "reservedAt": "%s"
                        }
                        """.formatted(userId, rawUploadSha256, outboundSha256, idempotencyKey, Instant.now());
                Files.writeString(
                        ledgerPath,
                        payload,
                        StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE_NEW,
                        StandardOpenOption.WRITE
                );
            } catch (FileAlreadyExistsException exists) {
                throw new SmartSnapHybridException(
                        HttpStatus.TOO_MANY_REQUESTS,
                        "QA_ONESHOT_BUDGET_EXHAUSTED",
                        "One-shot QA Gemini budget has already been consumed; authorization is closed"
                );
            } catch (IOException ioEx) {
                throw new SmartSnapHybridException(
                        HttpStatus.SERVICE_UNAVAILABLE,
                        "QA_ONESHOT_LEDGER_PERSISTENCE_FAILED",
                        "Failed to persist durable one-shot QA ledger; external AI call aborted"
                );
            }
        }
    }

    void closeLedger(
            String outcome,
            Integer httpStatus,
            Long latencyMs,
            Integer totalTokens,
            String errorCode
    ) {
        if (ledgerPath == null) {
            return;
        }
        synchronized (lock) {
            try {
                String payload = """
                        {
                          "state": "%s",
                          "authorizationClosed": true,
                          "httpStatus": %s,
                          "latencyMs": %s,
                          "totalTokens": %s,
                          "errorCode": %s,
                          "closedAt": "%s"
                        }
                        """.formatted(
                        outcome,
                        httpStatus == null ? "null" : httpStatus.toString(),
                        latencyMs == null ? "null" : latencyMs.toString(),
                        totalTokens == null ? "null" : totalTokens.toString(),
                        errorCode == null ? "null" : "\"" + errorCode + "\"",
                        Instant.now()
                );
                Files.writeString(
                        ledgerPath,
                        payload,
                        StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE,
                        StandardOpenOption.TRUNCATE_EXISTING,
                        StandardOpenOption.WRITE
                );
            } catch (IOException ignored) {
                // Reservation file already exists; budget remains permanently exhausted.
            }
        }
    }
}
