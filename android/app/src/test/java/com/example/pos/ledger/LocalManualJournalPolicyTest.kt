package com.example.pos.ledger

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class LocalManualJournalPolicyTest {
    private val availableAccounts = setOf("3000", "4000", "5200", "5400", "1000", "1100", "2000")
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
    fun `allows Worker control accounts while rejecting malformed journal lines`() {
        val controlAccount = LocalManualJournalPolicy.validate(
            "journal-control", "2026-12-14", "Cash adjustment",
            listOf(LocalJournalLine("1000", 100L, 0L), LocalJournalLine("5200", 0L, 100L)),
            availableAccounts,
        )
        assertEquals(100L, controlAccount.totalPaise)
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
    fun `manual debtor and creditor lines require a matching party`() {
        val supplierLine = LocalJournalLine("2000", 0L, 20_000L, partyId = 7)
        val validated = LocalManualJournalPolicy.validate(
            "journal-supplier", "2026-12-14", "Supplier opening adjustment",
            listOf(LocalJournalLine("3000", 20_000L, 0L), supplierLine),
            availableAccounts,
            partyTypes = mapOf(7 to "supplier"),
        )
        assertEquals(20_000L, validated.totalPaise)
        assertEquals(7, validated.lines.last().partyId)

        assertThrows(IllegalArgumentException::class.java) {
            LocalManualJournalPolicy.validate(
                "journal-missing-party", "2026-12-14", "Missing supplier",
                listOf(LocalJournalLine("3000", 20_000L, 0L), LocalJournalLine("2000", 0L, 20_000L)),
                availableAccounts,
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalManualJournalPolicy.validate(
                "journal-wrong-party", "2026-12-14", "Wrong party type",
                listOf(LocalJournalLine("3000", 20_000L, 0L), LocalJournalLine("2000", 0L, 20_000L, partyId = 7)),
                availableAccounts,
                partyTypes = mapOf(7 to "customer"),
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
