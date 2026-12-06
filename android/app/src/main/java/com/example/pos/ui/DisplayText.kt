package com.example.pos.ui

import java.util.Locale

private val titleCaseAcronyms = setOf(
    "API", "CGST", "CSV", "FA", "GST", "GSTIN", "GSTR", "HSN", "ID", "IGST",
    "ITC", "KGP", "OTP", "PDF", "PnL", "POS", "QR", "SAC", "SGST", "TCS",
    "TDS", "UPI", "VST", "XLS", "XLSX",
)

/**
 * Formats names for presentation without changing the value saved or sent to
 * the server. Ordinary words are presented in title case; known acronyms,
 * lower-case-leading mixed-case brands, and identifiers containing digits
 * retain their spelling.
 */
fun displayName(value: String): String = value
    .trim()
    .split(Regex("\\s+"))
    .filter(String::isNotEmpty)
    .joinToString(" ", transform = ::titleCaseToken)

private fun titleCaseToken(token: String): String {
    if (token.any(Char::isDigit)) return token
    val firstLetter = token.indexOfFirst(Char::isLetter)
    val lastLetter = token.indexOfLast(Char::isLetter)
    if (firstLetter < 0 || lastLetter < firstLetter) return token

    val word = token.substring(firstLetter, lastLetter + 1)
    val normalized = word.uppercase(Locale.ROOT)
    val formatted = when {
        normalized in titleCaseAcronyms -> normalized
        word.first().isLowerCase() && word.any(Char::isUpperCase) -> word
        else -> word.lowercase(Locale.ROOT).replaceFirstChar { it.titlecase(Locale.ROOT) }
    }
    return token.replaceRange(firstLetter, lastLetter + 1, formatted)
}
