package com.example.pos.ui.shell

/** Actions available from a Home transaction, based only on known server data. */
internal object HomeTransactionActionPolicy {
    enum class Action { OPEN_PARTY, PRINT_BILL, SHARE_BILL, OPEN_SALES_REGISTER }
    enum class SettlementStatus { PAID_AT_SALE, CREDIT_SALE }

    fun settlementStatus(kind: String, paymentMode: String): SettlementStatus? {
        if (kind != "sale") return null
        return when (paymentMode) {
            "credit" -> SettlementStatus.CREDIT_SALE
            "cash", "bank", "upi", "card", "cheque", "split" -> SettlementStatus.PAID_AT_SALE
            else -> null
        }
    }

    fun actions(kind: String, saleRef: String?, hasParty: Boolean): List<Action> = buildList {
        if (hasParty) add(Action.OPEN_PARTY)
        if (kind == "sale" && !saleRef.isNullOrBlank()) {
            add(Action.PRINT_BILL)
            add(Action.SHARE_BILL)
        }
        add(Action.OPEN_SALES_REGISTER)
    }
}
