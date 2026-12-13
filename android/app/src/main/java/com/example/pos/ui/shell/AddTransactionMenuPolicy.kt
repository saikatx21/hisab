package com.example.pos.ui.shell

/** Home transaction shortcuts that are backed by complete client flows today. */
internal object AddTransactionMenuPolicy {
    enum class Group { SALE, PURCHASE, OTHER }

    enum class Action {
        PAY_IN, SALE_RETURN, DELIVERY_CHALLAN, ESTIMATE, PROFORMA_INVOICE,
        SALE_ORDER, SALE_INVOICE, SALE_ASSET,
        PURCHASE, PAY_OUT, PURCHASE_RETURN, PURCHASE_ORDER, PURCHASE_ASSET,
        JOURNAL, EXPENSE, OTHER_INCOME, PARTY_TRANSFER,
    }

    data class Entry(val group: Group, val action: Action, val available: Boolean)

    private val supported = setOf(
        Action.PAY_IN, Action.PURCHASE_RETURN, Action.SALE_ORDER, Action.SALE_INVOICE,
        Action.PAY_OUT, Action.PURCHASE, Action.PURCHASE_ORDER, Action.PURCHASE_ASSET,
        Action.EXPENSE, Action.OTHER_INCOME,
    )

    fun entries(isAdmin: Boolean): List<Entry> = listOf(
        Action.PAY_IN to Group.SALE,
        Action.SALE_RETURN to Group.SALE,
        Action.DELIVERY_CHALLAN to Group.SALE,
        Action.ESTIMATE to Group.SALE,
        Action.PROFORMA_INVOICE to Group.SALE,
        Action.SALE_ORDER to Group.SALE,
        Action.SALE_INVOICE to Group.SALE,
        Action.SALE_ASSET to Group.SALE,
        Action.PURCHASE to Group.PURCHASE,
        Action.PAY_OUT to Group.PURCHASE,
        Action.PURCHASE_RETURN to Group.PURCHASE,
        Action.PURCHASE_ORDER to Group.PURCHASE,
        Action.PURCHASE_ASSET to Group.PURCHASE,
        Action.JOURNAL to Group.OTHER,
        Action.EXPENSE to Group.OTHER,
        Action.OTHER_INCOME to Group.OTHER,
        Action.PARTY_TRANSFER to Group.OTHER,
    ).map { (action, group) ->
        val requiresAdmin = action != Action.SALE_INVOICE
        Entry(group, action, action in supported && (!requiresAdmin || isAdmin))
    }
}
