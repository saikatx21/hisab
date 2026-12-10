package com.example.pos.ui.shell

/** Actions available from a Home transaction, based only on known server data. */
internal object HomeTransactionActionPolicy {
    enum class Action { OPEN_PARTY, PRINT_BILL, SHARE_BILL, OPEN_SALES_REGISTER, OPEN_ORDER_REGISTER }
    enum class SettlementStatus { PAID_AT_SALE, CREDIT_SALE }
    enum class InvoiceStatus { PAID, CREDITED, PARTIAL, PARTIAL_CREDIT, UNPAID, OUTSTANDING }
    enum class SaleOrderStatus { OPEN }

    fun saleOrderStatus(kind: String, status: String?): SaleOrderStatus? =
        if (kind == "sale_order" && status == "open") SaleOrderStatus.OPEN else null

    fun invoiceStatus(outstandingPaise: Long?, serverStatus: String? = null): InvoiceStatus? = when {
        serverStatus == "credited" -> InvoiceStatus.CREDITED
        serverStatus == "paid" -> InvoiceStatus.PAID
        serverStatus == "partial" -> InvoiceStatus.PARTIAL
        serverStatus == "partial_credit" -> InvoiceStatus.PARTIAL_CREDIT
        serverStatus == "unpaid" -> InvoiceStatus.UNPAID
        outstandingPaise == null || outstandingPaise < 0L -> null
        outstandingPaise == 0L -> InvoiceStatus.PAID
        else -> InvoiceStatus.OUTSTANDING
    }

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
        if (kind == "sale_order") {
            add(Action.OPEN_ORDER_REGISTER)
            return@buildList
        }
        if (kind == "sale" && !saleRef.isNullOrBlank()) {
            add(Action.PRINT_BILL)
            add(Action.SHARE_BILL)
        }
        add(Action.OPEN_SALES_REGISTER)
    }
}
