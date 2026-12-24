package com.moneylens.backend.wallet.assignment.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public record AssignTransactionWalletRequest(
        @NotNull @Positive Long walletId
) {
    @JsonAnySetter
    public void rejectUnknownField(String name, Object value) {
        throw new IllegalArgumentException("Unsupported transaction wallet request field");
    }
}
