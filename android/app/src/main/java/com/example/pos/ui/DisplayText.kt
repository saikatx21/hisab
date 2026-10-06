package com.example.pos.ui

/**
 * Formats names for presentation without changing the value saved or sent to
 * the server. Lowercase words get an initial capital, while already mixed- or
 * uppercase words keep their intentional branding/acronyms.
 */
fun displayName(value: String): String = value
    .trim()
    .split(Regex("\\s+"))
    .filter(String::isNotEmpty)
    .joinToString(" ") { word ->
        val lower = word.lowercase()
        if (word != lower) word
        else lower.replaceFirstChar { it.titlecase() }
    }
