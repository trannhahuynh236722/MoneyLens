package com.moneylens.backend.transaction.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.moneylens.backend.transaction.TransactionItems;

import com.fasterxml.jackson.annotation.JsonFormat;

public record TransactionResponse(
        long transactionId,
        Long categoryId,
        String transactionType,
        String title,
        BigDecimal amount,
        String merchantName,
        @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd'T'HH:mm:ss")
        LocalDateTime transactionDate,
        String note,
        String sourceType,
        @JsonInclude(JsonInclude.Include.NON_NULL) List<TransactionItemResponse> items,
        @JsonInclude(JsonInclude.Include.NON_NULL) ReceiptBreakdown receiptBreakdown,
        @JsonInclude(JsonInclude.Include.NON_NULL) BigDecimal calculatedItemsTotal,
        @JsonInclude(JsonInclude.Include.NON_NULL) String itemTotalWarning
) {
    public TransactionResponse(long transactionId, Long categoryId, String transactionType, String title,
            BigDecimal amount, String merchantName, LocalDateTime transactionDate, String note, String sourceType) {
        this(transactionId, categoryId, transactionType, title, amount, merchantName, transactionDate, note,
                sourceType, null, null, null, null);
    }

    public TransactionResponse withItems(List<TransactionItemResponse> items) {
        return withItems(items, null);
    }

    public TransactionResponse withItems(List<TransactionItemResponse> items, ReceiptBreakdown breakdown) {
        if (items.isEmpty() && breakdown == null) return this;
        var total = TransactionItems.reconcile(items, breakdown);
        return new TransactionResponse(transactionId, categoryId, transactionType, title, amount, merchantName,
                transactionDate, note, sourceType, items, breakdown, total,
                total != null && total.compareTo(amount) != 0 ? "CONFIRMED_TOTAL_DIFFERS" : null);
    }
}
