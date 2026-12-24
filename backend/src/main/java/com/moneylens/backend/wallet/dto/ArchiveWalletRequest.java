package com.moneylens.backend.wallet.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.constraints.NotNull;

public record ArchiveWalletRequest(
        @NotNull Boolean archived
) {
    @JsonAnySetter
    public void rejectUnknownField(String name, Object value) {
        throw new IllegalArgumentException("Unsupported wallet archive request field");
    }
}
