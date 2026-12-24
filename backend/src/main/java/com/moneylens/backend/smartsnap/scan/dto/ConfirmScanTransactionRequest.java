package com.moneylens.backend.smartsnap.scan.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.OptBoolean;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import com.moneylens.backend.transaction.dto.TransactionItemRequest;
import com.moneylens.backend.transaction.dto.ReceiptBreakdown;

/**
 * Canonical request payload for POST /api/v1/smart-snap/confirm-scan-transaction.
 * Rejects any unknown or unsupported field (including userId, transactionType, or imageUrl)
 * so no field is ever silently ignored or trusted for ownership.
 */
public record ConfirmScanTransactionRequest(
        String clientUuid,
        Long snapId,
        String sourceType,
        String title,
        BigDecimal amount,
        @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "uuuu-MM-dd'T'HH:mm:ss",
                lenient = OptBoolean.FALSE)
        LocalDateTime transactionDate,
        Long categoryId,
        Long walletId,
        String merchantName,
        String note,
        List<TransactionItemRequest> items,
        ReceiptBreakdown receiptBreakdown
) {
    public ConfirmScanTransactionRequest(String clientUuid, Long snapId, String sourceType, String title,
            BigDecimal amount, LocalDateTime transactionDate, Long categoryId, Long walletId,
            String merchantName, String note) {
        this(clientUuid, snapId, sourceType, title, amount, transactionDate, categoryId, walletId,
                merchantName, note, null, null);
    }
    @JsonAnySetter
    public void rejectUnknownField(String name, Object value) {
        throw new IllegalArgumentException("Unsupported scan confirmation request field");
    }
}
