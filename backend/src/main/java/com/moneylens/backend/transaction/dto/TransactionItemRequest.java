package com.moneylens.backend.transaction.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import java.math.BigDecimal;

public record TransactionItemRequest(
        String itemName, String unit, BigDecimal quantity, BigDecimal unitPrice, BigDecimal lineTotal,
        BigDecimal discountAmount
) {
    @JsonAnySetter
    public void rejectUnknownField(String name, Object value) {
        throw new IllegalArgumentException("Unsupported transaction item field");
    }
}
