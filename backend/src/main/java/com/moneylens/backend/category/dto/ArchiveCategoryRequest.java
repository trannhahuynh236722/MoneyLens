package com.moneylens.backend.category.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.constraints.NotNull;

public record ArchiveCategoryRequest(
        @NotNull Boolean archived
) {
    @JsonAnySetter
    public void rejectUnknownField(String name, Object value) {
        throw new IllegalArgumentException("Unsupported category archive request field");
    }
}
