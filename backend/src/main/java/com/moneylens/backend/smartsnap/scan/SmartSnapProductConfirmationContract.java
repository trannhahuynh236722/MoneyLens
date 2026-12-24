package com.moneylens.backend.smartsnap.scan;

import com.moneylens.backend.smartsnap.scan.dto.ConfirmScanTransactionRequest;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/** Canonical SmartSnap validation and fingerprint, without invoking a transaction repository. */
public final class SmartSnapProductConfirmationContract {
    private SmartSnapProductConfirmationContract() {}

    public record Validated(String clientUuid, String idempotencyKey, String fingerprint, String title,
                            BigDecimal amount, long categoryId, LocalDateTime transactionDate) {}

    public static Validated validate(long userId, List<String> keys, ConfirmScanTransactionRequest request) {
        String key = SmartSnapScanTransactionService.validateIdempotencyHeader(keys);
        var product = SmartSnapScanTransactionService.validateRequest(request);
        if (product.sourceType() != SmartSnapScanSourceType.PRODUCT_SCAN || product.snapId() != null
                || product.walletId() != null || product.merchantName() != null || product.note() != null
                || request.items() != null || request.receiptBreakdown() != null) {
            throw new IllegalArgumentException("Unsupported product-only QA fields");
        }
        String fingerprint = SmartSnapScanTransactionFingerprint.compute(userId, product.clientUuid(), null,
                product.sourceType(), product.title(), product.amount(), product.transactionDate(), product.categoryId(),
                null, null, null);
        return new Validated(product.clientUuid(), key, fingerprint, product.title(), product.amount(),
                product.categoryId(), product.transactionDate());
    }
}
