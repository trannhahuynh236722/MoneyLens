package com.moneylens.backend.category.dto;

public record CategoryResponse(
        long categoryId,
        String ownership,
        boolean systemCategory,
        String name,
        String type,
        String iconKey,
        String colorHex,
        boolean defaultCategory,
        boolean active,
        boolean archived
) {}
