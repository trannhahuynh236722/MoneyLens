package com.moneylens.backend.savings.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.constraints.NotNull;

public record ArchiveSavingsGoalRequest(
        @NotNull Boolean archived
) {
    @JsonAnySetter
    public void rejectUnknownField(String name, Object value) {
        throw new IllegalArgumentException("Unsupported savings goal archive request field");
    }
}
