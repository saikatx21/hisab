package com.example.pos.ui.shell

/** Actions available from a Home transaction, based only on known server data. */
internal object HomeTransactionActionPolicy {
    enum class Action { OPEN_PARTY, PRINT_BILL, SHARE_BILL, OPEN_SALES_REGISTER, OPEN_ORDER_REGISTER, OPEN_DAY_BOOK, OPEN_PURCHASE_REGISTER, OPEN_GST_TRANSACTION_REGISTER, OPEN_EXPENSE_REGISTER, OPEN_OTHER_INCOME_REGISTER }
    enum class SettlementStatus { PAID_AT_SALE, CREDIT_SALE }
    enum class InvoiceStatus { PAID, CREDITED, PARTIAL, PARTIAL_CREDIT, UNPAID, OUTSTANDING }
    enum class OrderStatus { OPEN }
    enum class PaymentStatus { PAYIN_USED, PAYIN_UNUSED, PAYIN_PARTIAL, PAYOUT_USED, PAYOUT_UNUSED, PAYOUT_PARTIAL }
    enum class PurchaseStatus { PAID, CREDITED, PARTIAL, PARTIAL_CREDIT, UNPAID, SETTLEMENT_UNAVAILABLE }
    enum class CreditNoteRefundStatus { CREDITED_TO_PARTY, REFUNDED }
    enum class AmountLabel { BALANCE, UNUSED }
    data class AmountSummary(val label: AmountLabel, val amountPaise: Long)

    fun transactionAmountSummary(
        kind: String,
        paymentMode: String,
        outstandingPaise: Long?,
        savedInvoiceStatus: String?,
        savedPurchaseStatus: String?,
        savedPaymentStatus: String?,
    ): AmountSummary? {
        fun savedAmount(label: AmountLabel) = outstandingPaise
            ?.takeIf { it >= 0L }
            ?.let { AmountSummary(label, it) }

        return when (kind) {
            "sale" -> when (settlementStatus(kind, paymentMode)) {
                SettlementStatus.PAID_AT_SALE -> AmountSummary(AmountLabel.BALANCE, 0L)
                SettlementStatus.CREDIT_SALE -> when (invoiceStatus(outstandingPaise, savedInvoiceStatus)) {
                    InvoiceStatus.PAID, InvoiceStatus.CREDITED -> AmountSummary(AmountLabel.BALANCE, 0L)
                    InvoiceStatus.PARTIAL, InvoiceStatus.PARTIAL_CREDIT,
                    InvoiceStatus.UNPAID, InvoiceStatus.OUTSTANDING -> savedAmount(AmountLabel.BALANCE)
                    null -> null
                }
                null -> null
            }
            "purchase" -> when (purchaseStatus(kind, savedPurchaseStatus, paymentMode)) {
                PurchaseStatus.PAID, PurchaseStatus.CREDITED -> AmountSummary(AmountLabel.BALANCE, 0L)
                PurchaseStatus.PARTIAL, PurchaseStatus.PARTIAL_CREDIT, PurchaseStatus.UNPAID ->
                    savedAmount(AmountLabel.BALANCE)
                PurchaseStatus.SETTLEMENT_UNAVAILABLE -> null
                null -> null
            }
            "payin", "payout" -> when (paymentStatus(kind, savedPaymentStatus)) {
                PaymentStatus.PAYIN_USED, PaymentStatus.PAYOUT_USED -> AmountSummary(AmountLabel.UNUSED, 0L)
                PaymentStatus.PAYIN_UNUSED, PaymentStatus.PAYIN_PARTIAL,
                PaymentStatus.PAYOUT_UNUSED, PaymentStatus.PAYOUT_PARTIAL -> savedAmount(AmountLabel.UNUSED)
                null -> null
            }
            else -> null
        }
    }

    fun creditNoteRefundStatus(kind: String, refundMode: String?): CreditNoteRefundStatus? {
        if (kind != "credit_note") return null
        return when (refundMode) {
            "credit" -> CreditNoteRefundStatus.CREDITED_TO_PARTY
            "cash", "bank", "card", "upi", "cheque" -> CreditNoteRefundStatus.REFUNDED
            else -> null
        }
    }

    fun orderStatus(kind: String, status: String?): OrderStatus? =
        if ((kind == "sale_order" || kind == "purchase_order") && status == "open") OrderStatus.OPEN else null

    fun matchesFilter(kind: String, filter: Int): Boolean = when (filter) {
        0 -> true
        1 -> kind == "sale" || kind == "sale_order"
        2 -> kind == "credit_note"
        3 -> kind == "debit_note"
        else -> false
    }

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
            null -> when {
                paymentMode == "credit" -> PurchaseStatus.SETTLEMENT_UNAVAILABLE
                paymentMode != null && paymentMode in setOf("cash", "bank", "upi", "card", "cheque", "split") -> PurchaseStatus.PAID
                else -> null
            }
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
        if (kind == "sale_order" || kind == "purchase_order") {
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
        if (kind == "debit_note") {
            add(Action.OPEN_GST_TRANSACTION_REGISTER)
            return@buildList
        }
        if (kind == "expense") {
            add(Action.OPEN_EXPENSE_REGISTER)
            return@buildList
        }
        if (kind == "other_income") {
            add(Action.OPEN_OTHER_INCOME_REGISTER)
            return@buildList
        }
        if (kind == "sale" && !saleRef.isNullOrBlank()) {
            add(Action.PRINT_BILL)
            add(Action.SHARE_BILL)
        }
        add(Action.OPEN_SALES_REGISTER)
    }
}
