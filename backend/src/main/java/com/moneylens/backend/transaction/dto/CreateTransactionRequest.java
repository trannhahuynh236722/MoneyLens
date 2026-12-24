package com.moneylens.backend.transaction.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.OptBoolean;
import jakarta.validation.constraints.*;

public record CreateTransactionRequest(
        @NotNull @Pattern(regexp = "INCOME|EXPENSE") String transactionType,
        @NotBlank @Size(max = 180) String title,
        @NotNull @DecimalMin(value = "0", inclusive = false)
        @Digits(integer = 13, fraction = 2) BigDecimal amount,
        @NotNull
        @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "uuuu-MM-dd'T'HH:mm:ss",
                lenient = OptBoolean.FALSE)
        LocalDateTime transactionDate,
        @Positive Long categoryId,
        String note,
        List<TransactionItemRequest> items
) {
    public CreateTransactionRequest(String transactionType, String title, BigDecimal amount,
            LocalDateTime transactionDate, Long categoryId, String note) {
        this(transactionType, title, amount, transactionDate, categoryId, note, null);
    }
    // This endpoint accepts only the documented MANUAL fields, including no client IDs.
    @JsonAnySetter
    public void rejectUnknownField(String name, Object value) {
        throw new IllegalArgumentException("Unsupported transaction request field");
    }
}
