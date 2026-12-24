package com.moneylens.backend.savings.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;

public record CreateSavingsGoalRequest(
        @NotBlank @Size(max = 50) String name,
        @NotNull BigDecimal targetAmount,
        BigDecimal initialAmount,
        @NotBlank @Size(max = 20) String targetDate,
        @Size(max = 80) String iconKey,
        Integer color,
        @Size(max = 500) String note,
        @Size(max = 64) String clientUuid
) {
    @JsonAnySetter
    public void rejectUnknownField(String name, Object value) {
        throw new IllegalArgumentException("Unsupported savings goal request field");
    }
}
