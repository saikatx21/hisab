package com.example.pos.ledger

/** Kotlin port of Worker `saleVoucherLines` for the existing seeded chart. */
object LocalSaleVoucherPolicy {
    private const val MAX_SAFE_PAISE = 9_007_199_254_740_991L
    private const val CASH = "1000"
    private const val BANK = "1010"
    private const val CHEQUES_IN_HAND = "1020"
    private const val DEBTORS = "1100"
    private const val STOCK = "1200"
    private const val OUTPUT_CGST = "2100"
    private const val OUTPUT_SGST = "2110"
    private const val OUTPUT_IGST = "2120"
    private const val SALES = "4000"
    private const val SERVICE_INCOME = "4100"
    private const val COGS = "5000"
    private const val ROUND_OFF = "5900"

    fun build(
        totalPaise: Long,
        goodsTaxablePaise: Long,
        serviceTaxablePaise: Long,
        cgstPaise: Long,
        sgstPaise: Long,
        igstPaise: Long,
        roundOffPaise: Long,
        cogsPaise: Long,
        paymentMode: String,
        settlements: List<Pair<String, Long>>? = null,
    ): List<LocalJournalLine> {
        require(totalPaise >= 0) { "Sale total cannot be negative" }
        val amounts = listOf(goodsTaxablePaise, serviceTaxablePaise, cgstPaise, sgstPaise, igstPaise, cogsPaise)
        require(totalPaise <= MAX_SAFE_PAISE && amounts.all { it in 0..MAX_SAFE_PAISE }) {
            "Sale amounts must be non-negative safe integer paise values"
        }
        require(roundOffPaise in -MAX_SAFE_PAISE..MAX_SAFE_PAISE) { "Round-off exceeds safe integer paise range" }

        val lines = mutableListOf<LocalJournalLine>()
        fun debit(code: String, amount: Long) { if (amount > 0) lines += LocalJournalLine(code, amount, 0) }
        fun credit(code: String, amount: Long) { if (amount > 0) lines += LocalJournalLine(code, 0, amount) }

        if (settlements == null) {
            val account = when (paymentMode) {
                "cash" -> CASH
                "bank", "card", "upi" -> BANK
                "cheque" -> CHEQUES_IN_HAND
                "credit" -> DEBTORS
                else -> throw IllegalArgumentException("Unknown sale payment mode: $paymentMode")
            }
            debit(account, totalPaise)
        } else {
            require(paymentMode == "split") { "Payment allocations require split payment mode" }
            require(settlements.isNotEmpty()) { "Split sale needs at least one settlement" }
            require(settlements.map { it.first }.distinct().size == settlements.size) {
                "Split sale cannot repeat a payment mode"
            }
            var settled = 0L
            settlements.forEach { (mode, amount) ->
                require(amount > 0) { "Split payment amounts must be positive" }
                settled = Math.addExact(settled, amount)
                val account = when (mode) {
                    "cash" -> CASH
                    "bank", "card", "upi" -> BANK
                    "cheque" -> CHEQUES_IN_HAND
                    "credit" -> DEBTORS
                    else -> throw IllegalArgumentException("Unknown sale payment mode: $mode")
                }
                debit(account, amount)
            }
            require(settled == totalPaise) { "Split payment amounts must equal sale total" }
        }

        credit(SALES, goodsTaxablePaise)
        credit(SERVICE_INCOME, serviceTaxablePaise)
        credit(OUTPUT_CGST, cgstPaise)
        credit(OUTPUT_SGST, sgstPaise)
        credit(OUTPUT_IGST, igstPaise)
        if (roundOffPaise >= 0) credit(ROUND_OFF, roundOffPaise)
        else debit(ROUND_OFF, Math.negateExact(roundOffPaise))
        debit(COGS, cogsPaise)
        credit(STOCK, cogsPaise)

        return LocalLedgerPostingPolicy.validate(lines).lines
    }
}
