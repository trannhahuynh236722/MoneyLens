package com.moneylens.backend.category.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record UpdateCategoryRequest(
        @NotNull @Pattern(regexp = "INCOME|EXPENSE") String type,
        @NotBlank @Size(max = 80) String name,
        @Size(max = 80) String iconKey,
        @Pattern(regexp = "^#[0-9A-Fa-f]{6}$") String colorHex,
        Boolean defaultCategory
) {
    @JsonAnySetter
    public void rejectUnknownField(String name, Object value) {
        throw new IllegalArgumentException("Unsupported category request field");
    }
}
