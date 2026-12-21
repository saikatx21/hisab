package com.example.pos.ledger

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class LocalCreditNotePolicyTest {
    private val accounts = setOf(
        "1000", "1010", "1020", "1100", "1200", "4000", "4100", "5000", "5100",
        "5900", "5910", "2100", "2110", "2120",
    )

    @Test
    fun commercialCreditNoteMatchesWorkerAndRestoresOriginalLotCost() {
        val lines = LocalCreditNotePolicy.voucherLines(
            totalPaise = 1_770L,
            goodsTaxablePaise = 1_000L,
            serviceTaxablePaise = 500L,
            cgstPaise = 90L,
            sgstPaise = 90L,
            igstPaise = 90L,
            roundOffPaise = 0L,
            cogsReversedPaise = 600L,
            refundMode = "cash",
            taxAdjusted = false,
            stockReturnMode = "original_lot",
            availableAccounts = accounts,
        )

        assertEquals(
            listOf(
                LocalJournalLine("1000", 0L, 1_770L),
                LocalJournalLine("4000", 1_000L, 0L),
                LocalJournalLine("4100", 500L, 0L),
                LocalJournalLine("5910", 270L, 0L),
                LocalJournalLine("5000", 0L, 600L),
                LocalJournalLine("1200", 600L, 0L),
            ),
            lines,
        )
        assertEquals(2_370L, LocalLedgerPostingPolicy.validate(lines).totalPaise)
    }

    @Test
    fun matchesWorkerAtomicCreditNoteVoucherInExactPaise() {
        val lines = LocalCreditNotePolicy.voucherLines(
            totalPaise = 300L,
            goodsTaxablePaise = 212L,
            serviceTaxablePaise = 0L,
            cgstPaise = 19L,
            sgstPaise = 19L,
            igstPaise = 0L,
            roundOffPaise = 50L,
            cogsReversedPaise = 500L,
            refundMode = "cash",
            taxAdjusted = false,
            stockReturnMode = "original_lot",
            availableAccounts = accounts,
        )

        assertEquals(
            listOf(
                LocalJournalLine("1000", 0L, 300L),
                LocalJournalLine("1200", 500L, 0L),
                LocalJournalLine("4000", 212L, 0L),
                LocalJournalLine("5000", 0L, 500L),
                LocalJournalLine("5900", 50L, 0L),
                LocalJournalLine("5910", 38L, 0L),
            ),
            lines.sortedBy { it.accountCode },
        )
        assertEquals(800L, LocalLedgerPostingPolicy.validate(lines).totalPaise)
    }

    @Test
    fun taxAdjustedCreditNoteDebitsOutputIgstAndCreditsDebtors() {
        val lines = LocalCreditNotePolicy.voucherLines(
            totalPaise = 1_180L,
            goodsTaxablePaise = 1_000L,
            serviceTaxablePaise = 0L,
            cgstPaise = 0L,
            sgstPaise = 0L,
            igstPaise = 180L,
            roundOffPaise = 0L,
            cogsReversedPaise = 0L,
            refundMode = "credit",
            taxAdjusted = true,
            stockReturnMode = "original_lot",
            availableAccounts = accounts,
        )

        assertEquals(
            listOf(
                LocalJournalLine("1100", 0L, 1_180L),
                LocalJournalLine("4000", 1_000L, 0L),
                LocalJournalLine("2120", 180L, 0L),
            ),
            lines,
        )
        assertEquals(1_180L, LocalLedgerPostingPolicy.validate(lines).totalPaise)
    }

    @Test
    fun nonReturnedGoodsWriteOffReversesCogsToGoodsWrittenOff() {
        val lines = LocalCreditNotePolicy.voucherLines(
            totalPaise = 100L,
            goodsTaxablePaise = 100L,
            serviceTaxablePaise = 0L,
            cgstPaise = 0L,
            sgstPaise = 0L,
            igstPaise = 0L,
            roundOffPaise = 0L,
            cogsReversedPaise = 40L,
            refundMode = "bank",
            taxAdjusted = false,
            stockReturnMode = "none",
            availableAccounts = accounts,
        )

        assertEquals(40L, lines.single { it.accountCode == "5100" }.debitPaise)
        assertEquals(40L, lines.single { it.accountCode == "5000" }.creditPaise)
        assertEquals(false, lines.any { it.accountCode == "1200" })
    }

    @Test
    fun malformedModesAmountsAndMissingAccountsAreRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            LocalCreditNotePolicy.voucherLines(100, 100, 0, 0, 0, 0, 0, 0, "unknown", false, "original_lot", accounts)
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalCreditNotePolicy.voucherLines(100, 100, 0, 0, 0, 0, 0, 0, "cash", false, "new_lot", accounts)
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalCreditNotePolicy.voucherLines(100, 100, 0, 0, 0, 0, 0, -1, "cash", false, "original_lot", accounts)
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalCreditNotePolicy.voucherLines(100, 100, 0, 0, 0, 0, 0, 0, "cash", false, "original_lot", setOf("4000"))
        }
    }
}
