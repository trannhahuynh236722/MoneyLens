package com.moneylens.backend.budget.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;

public record CreateMonthlyBudgetRequest(
        @NotBlank @Size(max = 16) String month,
        Long categoryId,
        @NotNull BigDecimal limitAmount,
        @Size(max = 500) String note
) {
    @JsonAnySetter
    public void rejectUnknownField(String name, Object value) {
        throw new IllegalArgumentException("Unsupported budget request field");
    }
}
