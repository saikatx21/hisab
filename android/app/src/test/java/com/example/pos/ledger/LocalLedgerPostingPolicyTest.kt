package com.example.pos.ledger

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class LocalLedgerPostingPolicyTest {
    @Test
    fun `drops zero lines and preserves repeated account lines`() {
        val voucher = LocalLedgerPostingPolicy.validate(
            listOf(
                LocalJournalLine("1000", debitPaise = 500, creditPaise = 0),
                LocalJournalLine("1000", debitPaise = 0, creditPaise = 200),
                LocalJournalLine("4000", debitPaise = 0, creditPaise = 300),
                LocalJournalLine("1010", debitPaise = 0, creditPaise = 0),
            ),
        )

        assertEquals(500L, voucher.totalPaise)
        assertEquals(3, voucher.lines.size)
        assertEquals(listOf("1000", "1000", "4000"), voucher.lines.map { it.accountCode })
    }

    @Test
    fun `rejects negative debit or credit instead of dropping it`() {
        assertThrows(InvalidLocalJournalEntry::class.java) {
            LocalLedgerPostingPolicy.validate(
                listOf(
                    LocalJournalLine("1000", debitPaise = -100, creditPaise = 0),
                    LocalJournalLine("4000", debitPaise = 0, creditPaise = -100),
                ),
            )
        }
    }

    @Test
    fun `rejects unbalanced totals`() {
        assertThrows(InvalidLocalJournalEntry::class.java) {
            LocalLedgerPostingPolicy.validate(
                listOf(
                    LocalJournalLine("1000", debitPaise = 501, creditPaise = 0),
                    LocalJournalLine("4000", debitPaise = 0, creditPaise = 500),
                ),
            )
        }
    }

    @Test
    fun `rejects empty and zero-only vouchers`() {
        assertThrows(InvalidLocalJournalEntry::class.java) {
            LocalLedgerPostingPolicy.validate(emptyList())
        }
        assertThrows(InvalidLocalJournalEntry::class.java) {
            LocalLedgerPostingPolicy.validate(
                listOf(LocalJournalLine("1000", debitPaise = 0, creditPaise = 0)),
            )
        }
    }

    @Test
    fun `rejects totals that overflow integer paise`() {
        assertThrows(InvalidLocalJournalEntry::class.java) {
            LocalLedgerPostingPolicy.validate(
                listOf(
                    LocalJournalLine("1000", debitPaise = Long.MAX_VALUE, creditPaise = 0),
                    LocalJournalLine("1000", debitPaise = 1, creditPaise = 0),
                    LocalJournalLine("4000", debitPaise = 0, creditPaise = 1),
                ),
            )
        }
    }
}
