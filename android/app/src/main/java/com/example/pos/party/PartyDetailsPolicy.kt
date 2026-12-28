package com.example.pos.party

/** Presentation-only formatting for the server-backed party detail screen. */
object PartyDetailsPolicy {
    enum class TransactionAction {
        PAY_IN, PAY_OUT, CASH_SALE, CREDIT_SALE, PURCHASE, PURCHASE_ORDER, SALE_ORDER,
        SALE_ASSET, PURCHASE_ASSET, PARTY_TRANSFER, EXPENSE,
    }

    fun transactionActions(partyType: String): List<TransactionAction> = when (partyType) {
        "customer" -> listOf(
            TransactionAction.PAY_IN,
            TransactionAction.CASH_SALE,
            TransactionAction.CREDIT_SALE,
            TransactionAction.SALE_ORDER,
            TransactionAction.SALE_ASSET,
            TransactionAction.PARTY_TRANSFER,
            TransactionAction.EXPENSE,
        )
        "supplier" -> listOf(
            TransactionAction.PAY_OUT,
            TransactionAction.PURCHASE,
            TransactionAction.PURCHASE_ORDER,
            TransactionAction.PURCHASE_ASSET,
            TransactionAction.PARTY_TRANSFER,
            TransactionAction.EXPENSE,
        )
        else -> emptyList()
    }

    fun subtitle(partyType: String, gstin: String?, phone: String?): String = buildList {
        add(if (partyType == PartyPolicy.PartyType.SUPPLIER.wire) "Supplier" else "Customer")
        gstin?.takeIf { it.isNotBlank() }?.let { add("GSTIN: $it") }
        phone?.takeIf { it.isNotBlank() }?.let { add(it) }
    }.joinToString(" · ")

    fun agingSummary(aging: Map<String, Long>): String = listOf(
        "0–30" to "0_30",
        "31–60" to "31_60",
        "61–90" to "61_90",
        "90+" to "90_plus",
    ).joinToString(" · ") { (label, key) ->
        "$label: ${PartyTransactionPolicy.formatPaise(aging[key] ?: 0L)}"
    }
}
