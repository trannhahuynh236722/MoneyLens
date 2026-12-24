package com.moneylens.backend.transaction.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.OptBoolean;
import jakarta.validation.constraints.*;

public record UpdateTransactionRequest(
        @NotNull @Pattern(regexp = "INCOME|EXPENSE") String transactionType,
        @NotBlank @Size(max = 180) String title,
        @NotNull @DecimalMin(value = "0", inclusive = false)
        @Digits(integer = 13, fraction = 2) BigDecimal amount,
        @NotNull
        @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "uuuu-MM-dd'T'HH:mm:ss",
                lenient = OptBoolean.FALSE)
        LocalDateTime transactionDate,
        @Positive Long categoryId,
        String note
) {
    // This endpoint accepts only the documented MANUAL fields, including no client IDs or unauthorized fields.
    @JsonAnySetter
    public void rejectUnknownField(String name, Object value) {
        throw new IllegalArgumentException("Unsupported transaction request field");
    }
}
