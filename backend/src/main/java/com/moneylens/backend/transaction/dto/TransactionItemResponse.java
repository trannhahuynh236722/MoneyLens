package com.moneylens.backend.transaction.dto;

import java.math.BigDecimal;

public record TransactionItemResponse(
        int lineIndex, String itemName, String unit, BigDecimal quantity, BigDecimal unitPrice, BigDecimal lineTotal,
        BigDecimal discountAmount
) {}
