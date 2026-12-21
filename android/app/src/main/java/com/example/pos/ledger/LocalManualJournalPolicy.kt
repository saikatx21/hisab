package com.example.pos.ledger

import java.time.LocalDate

/** Mirrors the Worker manual-journal validation and protected control-account set. */
object LocalManualJournalPolicy {
    private val controlAccounts = setOf(
        "1000", "1010", "1020", "1100", "1200", "1300", "1310", "1320", "2000", "2040",
        "2100", "2110", "2120", "1110", "1210", "2010", "2020", "2030", "1400", "1410", "2200",
    )

    fun isControlAccount(accountCode: String): Boolean = accountCode in controlAccounts

    fun formatNumber(financialYear: String, number: Long): String {
        require(financialYear.matches(Regex("\\d{2}-\\d{2}"))) { "Financial year must use YY-YY format" }
        require(number in 1..MAX_SAFE_INTEGER) { "Journal number is outside the Worker's safe integer range" }
        return "JV/$financialYear/${number.toString().padStart(6, '0')}"
    }

    fun validate(
        clientRef: String,
        entryDate: String,
        narration: String,
        lines: List<LocalJournalLine>,
        availableAccounts: Set<String>,
    ): ValidatedLocalJournal {
        require(clientRef.length in 1..128 && clientRef.trim() == clientRef) {
            "Journal reference must contain 1 to 128 trimmed characters"
        }
        require(narration.isNotBlank() && narration.length <= 500) {
            "Journal narration must contain 1 to 500 characters"
        }
        require(runCatching { LocalDate.parse(entryDate) }.isSuccess) {
            "Journal date must be a valid YYYY-MM-DD date"
        }
        require(lines.size in 2..100) { "Journal requires 2 to 100 lines" }
        lines.forEach { line ->
            require(ACCOUNT_CODE.matches(line.accountCode)) { "Journal account code must contain four digits" }
            require(line.accountCode in availableAccounts) { "Journal account is missing from the company chart" }
            require(!isControlAccount(line.accountCode)) { "Control accounts require their linked transaction form" }
            require(line.debitPaise >= 0L && line.creditPaise >= 0L) { "Journal amounts cannot be negative" }
            require((line.debitPaise > 0L) xor (line.creditPaise > 0L)) {
                "Each journal line must contain exactly one positive debit or credit"
            }
            require(line.debitPaise <= MAX_SAFE_INTEGER && line.creditPaise <= MAX_SAFE_INTEGER) {
                "Journal amount exceeds the safe integer-paise range"
            }
        }
        val validated = LocalLedgerPostingPolicy.validate(lines)
        require(validated.totalPaise <= MAX_SAFE_INTEGER) { "Journal total exceeds the safe integer-paise range" }
        return validated
    }

    private val ACCOUNT_CODE = Regex("^\\d{4}$")
    private const val MAX_SAFE_INTEGER = 9_007_199_254_740_991L
}
