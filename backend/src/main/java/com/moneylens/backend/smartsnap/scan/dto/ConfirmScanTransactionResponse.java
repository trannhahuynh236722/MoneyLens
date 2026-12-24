package com.moneylens.backend.smartsnap.scan.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.moneylens.backend.transaction.dto.TransactionItemResponse;
import com.moneylens.backend.transaction.dto.ReceiptBreakdown;

public record ConfirmScanTransactionResponse(
        long transactionId,
        long snapId,
        String clientUuid,
        String sourceType,
        String transactionType,
        String title,
        BigDecimal amount,
        String merchantName,
        @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd'T'HH:mm:ss")
        LocalDateTime transactionDate,
        Long categoryId,
        Long walletId,
        boolean walletAssigned,
        String note,
        @JsonInclude(JsonInclude.Include.NON_NULL) List<TransactionItemResponse> items,
        @JsonInclude(JsonInclude.Include.NON_NULL) ReceiptBreakdown receiptBreakdown,
        @JsonInclude(JsonInclude.Include.NON_NULL) BigDecimal calculatedItemsTotal,
        @JsonInclude(JsonInclude.Include.NON_NULL) String itemTotalWarning
) {}
