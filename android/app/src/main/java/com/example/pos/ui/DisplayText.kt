package com.example.pos.ui

import java.util.Locale
import android.widget.TextView

private val titleCaseAcronyms = setOf(
    "API", "CGST", "CR", "CSV", "DD", "DR", "FA", "FIFO", "GST", "GSTIN", "LLP",
    "GSTR", "HTTPS", "HSN", "ID", "IGST", "INV", "ITC", "JSON", "KGP", "MM",
    "OTP", "PDF", "PIN", "PNL", "POS", "QR", "SAC", "SGST", "TCS", "TDS",
    "UI", "UPI", "URL", "VPA", "VST", "WIP", "XLS", "XLSX", "FY", "YY", "YYYY",
    "HDFC", "ICICI", "IDFC", "RBI", "SBI",
    "P&L",
)

/** Returns a stored party or item name without changing user-entered casing. */
fun masterRecordName(value: String): String = value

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

/** Formats server-owned error tokens for readable, Title Case UI messages. */
fun serverErrorDisplayName(value: String): String = displayName(value.replace('_', ' '))

/** Apply the shared name casing when an editable field loses focus. */
fun TextView.titleCaseOnBlur() {
    setOnFocusChangeListener { _, hasFocus ->
        if (!hasFocus) {
            val current = text?.toString().orEmpty()
            val formatted = displayName(current)
            if (current != formatted) setText(formatted)
        }
    }
}

private fun titleCaseToken(token: String): String {
    if (token.any(Char::isDigit)) return token
    val firstLetter = token.indexOfFirst(Char::isLetter)
    val lastLetter = token.indexOfLast(Char::isLetter)
    if (firstLetter < 0 || lastLetter < firstLetter) return token

    val word = token.substring(firstLetter, lastLetter + 1)
    val formatted = word.split('-').joinToString("-", transform = ::titleCaseWord)
    return token.replaceRange(firstLetter, lastLetter + 1, formatted)
}

private fun titleCaseWord(word: String): String {
    if (word.isEmpty()) return word
    val normalized = word.uppercase(Locale.ROOT)
    return when {
        normalized == "PNL" -> "PnL"
        normalized in titleCaseAcronyms -> normalized
        word.first().isLowerCase() && word.any(Char::isUpperCase) -> word
        else -> word.lowercase(Locale.ROOT).replaceFirstChar { it.titlecase(Locale.ROOT) }
    }
}
