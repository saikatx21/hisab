package com.example.pos.ledger

import java.time.LocalDate

/** Worker-parity ledger entry for a credit note, including tax-adjustment and stock-return sides. */
object LocalCreditNotePolicy {
    private const val MAX_SAFE_PAISE = 9_007_199_254_740_991L
    private val POST_SUPPLY_DISCOUNT_EFFECTIVE_DATE = LocalDate.parse("2026-11-01")
    private const val SALES = "4000"
    private const val SERVICE_INCOME = "4100"
    private const val DEBTORS = "1100"
    private const val STOCK = "1200"
    private const val OUTPUT_CGST = "2100"
    private const val OUTPUT_SGST = "2110"
    private const val OUTPUT_IGST = "2120"
    private const val COGS = "5000"
    private const val GOODS_WRITTEN_OFF = "5100"
    private const val ROUND_OFF = "5900"
    private const val GST_NOT_RECOVERABLE = "5910"

    private val settlementAccounts = mapOf(
        "cash" to "1000",
        "bank" to "1010",
        "card" to "1010",
        "upi" to "1010",
        "cheque" to "2040", // A refund cheque is issued; 1020 is for cheques received.
        "credit" to DEBTORS,
    )

    enum class TaxReason { GOODS_RETURN, PRICE_OR_TAX_OVERCHARGE, DEFICIENT_SUPPLY, POST_SUPPLY_DISCOUNT, COMMERCIAL_ONLY }
    enum class RecipientType { REGISTERED, UNREGISTERED }
    enum class TaxEvidence { ITC_REVERSED, ITC_NOT_AVAILED, INCIDENCE_NOT_PASSED, UNKNOWN, IMS_PENDING }
    data class TaxDecisionInput(
        val reason: TaxReason,
        val noteDate: LocalDate,
        val s34Deadline: LocalDate,
        val recipientType: RecipientType,
        val evidence: TaxEvidence,
        val evidenceReference: String,
        val annualReturnNotFiled: Boolean = false,
    )
    data class TaxComponents(val cgstPaise: Long, val sgstPaise: Long, val igstPaise: Long, val cessPaise: Long = 0L)

    fun allowsTaxAdjustment(input: TaxDecisionInput): Boolean {
        if (input.noteDate.isAfter(input.s34Deadline) || input.reason == TaxReason.COMMERCIAL_ONLY) return false
        if (input.reason == TaxReason.POST_SUPPLY_DISCOUNT && input.noteDate.isBefore(POST_SUPPLY_DISCOUNT_EFFECTIVE_DATE)) return false
        if (input.evidenceReference.isBlank()) return false
        return when (input.recipientType) {
            RecipientType.REGISTERED -> input.evidence == TaxEvidence.ITC_REVERSED || input.evidence == TaxEvidence.ITC_NOT_AVAILED
            RecipientType.UNREGISTERED -> input.evidence == TaxEvidence.INCIDENCE_NOT_PASSED
        }
    }

    /** Pro-rata component reduction, preserving the exact residue for the final note on a line. */
    fun remainingLineTax(
        originalQtyMilli: Long,
        creditedQtyMilli: Long,
        originalTax: TaxComponents,
        priorTax: TaxComponents,
        noteQtyMilli: Long,
    ): TaxComponents {
        require(originalQtyMilli > 0 && creditedQtyMilli in 0..originalQtyMilli && noteQtyMilli > 0 && noteQtyMilli <= originalQtyMilli - creditedQtyMilli) {
            "Credit-note quantity exceeds the remaining invoice-line quantity"
        }
        val original = listOf(originalTax.cgstPaise, originalTax.sgstPaise, originalTax.igstPaise, originalTax.cessPaise)
        val prior = listOf(priorTax.cgstPaise, priorTax.sgstPaise, priorTax.igstPaise, priorTax.cessPaise)
        require(original.all { it in 0..MAX_SAFE_PAISE } && prior.indices.all { prior[it] in 0..original[it] }) {
            "Credit-note tax exceeds the original invoice-line tax"
        }
        val isLast = creditedQtyMilli + noteQtyMilli == originalQtyMilli
        val result = original.indices.map { index ->
            val remainingTax = original[index] - prior[index]
            if (isLast) remainingTax else LocalCreditNoteReturnAmountsPolicy.portion(original[index], noteQtyMilli, originalQtyMilli).coerceAtMost(remainingTax)
        }
        return TaxComponents(result[0], result[1], result[2], result[3])
    }

