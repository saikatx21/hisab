package com.example.pos.ledger

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.LocalDate

class LocalCreditNotePolicyTest {
    private val accounts = setOf(
        "1000", "1010", "1020", "1100", "1200", "2040", "4000", "4100", "5000", "5100",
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
            taxDecision = LocalCreditNotePolicy.TaxDecisionInput(
                LocalCreditNotePolicy.TaxReason.GOODS_RETURN,
                LocalDate.parse("2026-12-21"), LocalDate.parse("2026-12-31"),
                LocalCreditNotePolicy.RecipientType.REGISTERED, LocalCreditNotePolicy.TaxEvidence.ITC_REVERSED,
                "ims:acceptance-1",
            ),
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
    fun bankRefundCreditsWorkerBankControlAccount() {
        val lines = LocalCreditNotePolicy.voucherLines(
            totalPaise = 100L,
            goodsTaxablePaise = 100L,
            serviceTaxablePaise = 0L,
            cgstPaise = 0L,
            sgstPaise = 0L,
            igstPaise = 0L,
            roundOffPaise = 0L,
            cogsReversedPaise = 0L,
            refundMode = "bank",
            taxAdjusted = false,
            stockReturnMode = "original_lot",
            availableAccounts = accounts,
        )

        assertEquals(
            listOf(
                LocalJournalLine("1010", 0L, 100L),
                LocalJournalLine("4000", 100L, 0L),
            ),
            lines,
        )
        assertEquals(100L, LocalLedgerPostingPolicy.validate(lines).totalPaise)
    }

    @Test
    fun chequeRefundCreditsWorkerChequesIssuedAccount() {
        val lines = LocalCreditNotePolicy.voucherLines(
            totalPaise = 590L,
            goodsTaxablePaise = 500L,
            serviceTaxablePaise = 0L,
            cgstPaise = 45L,
            sgstPaise = 45L,
            igstPaise = 0L,
            roundOffPaise = 0L,
            cogsReversedPaise = 0L,
            refundMode = "cheque",
            taxAdjusted = false,
            stockReturnMode = "original_lot",
            availableAccounts = accounts,
        )

        assertEquals(590L, lines.single { it.accountCode == "2040" }.creditPaise)
        assertEquals(590L, LocalLedgerPostingPolicy.validate(lines).totalPaise)
    }

    @Test
    fun cardAndUpiRefundsCreditWorkerBankControlAccount() {
        listOf("card", "upi").forEach { mode ->
            val lines = LocalCreditNotePolicy.voucherLines(
                totalPaise = 590L,
                goodsTaxablePaise = 500L,
                serviceTaxablePaise = 0L,
                cgstPaise = 45L,
                sgstPaise = 45L,
                igstPaise = 0L,
                roundOffPaise = 0L,
                cogsReversedPaise = 0L,
                refundMode = mode,
                taxAdjusted = false,
                stockReturnMode = "original_lot",
                availableAccounts = accounts,
            )
            assertEquals(590L, lines.single { it.accountCode == "1010" }.creditPaise)
            assertEquals(590L, LocalLedgerPostingPolicy.validate(lines).totalPaise)
        }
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

    @Test
    fun qualifyingReasonsRequireEvidenceAndStayWithinDeadline() {
        val reasons = listOf(
            LocalCreditNotePolicy.TaxReason.GOODS_RETURN,
            LocalCreditNotePolicy.TaxReason.PRICE_OR_TAX_OVERCHARGE,
            LocalCreditNotePolicy.TaxReason.DEFICIENT_SUPPLY,
            LocalCreditNotePolicy.TaxReason.POST_SUPPLY_DISCOUNT,
        )
        reasons.forEach { reason ->
            assertEquals(true, LocalCreditNotePolicy.allowsTaxAdjustment(input(reason = reason, evidence = LocalCreditNotePolicy.TaxEvidence.ITC_NOT_AVAILED)))
        }
        assertEquals(false, LocalCreditNotePolicy.allowsTaxAdjustment(input(reason = LocalCreditNotePolicy.TaxReason.COMMERCIAL_ONLY)))
        assertEquals(false, LocalCreditNotePolicy.allowsTaxAdjustment(input(evidence = LocalCreditNotePolicy.TaxEvidence.IMS_PENDING)))
        assertEquals(false, LocalCreditNotePolicy.allowsTaxAdjustment(input(evidence = LocalCreditNotePolicy.TaxEvidence.UNKNOWN)))
        assertEquals(false, LocalCreditNotePolicy.allowsTaxAdjustment(input(evidenceReference = " ")))
        assertEquals(false, LocalCreditNotePolicy.allowsTaxAdjustment(input(noteDate = "2027-01-01")))
        assertEquals(true, LocalCreditNotePolicy.allowsTaxAdjustment(input(
            recipientType = LocalCreditNotePolicy.RecipientType.UNREGISTERED,
            evidence = LocalCreditNotePolicy.TaxEvidence.INCIDENCE_NOT_PASSED,
        )))
        assertEquals(false, LocalCreditNotePolicy.allowsTaxAdjustment(input(
            recipientType = LocalCreditNotePolicy.RecipientType.UNREGISTERED,
            evidence = LocalCreditNotePolicy.TaxEvidence.ITC_REVERSED,
        )))
        assertThrows(IllegalArgumentException::class.java) {
            LocalCreditNotePolicy.voucherLines(1_180, 1_000, 0, 90, 90, 0, 0, 0, "credit", true, "original_lot", accounts)
        }
    }

    @Test
    fun postSupplyDiscountTaxAdjustmentStartsOnEffectiveDate() {
        assertEquals(false, LocalCreditNotePolicy.allowsTaxAdjustment(input(
            reason = LocalCreditNotePolicy.TaxReason.POST_SUPPLY_DISCOUNT,
            noteDate = "2026-10-31",
        )))
        assertEquals(true, LocalCreditNotePolicy.allowsTaxAdjustment(input(
            reason = LocalCreditNotePolicy.TaxReason.POST_SUPPLY_DISCOUNT,
            noteDate = "2026-11-01",
        )))
    }

    @Test
    fun lineTaxUsesIntegerPaiseAndLastNoteTakesExactComponentRemainder() {
        val original = LocalCreditNotePolicy.TaxComponents(101, 99, 0, 7)
        val first = LocalCreditNotePolicy.remainingLineTax(3, 0, original, LocalCreditNotePolicy.TaxComponents(0, 0, 0, 0), 1)
        assertEquals(LocalCreditNotePolicy.TaxComponents(34, 33, 0, 2), first)
        val last = LocalCreditNotePolicy.remainingLineTax(3, 2, original, LocalCreditNotePolicy.TaxComponents(67, 66, 0, 5), 1)
        assertEquals(LocalCreditNotePolicy.TaxComponents(34, 33, 0, 2), last)
        assertThrows(IllegalArgumentException::class.java) {
            LocalCreditNotePolicy.remainingLineTax(3, 3, original, LocalCreditNotePolicy.TaxComponents(0, 0, 0, 0), 1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalCreditNotePolicy.remainingLineTax(3, 1, original, LocalCreditNotePolicy.TaxComponents(102, 0, 0, 0), 1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalCreditNotePolicy.remainingLineTax(
                Long.MAX_VALUE, 0,
                LocalCreditNotePolicy.TaxComponents(9_007_199_254_740_991L, 0, 0, 0),
                LocalCreditNotePolicy.TaxComponents(0, 0, 0, 0),
                Long.MAX_VALUE - 1,
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalCreditNotePolicy.remainingLineTax(
                1, 0,
                LocalCreditNotePolicy.TaxComponents(Long.MAX_VALUE, 0, 0, 0),
                LocalCreditNotePolicy.TaxComponents(0, 0, 0, 0),
                1,
            )
        }
    }

    private fun input(
        reason: LocalCreditNotePolicy.TaxReason = LocalCreditNotePolicy.TaxReason.GOODS_RETURN,
        noteDate: String = "2026-12-31",
        recipientType: LocalCreditNotePolicy.RecipientType = LocalCreditNotePolicy.RecipientType.REGISTERED,
        evidence: LocalCreditNotePolicy.TaxEvidence = LocalCreditNotePolicy.TaxEvidence.ITC_REVERSED,
        evidenceReference: String = "recipient-evidence-1",
    ) = LocalCreditNotePolicy.TaxDecisionInput(
        reason, LocalDate.parse(noteDate), LocalDate.parse("2026-12-31"), recipientType, evidence, evidenceReference,
    )
}
