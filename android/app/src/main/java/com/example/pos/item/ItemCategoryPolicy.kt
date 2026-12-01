package com.example.pos.item

/** Client-side category normalization matching the existing item API contract. */
object ItemCategoryPolicy {
    const val MAX_LENGTH = 40
    const val DEFAULT = "general"

    fun normalize(value: String?): String = value?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT

    fun isValid(value: String?): Boolean = normalize(value).length <= MAX_LENGTH
}