    fun voucherLines(
        totalPaise: Long,
        goodsTaxablePaise: Long,
        serviceTaxablePaise: Long,
        cgstPaise: Long,
        sgstPaise: Long,
        igstPaise: Long,
        roundOffPaise: Long,
        cogsReversedPaise: Long,
        refundMode: String,
        taxAdjusted: Boolean,
        stockReturnMode: String,
        availableAccounts: Set<String>,
        taxDecision: TaxDecisionInput? = null,
    ): List<LocalJournalLine> {
        require(!taxAdjusted || (taxDecision != null && allowsTaxAdjustment(taxDecision))) {
            "Tax adjustment requires an eligible reason, deadline, and recipient evidence"
        }
        val settlement = settlementAccounts[refundMode]
            ?: throw IllegalArgumentException("Refund mode is invalid")
        require(stockReturnMode == "original_lot" || stockReturnMode == "none") {
            "Only original-lot or non-restock credit notes are enabled"
        }
        val amounts = listOf(
            totalPaise, goodsTaxablePaise, serviceTaxablePaise,
            cgstPaise, sgstPaise, igstPaise, cogsReversedPaise,
        )
        require(amounts.all { it in 0..MAX_SAFE_PAISE } && totalPaise > 0L) {
            "Credit-note amounts must be positive safe integer paise values"
        }
        require(roundOffPaise in -MAX_SAFE_PAISE..MAX_SAFE_PAISE) {
            "Credit-note round-off is outside the supported range"
        }

        val lines = mutableListOf<LocalJournalLine>()
        lines += LocalJournalLine(settlement, 0L, totalPaise)
        lines += LocalJournalLine(SALES, goodsTaxablePaise, 0L)
        lines += LocalJournalLine(SERVICE_INCOME, serviceTaxablePaise, 0L)
        val taxTotal = safeAdd(safeAdd(cgstPaise, sgstPaise), igstPaise)
        if (taxAdjusted) {
            lines += LocalJournalLine(OUTPUT_CGST, cgstPaise, 0L)
            lines += LocalJournalLine(OUTPUT_SGST, sgstPaise, 0L)
            lines += LocalJournalLine(OUTPUT_IGST, igstPaise, 0L)
        } else {
            lines += LocalJournalLine(GST_NOT_RECOVERABLE, taxTotal, 0L)
        }
        lines += if (roundOffPaise >= 0L) {
            LocalJournalLine(ROUND_OFF, roundOffPaise, 0L)
        } else {
            LocalJournalLine(ROUND_OFF, 0L, -roundOffPaise)
        }
        if (cogsReversedPaise > 0L) {
            lines += LocalJournalLine(COGS, 0L, cogsReversedPaise)
            lines += LocalJournalLine(
                if (stockReturnMode == "none") GOODS_WRITTEN_OFF else STOCK,
                cogsReversedPaise,
                0L,
            )
        }

        val nonZeroAccounts = lines.filter { it.debitPaise != 0L || it.creditPaise != 0L }
            .map(LocalJournalLine::accountCode)
            .toSet()
        require(availableAccounts.containsAll(nonZeroAccounts)) {
            "The company chart is missing a credit-note account"
        }
        return LocalLedgerPostingPolicy.validate(lines).lines
    }

    private fun safeAdd(left: Long, right: Long): Long {
        val total = try {
            Math.addExact(left, right)
        } catch (error: ArithmeticException) {
            throw IllegalArgumentException("Credit-note tax total exceeds the safe integer range", error)
        }
        require(total in 0..MAX_SAFE_PAISE) { "Credit-note tax total exceeds the safe integer range" }
        return total
    }
}
