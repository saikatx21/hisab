package com.example.pos.ledger

/** Worker-parity ledger entry for a credit note, including tax-adjustment and stock-return sides. */
object LocalCreditNotePolicy {
    private const val MAX_SAFE_PAISE = 9_007_199_254_740_991L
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
        "cheque" to "1020",
        "credit" to DEBTORS,
    )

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
    ): List<LocalJournalLine> {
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
