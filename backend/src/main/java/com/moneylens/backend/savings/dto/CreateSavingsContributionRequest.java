package com.moneylens.backend.savings.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;

public record CreateSavingsContributionRequest(
        @NotNull BigDecimal amount,
        @NotBlank String date,
        @Size(max = 500) String note,
        @Size(max = 36) String clientUuid,
        Long walletId
) {
    @JsonAnySetter
    public void rejectUnknownField(String name, Object value) {
        throw new IllegalArgumentException("Unknown field in savings contribution request");
    }
}
