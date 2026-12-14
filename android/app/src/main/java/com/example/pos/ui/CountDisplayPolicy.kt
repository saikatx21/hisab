package com.example.pos.ui

/** Display-only secondary count entered on a sale line; never used as stock quantity. */
object CountDisplayPolicy {
    const val DEFAULT_LABEL = "Pcs/Pack"

    fun normalizeLabel(value: String): String? = value.trim().takeIf { it.length in 1..30 }

    /** Keep the entered decimal as text so it is never converted through floating point. */
    fun normalizeValue(value: String): String? {
        val trimmed = value.trim()
        return trimmed.takeIf { it.length <= 32 && it.matches(Regex("\\d{1,12}(?:\\.\\d{1,3})?")) }
    }
}
