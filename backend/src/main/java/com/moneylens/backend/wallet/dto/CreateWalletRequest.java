package com.moneylens.backend.wallet.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;

public record CreateWalletRequest(
        @NotBlank @Size(max = 50) String name,
        @NotNull @Pattern(regexp = "CASH|BANK|EWALLET") String kind,
        @NotNull BigDecimal openingBalance,
        @Size(max = 80) String iconKey,
        Boolean defaultWallet,
        @Size(max = 64) String clientUuid
) {
    @JsonAnySetter
    public void rejectUnknownField(String name, Object value) {
        throw new IllegalArgumentException("Unsupported wallet request field");
    }
}
