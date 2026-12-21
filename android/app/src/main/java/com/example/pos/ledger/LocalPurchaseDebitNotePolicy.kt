package com.example.pos.ledger

import java.math.BigInteger

data class LocalPurchaseDebitNoteSourceAmounts(
    val remainingQty: Long,
    val taxableRemainingPaise: Long,
    val cgstRemainingPaise: Long,
    val sgstRemainingPaise: Long,
    val igstRemainingPaise: Long,
    val stockCostRemainingPaise: Long,
)

data class LocalPurchaseDebitNoteLineAmounts(
    val quantity: Long,
    val taxablePaise: Long,
    val cgstPaise: Long,
    val sgstPaise: Long,
    val igstPaise: Long,
    val stockCostPaise: Long,
)

/** Pure parity for Worker safePortion and purchaseDebitNoteVoucherLines. */
object LocalPurchaseDebitNotePolicy {
    private const val MAX_SAFE_INTEGER = 9_007_199_254_740_991L
    const val SUNDRY_CREDITORS = "2000"
    const val STOCK = "1200"
    const val INPUT_CGST = "1300"
    const val INPUT_SGST = "1310"
    const val INPUT_IGST = "1320"

    fun lineAmounts(
        source: LocalPurchaseDebitNoteSourceAmounts,
        quantity: Long,
        fifoCostPaise: Long,
    ): LocalPurchaseDebitNoteLineAmounts {
        require(source.remainingQty in 1..MAX_SAFE_INTEGER && quantity in 1..source.remainingQty) {
            "Purchase return quantity exceeds the source line balance"
        }
        val sourceAmounts = listOf(
            source.taxableRemainingPaise,
            source.cgstRemainingPaise,
            source.sgstRemainingPaise,
            source.igstRemainingPaise,
            source.stockCostRemainingPaise,
        )
        require(sourceAmounts.all { it in 0..MAX_SAFE_INTEGER }) {
            "Purchase return source amounts are outside the supported integer-paise range"
        }
        require(fifoCostPaise in 0..source.stockCostRemainingPaise) {
            "Purchase return FIFO cost exceeds its remaining source cost"
        }
        if (quantity == source.remainingQty) {
            require(fifoCostPaise == source.stockCostRemainingPaise) {
                "Final purchase return must consume the exact remaining FIFO cost"
            }
        }
        return LocalPurchaseDebitNoteLineAmounts(
            quantity = quantity,
            taxablePaise = portion(source.taxableRemainingPaise, quantity, source.remainingQty),
            cgstPaise = portion(source.cgstRemainingPaise, quantity, source.remainingQty),
            sgstPaise = portion(source.sgstRemainingPaise, quantity, source.remainingQty),
            igstPaise = portion(source.igstRemainingPaise, quantity, source.remainingQty),
            stockCostPaise = fifoCostPaise,
        )
    }

    /** Mirror Worker purchaseDebitNoteVoucherLines and validate exact balance. */
    fun voucherLines(
        lines: List<LocalPurchaseDebitNoteLineAmounts>,
        availableAccounts: Set<String>,
    ): List<LocalJournalLine> {
        require(lines.isNotEmpty()) { "A purchase debit note needs at least one line" }
        var stockCost = 0L
        var cgst = 0L
        var sgst = 0L
        var igst = 0L
        for (line in lines) {
            require(line.quantity > 0 && listOf(
                line.taxablePaise, line.cgstPaise, line.sgstPaise,
                line.igstPaise, line.stockCostPaise,
            ).all { it in 0..MAX_SAFE_INTEGER }) { "Purchase debit-note amounts are invalid" }
            stockCost = safeAdd(stockCost, line.stockCostPaise)
            cgst = safeAdd(cgst, line.cgstPaise)
            sgst = safeAdd(sgst, line.sgstPaise)
            igst = safeAdd(igst, line.igstPaise)
        }
        val total = safeAdd(safeAdd(safeAdd(stockCost, cgst), sgst), igst)
        val draft = buildList {
            add(LocalJournalLine(SUNDRY_CREDITORS, total, 0L))
            add(LocalJournalLine(STOCK, 0L, stockCost))
            add(LocalJournalLine(INPUT_CGST, 0L, cgst))
            add(LocalJournalLine(INPUT_SGST, 0L, sgst))
            add(LocalJournalLine(INPUT_IGST, 0L, igst))
        }
        val validated = LocalLedgerPostingPolicy.validate(draft).lines
        require(validated.all { it.accountCode in availableAccounts }) {
            "The company chart is missing a purchase debit-note account"
        }
        return validated
    }

    /** Worker safePortion: half-up rounding from the current remaining basis. */
    fun portion(valuePaise: Long, part: Long, whole: Long): Long {
        require(valuePaise in 0..MAX_SAFE_INTEGER && whole in 1..MAX_SAFE_INTEGER && part in 0..whole) {
            "Purchase return portion is outside the supported integer range"
        }
        if (part == 0L || valuePaise == 0L) return 0L
        if (part == whole) return valuePaise
        val maximum = BigInteger.valueOf(MAX_SAFE_INTEGER)
        val product = BigInteger.valueOf(valuePaise).multiply(BigInteger.valueOf(part))
        val half = BigInteger.valueOf(whole / 2L)
        require(product <= maximum && product <= maximum.subtract(half)) {
            "Purchase return arithmetic exceeds the Worker's safe integer range"
        }
        return product.add(half).divide(BigInteger.valueOf(whole)).longValueExact()
    }

    private fun safeAdd(left: Long, right: Long): Long {
        require(left in 0..MAX_SAFE_INTEGER && right in 0..MAX_SAFE_INTEGER) {
            "Purchase debit-note amount is outside the supported integer-paise range"
        }
        val sum = Math.addExact(left, right)
        require(sum <= MAX_SAFE_INTEGER) { "Purchase debit-note total exceeds the Worker's safe integer range" }
        return sum
    }
}
