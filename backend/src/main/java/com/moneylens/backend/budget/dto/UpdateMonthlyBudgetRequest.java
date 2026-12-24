package com.moneylens.backend.budget.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;

public record UpdateMonthlyBudgetRequest(
        @NotNull BigDecimal limitAmount,
        @Size(max = 500) String note
) {
    @JsonAnySetter
    public void rejectUnknownField(String name, Object value) {
        throw new IllegalArgumentException("Unsupported budget request field");
    }
}
