package com.moneylens.app.data.remote.finance

/**
 * Wire DTO matching Backend CategoryResponse.
 * Nullable fields enable strict client-side validation and explicit rejection of malformed payloads.
 */
data class FinanceCategoryDto(
    val categoryId: Long? = null,
    val ownership: String? = null,
    val systemCategory: Boolean? = null,
    val name: String? = null,
    val type: String? = null,
    val iconKey: String? = null,
    val colorHex: String? = null,
    val defaultCategory: Boolean? = null,
    val active: Boolean? = null,
    val archived: Boolean? = null
)

/**
 * Wire DTO matching Backend CreateCategoryRequest.
 * Contains strictly the 5 contract fields because Backend uses @JsonAnySetter to reject unknown fields.
 */
data class CreateCategoryDto(
    val type: String,
    val name: String,
    val iconKey: String? = null,
    val colorHex: String? = null,
    val defaultCategory: Boolean? = null
)

/**
 * Wire DTO matching Backend UpdateCategoryRequest.
 * Contains strictly the 5 contract fields because Backend uses @JsonAnySetter to reject unknown fields.
 */
data class UpdateCategoryDto(
    val type: String,
    val name: String,
    val iconKey: String? = null,
    val colorHex: String? = null,
    val defaultCategory: Boolean? = null
)

/**
 * Wire DTO matching Backend ArchiveCategoryRequest.
 * Contains strictly `archived` because Backend uses @JsonAnySetter to reject unknown fields.
 */
data class ArchiveCategoryDto(
    val archived: Boolean
)
