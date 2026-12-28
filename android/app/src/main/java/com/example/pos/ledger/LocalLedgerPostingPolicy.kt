package com.example.pos.ledger

data class LocalJournalLine(
    val accountCode: String,
    val debitPaise: Long,
    val creditPaise: Long,
    val partyId: Int? = null,
)

data class ValidatedLocalJournal(
    val lines: List<LocalJournalLine>,
    val totalPaise: Long,
)

class InvalidLocalJournalEntry(message: String, cause: Throwable? = null) :
    IllegalArgumentException(message, cause)

/** Kotlin port of Worker ledger.js buildVoucher validation. */
object LocalLedgerPostingPolicy {
    fun validate(lines: List<LocalJournalLine>): ValidatedLocalJournal {
        if (lines.any { it.debitPaise < 0 || it.creditPaise < 0 }) {
            throw InvalidLocalJournalEntry("Journal amounts cannot be negative")
        }
        if (lines.any { it.accountCode.isBlank() }) {
            throw InvalidLocalJournalEntry("Journal account code is required")
        }

        val keptLines = lines.filter { it.debitPaise != 0L || it.creditPaise != 0L }
        if (keptLines.isEmpty()) {
            throw InvalidLocalJournalEntry("Journal entry has no non-zero lines")
        }

        val debits = safeTotal(keptLines.map(LocalJournalLine::debitPaise))
        val credits = safeTotal(keptLines.map(LocalJournalLine::creditPaise))
        if (debits != credits) {
            throw InvalidLocalJournalEntry("Journal debits and credits do not balance")
        }

        return ValidatedLocalJournal(keptLines, debits)
    }

    private fun safeTotal(amounts: List<Long>): Long = try {
        amounts.fold(0L) { total, amount -> Math.addExact(total, amount) }
    } catch (overflow: ArithmeticException) {
        throw InvalidLocalJournalEntry("Journal total exceeds the supported integer-paise range", overflow)
    }
}
