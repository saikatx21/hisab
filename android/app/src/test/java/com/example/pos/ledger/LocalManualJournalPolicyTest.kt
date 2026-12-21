package com.example.pos.ledger

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class LocalManualJournalPolicyTest {
    private val availableAccounts = setOf("3000", "4000", "5200", "5400", "1000")
    private val lines = listOf(
        LocalJournalLine("5200", 12_500L, 0L),
        LocalJournalLine("5400", 7_500L, 0L),
        LocalJournalLine("3000", 0L, 20_000L),
    )

    @Test
    fun `matches Worker balanced manual journal vector`() {
        val validated = LocalManualJournalPolicy.validate(
            "journal-1", "2026-12-14", "Depreciation adjustment", lines, availableAccounts,
        )
        assertEquals(20_000L, validated.totalPaise)
        assertEquals("JV/26-27/000001", LocalManualJournalPolicy.formatNumber("26-27", 1L))
    }

    @Test
    fun `rejects Worker control accounts and malformed journal lines`() {
        assertThrows(IllegalArgumentException::class.java) {
            LocalManualJournalPolicy.validate(
                "journal-control", "2026-12-14", "Control bypass",
                listOf(LocalJournalLine("1000", 100L, 0L), LocalJournalLine("5200", 0L, 100L)),
                availableAccounts,
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalManualJournalPolicy.validate(
                "journal-unbalanced", "2026-12-14", "Unbalanced",
                listOf(LocalJournalLine("5200", 101L, 0L), LocalJournalLine("3000", 0L, 100L)),
                availableAccounts,
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalManualJournalPolicy.validate(
                "journal-bad-date", "2026-02-30", "Invalid date", lines, availableAccounts,
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalManualJournalPolicy.validate(
                "journal-both-sides", "2026-12-14", "Invalid line",
                listOf(LocalJournalLine("5200", 100L, 100L), LocalJournalLine("3000", 0L, 0L)),
                availableAccounts,
            )
        }
    }

    @Test
    fun `rejects unknown account, invalid reference, and totals beyond Worker precision`() {
        assertThrows(IllegalArgumentException::class.java) {
            LocalManualJournalPolicy.validate(
                "journal-unknown", "2026-12-14", "Unknown account",
                listOf(LocalJournalLine("9999", 100L, 0L), LocalJournalLine("3000", 0L, 100L)),
                availableAccounts,
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalManualJournalPolicy.validate(" journal", "2026-12-14", "Bad ref", lines, availableAccounts)
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalManualJournalPolicy.validate(
                "journal-large", "2026-12-14", "Unsafe total",
                listOf(
                    LocalJournalLine("5200", 9_007_199_254_740_992L, 0L),
                    LocalJournalLine("3000", 0L, 9_007_199_254_740_992L),
                ),
                availableAccounts,
            )
        }
    }
}
