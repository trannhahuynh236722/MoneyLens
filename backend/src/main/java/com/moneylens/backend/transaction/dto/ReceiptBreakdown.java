package com.moneylens.backend.transaction.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import java.math.BigDecimal;

public record ReceiptBreakdown(
        BigDecimal subtotalAmount, BigDecimal discountAmount, BigDecimal taxAmount, VatMode vatMode
) {
    public enum VatMode { NONE, INCLUSIVE, EXCLUSIVE, UNKNOWN }

    @JsonAnySetter
    public void rejectUnknownField(String name, Object value) {
        throw new IllegalArgumentException("Unsupported receipt breakdown field");
    }
}
