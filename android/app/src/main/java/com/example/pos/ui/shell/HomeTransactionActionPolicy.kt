package com.example.pos.ui.shell

/** Actions available from a Home transaction, based only on known server data. */
internal object HomeTransactionActionPolicy {
    enum class Action { OPEN_PARTY, PRINT_BILL, SHARE_BILL, OPEN_SALES_REGISTER, OPEN_ORDER_REGISTER, OPEN_DAY_BOOK, OPEN_PURCHASE_REGISTER }
    enum class SettlementStatus { PAID_AT_SALE, CREDIT_SALE }
    enum class InvoiceStatus { PAID, CREDITED, PARTIAL, PARTIAL_CREDIT, UNPAID, OUTSTANDING }
    enum class SaleOrderStatus { OPEN }
    enum class PaymentStatus { PAYIN_USED, PAYIN_UNUSED, PAYIN_PARTIAL, PAYOUT_USED, PAYOUT_UNUSED, PAYOUT_PARTIAL }
    enum class PurchaseStatus { PAID, CREDITED, PARTIAL, PARTIAL_CREDIT, UNPAID }
    enum class CreditNoteRefundStatus { CREDITED_TO_PARTY, REFUNDED }

    fun creditNoteRefundStatus(kind: String, refundMode: String?): CreditNoteRefundStatus? {
        if (kind != "credit_note") return null
        return when (refundMode) {
            "credit" -> CreditNoteRefundStatus.CREDITED_TO_PARTY
            "cash", "bank", "card", "upi", "cheque" -> CreditNoteRefundStatus.REFUNDED
            else -> null
        }
    }

    fun saleOrderStatus(kind: String, status: String?): SaleOrderStatus? =
        if (kind == "sale_order" && status == "open") SaleOrderStatus.OPEN else null

    fun paymentStatus(kind: String, status: String?): PaymentStatus? = when {
        kind == "payin" && status == "used" -> PaymentStatus.PAYIN_USED
        kind == "payin" && status == "unused" -> PaymentStatus.PAYIN_UNUSED
        kind == "payin" && status == "partially_used" -> PaymentStatus.PAYIN_PARTIAL
        kind == "payout" && status == "used" -> PaymentStatus.PAYOUT_USED
        kind == "payout" && status == "unused" -> PaymentStatus.PAYOUT_UNUSED
        kind == "payout" && status == "partially_used" -> PaymentStatus.PAYOUT_PARTIAL
        else -> null
    }

    fun purchaseStatus(kind: String, status: String?, paymentMode: String? = null): PurchaseStatus? {
        if (kind != "purchase") return null
        return when (status) {
            "paid" -> PurchaseStatus.PAID
            "credited" -> PurchaseStatus.CREDITED
            "partial" -> PurchaseStatus.PARTIAL
            "partial_credit" -> PurchaseStatus.PARTIAL_CREDIT
            "unpaid" -> PurchaseStatus.UNPAID
            null -> if (paymentMode != null && paymentMode in setOf("cash", "bank", "upi", "card", "cheque", "split")) PurchaseStatus.PAID else null
            else -> null
        }
    }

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
        if (kind == "payin" || kind == "payout") {
            add(Action.OPEN_DAY_BOOK)
            return@buildList
        }
        if (kind == "purchase") {
            add(Action.OPEN_PURCHASE_REGISTER)
            return@buildList
        }
        if (kind == "sale" && !saleRef.isNullOrBlank()) {
            add(Action.PRINT_BILL)
            add(Action.SHARE_BILL)
        }
        add(Action.OPEN_SALES_REGISTER)
    }
}
