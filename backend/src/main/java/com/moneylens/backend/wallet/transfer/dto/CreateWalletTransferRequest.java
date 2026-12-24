package com.moneylens.backend.wallet.transfer.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;

public record CreateWalletTransferRequest(
        @NotNull Long fromWalletId,
        @NotNull Long toWalletId,
        @NotNull BigDecimal amount,
        @NotBlank @Size(max = 64) String clientUuid,
        @Size(max = 500) String note
) {
    @JsonAnySetter
    public void rejectUnknownField(String name, Object value) {
        throw new IllegalArgumentException("Unsupported wallet transfer request field");
    }
}
