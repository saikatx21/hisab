package com.example.pos

import com.example.pos.ui.shell.HomeTransactionActionPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeTransactionActionPolicyTest {

    @Test
    fun transactionFiltersExposeSalesCreditNotesAndSupplierReturns() {
        assertTrue(HomeTransactionActionPolicy.matchesFilter("sale", 0))
        assertTrue(HomeTransactionActionPolicy.matchesFilter("debit_note", 0))
        assertTrue(HomeTransactionActionPolicy.matchesFilter("sale_order", 1))
        assertFalse(HomeTransactionActionPolicy.matchesFilter("debit_note", 1))
        assertTrue(HomeTransactionActionPolicy.matchesFilter("credit_note", 2))
        assertTrue(HomeTransactionActionPolicy.matchesFilter("debit_note", 3))
        assertFalse(HomeTransactionActionPolicy.matchesFilter("credit_note", 3))
        assertFalse(HomeTransactionActionPolicy.matchesFilter("debit_note", 4))
    }
    @Test
    fun settlementStatusUsesOnlySavedSalePaymentMode() {
        listOf("cash", "bank", "upi", "card", "cheque", "split").forEach { mode ->
            assertEquals(HomeTransactionActionPolicy.SettlementStatus.PAID_AT_SALE, HomeTransactionActionPolicy.settlementStatus("sale", mode))
        }
        assertEquals(HomeTransactionActionPolicy.SettlementStatus.CREDIT_SALE, HomeTransactionActionPolicy.settlementStatus("sale", "credit"))
        assertEquals(null, HomeTransactionActionPolicy.settlementStatus("sale", ""))
        assertEquals(null, HomeTransactionActionPolicy.settlementStatus("credit_note", "cash"))
    }

    @Test
    fun creditNoteCardStatusUsesOnlyItsSavedRefundMode() {
        assertEquals(
            HomeTransactionActionPolicy.CreditNoteRefundStatus.CREDITED_TO_PARTY,
            HomeTransactionActionPolicy.creditNoteRefundStatus("credit_note", "credit"),
        )
        listOf("cash", "bank", "card", "upi", "cheque").forEach { mode ->
            assertEquals(
                HomeTransactionActionPolicy.CreditNoteRefundStatus.REFUNDED,
                HomeTransactionActionPolicy.creditNoteRefundStatus("credit_note", mode),
            )
        }
        assertEquals(null, HomeTransactionActionPolicy.creditNoteRefundStatus("sale", "cash"))
        assertEquals(null, HomeTransactionActionPolicy.creditNoteRefundStatus("credit_note", "unknown"))
        assertEquals(null, HomeTransactionActionPolicy.creditNoteRefundStatus("credit_note", null))
    }

    @Test
    fun invoiceStatusRequiresAValidServerBalance() {
        assertEquals(HomeTransactionActionPolicy.InvoiceStatus.PAID, HomeTransactionActionPolicy.invoiceStatus(0L, "paid"))
        assertEquals(HomeTransactionActionPolicy.InvoiceStatus.CREDITED, HomeTransactionActionPolicy.invoiceStatus(0L, "credited"))
        assertEquals(HomeTransactionActionPolicy.InvoiceStatus.PARTIAL, HomeTransactionActionPolicy.invoiceStatus(10L, "partial"))
        assertEquals(HomeTransactionActionPolicy.InvoiceStatus.PARTIAL_CREDIT, HomeTransactionActionPolicy.invoiceStatus(10L, "partial_credit"))
        assertEquals(HomeTransactionActionPolicy.InvoiceStatus.UNPAID, HomeTransactionActionPolicy.invoiceStatus(10L, "unpaid"))
        assertEquals(HomeTransactionActionPolicy.InvoiceStatus.OUTSTANDING, HomeTransactionActionPolicy.invoiceStatus(1L))
        assertEquals(null, HomeTransactionActionPolicy.invoiceStatus(null))
        assertEquals(null, HomeTransactionActionPolicy.invoiceStatus(-1L))
    }

    @Test
    fun syncedSaleProvidesBillActionsAndPartyNavigation() {
        assertEquals(
            listOf(
                HomeTransactionActionPolicy.Action.OPEN_PARTY,
                HomeTransactionActionPolicy.Action.PRINT_BILL,
                HomeTransactionActionPolicy.Action.SHARE_BILL,
                HomeTransactionActionPolicy.Action.OPEN_SALES_REGISTER,
            ),
            HomeTransactionActionPolicy.actions("sale", "sale-1", hasParty = true),
        )
    }

    @Test
    fun creditNoteDoesNotOfferSaleBillActions() {
        assertEquals(
            listOf(
                HomeTransactionActionPolicy.Action.OPEN_PARTY,
                HomeTransactionActionPolicy.Action.OPEN_SALES_REGISTER,
            ),
            HomeTransactionActionPolicy.actions("credit_note", "sale-1", hasParty = true),
        )
    }

    @Test
    fun supplierDebitNoteOpensItsSourceRegisterWithoutInventingPartyNavigation() {
        assertEquals(
            listOf(HomeTransactionActionPolicy.Action.OPEN_GST_TRANSACTION_REGISTER),
            HomeTransactionActionPolicy.actions("debit_note", null, hasParty = false),
        )
        assertEquals(
            listOf(
                HomeTransactionActionPolicy.Action.OPEN_PARTY,
                HomeTransactionActionPolicy.Action.OPEN_GST_TRANSACTION_REGISTER,
            ),
            HomeTransactionActionPolicy.actions("debit_note", null, hasParty = true),
        )
    }

    @Test
    fun unsyncedSaleDoesNotOfferBillActions() {
        assertEquals(
            listOf(HomeTransactionActionPolicy.Action.OPEN_SALES_REGISTER),
            HomeTransactionActionPolicy.actions("sale", null, hasParty = false),
        )
    }

    @Test
    fun openSaleOrderHasItsOwnStatusAndReportAction() {
        assertEquals(HomeTransactionActionPolicy.OrderStatus.OPEN, HomeTransactionActionPolicy.orderStatus("sale_order", "open"))
        assertEquals(null, HomeTransactionActionPolicy.orderStatus("sale_order", "cancelled"))
        assertEquals(null, HomeTransactionActionPolicy.orderStatus("sale", "open"))
        assertEquals(
            listOf(HomeTransactionActionPolicy.Action.OPEN_PARTY, HomeTransactionActionPolicy.Action.OPEN_ORDER_REGISTER),
            HomeTransactionActionPolicy.actions("sale_order", null, hasParty = true),
        )
    }

    @Test
    fun openPurchaseOrderHasItsOwnStatusAndOrderReportAction() {
        assertEquals(HomeTransactionActionPolicy.OrderStatus.OPEN, HomeTransactionActionPolicy.orderStatus("purchase_order", "open"))
        assertEquals(null, HomeTransactionActionPolicy.orderStatus("purchase_order", "cancelled"))
        assertEquals(null, HomeTransactionActionPolicy.orderStatus("purchase", "open"))
        assertEquals(
            listOf(HomeTransactionActionPolicy.Action.OPEN_PARTY, HomeTransactionActionPolicy.Action.OPEN_ORDER_REGISTER),
            HomeTransactionActionPolicy.actions("purchase_order", null, hasParty = true),
        )
    }

    @Test
    fun payinAndPayoutStatusesReflectSavedFifoAllocation() {
        assertEquals(HomeTransactionActionPolicy.PaymentStatus.PAYOUT_USED, HomeTransactionActionPolicy.paymentStatus("payout", "used"))
        assertEquals(HomeTransactionActionPolicy.PaymentStatus.PAYIN_USED, HomeTransactionActionPolicy.paymentStatus("payin", "used"))
        assertEquals(HomeTransactionActionPolicy.PaymentStatus.PAYIN_UNUSED, HomeTransactionActionPolicy.paymentStatus("payin", "unused"))
        assertEquals(HomeTransactionActionPolicy.PaymentStatus.PAYIN_PARTIAL, HomeTransactionActionPolicy.paymentStatus("payin", "partially_used"))
        assertEquals(HomeTransactionActionPolicy.PaymentStatus.PAYOUT_UNUSED, HomeTransactionActionPolicy.paymentStatus("payout", "unused"))
        assertEquals(HomeTransactionActionPolicy.PaymentStatus.PAYOUT_PARTIAL, HomeTransactionActionPolicy.paymentStatus("payout", "partially_used"))
        assertEquals(null, HomeTransactionActionPolicy.paymentStatus("sale", "used"))
        assertEquals(
            listOf(HomeTransactionActionPolicy.Action.OPEN_PARTY, HomeTransactionActionPolicy.Action.OPEN_DAY_BOOK),
            HomeTransactionActionPolicy.actions("payin", null, hasParty = true),
        )
    }

    @Test
    fun purchaseSettlementStatusComesFromServerAndOpensPurchaseRegister() {
        assertEquals(HomeTransactionActionPolicy.PurchaseStatus.PAID, HomeTransactionActionPolicy.purchaseStatus("purchase", "paid"))
        assertEquals(HomeTransactionActionPolicy.PurchaseStatus.CREDITED, HomeTransactionActionPolicy.purchaseStatus("purchase", "credited"))
        assertEquals(HomeTransactionActionPolicy.PurchaseStatus.PARTIAL, HomeTransactionActionPolicy.purchaseStatus("purchase", "partial"))
        assertEquals(HomeTransactionActionPolicy.PurchaseStatus.PARTIAL_CREDIT, HomeTransactionActionPolicy.purchaseStatus("purchase", "partial_credit"))
        assertEquals(HomeTransactionActionPolicy.PurchaseStatus.UNPAID, HomeTransactionActionPolicy.purchaseStatus("purchase", "unpaid"))
        assertEquals(null, HomeTransactionActionPolicy.purchaseStatus("purchase", "unknown"))
        assertEquals(HomeTransactionActionPolicy.PurchaseStatus.PAID, HomeTransactionActionPolicy.purchaseStatus("purchase", null, "cash"))
        assertEquals(null, HomeTransactionActionPolicy.purchaseStatus("purchase", null))
        assertEquals(
            HomeTransactionActionPolicy.PurchaseStatus.SETTLEMENT_UNAVAILABLE,
            HomeTransactionActionPolicy.purchaseStatus("purchase", null, "credit"),
        )
        assertEquals(null, HomeTransactionActionPolicy.purchaseStatus("sale", "paid"))
        assertEquals(
            listOf(HomeTransactionActionPolicy.Action.OPEN_PURCHASE_REGISTER),
            HomeTransactionActionPolicy.actions("purchase", null, hasParty = false),
        )
    }

    @Test
    fun expenseCardOpensItsSavedTransactionRegister() {
        assertEquals(
            listOf(HomeTransactionActionPolicy.Action.OPEN_EXPENSE_REGISTER),
            HomeTransactionActionPolicy.actions("expense", null, hasParty = false),
        )
    }

    @Test
    fun otherIncomeCardOpensItsSavedTransactionRegister() {
        assertEquals(
            listOf(HomeTransactionActionPolicy.Action.OPEN_OTHER_INCOME_REGISTER),
            HomeTransactionActionPolicy.actions("other_income", null, hasParty = false),
        )
    }

    @Test
    fun transactionAmountSummaryShowsOnlyKnownBalancesAndUnusedAmounts() {
        val paidCashSale = HomeTransactionActionPolicy.transactionAmountSummary(
            kind = "sale", paymentMode = "cash", outstandingPaise = null,
            savedInvoiceStatus = null, savedPurchaseStatus = null, savedPaymentStatus = null,
        )
        assertEquals(HomeTransactionActionPolicy.AmountLabel.BALANCE, paidCashSale?.label)
        assertEquals(0L, paidCashSale?.amountPaise)

        val creditSale = HomeTransactionActionPolicy.transactionAmountSummary(
            kind = "sale", paymentMode = "credit", outstandingPaise = 1250L,
            savedInvoiceStatus = "unpaid", savedPurchaseStatus = null, savedPaymentStatus = null,
        )
        assertEquals(HomeTransactionActionPolicy.AmountLabel.BALANCE, creditSale?.label)
        assertEquals(1250L, creditSale?.amountPaise)
        assertEquals(null, HomeTransactionActionPolicy.transactionAmountSummary(
            kind = "sale", paymentMode = "credit", outstandingPaise = null,
            savedInvoiceStatus = "unpaid", savedPurchaseStatus = null, savedPaymentStatus = null,
        ))

        val paidPurchase = HomeTransactionActionPolicy.transactionAmountSummary(
            kind = "purchase", paymentMode = "credit", outstandingPaise = null,
            savedInvoiceStatus = null, savedPurchaseStatus = "paid", savedPaymentStatus = null,
        )
        assertEquals(HomeTransactionActionPolicy.AmountLabel.BALANCE, paidPurchase?.label)
        assertEquals(0L, paidPurchase?.amountPaise)
        assertEquals(null, HomeTransactionActionPolicy.transactionAmountSummary(
            kind = "purchase", paymentMode = "credit", outstandingPaise = null,
            savedInvoiceStatus = null, savedPurchaseStatus = "unpaid", savedPaymentStatus = null,
        ))
        assertEquals(null, HomeTransactionActionPolicy.transactionAmountSummary(
            kind = "purchase", paymentMode = "credit", outstandingPaise = 900L,
            savedInvoiceStatus = null, savedPurchaseStatus = null, savedPaymentStatus = null,
        ))

        val unusedPayin = HomeTransactionActionPolicy.transactionAmountSummary(
            kind = "payin", paymentMode = "cash", outstandingPaise = 450L,
            savedInvoiceStatus = null, savedPurchaseStatus = null, savedPaymentStatus = "unused",
        )
        assertEquals(HomeTransactionActionPolicy.AmountLabel.UNUSED, unusedPayin?.label)
        assertEquals(450L, unusedPayin?.amountPaise)
        val usedPayout = HomeTransactionActionPolicy.transactionAmountSummary(
            kind = "payout", paymentMode = "cash", outstandingPaise = null,
            savedInvoiceStatus = null, savedPurchaseStatus = null, savedPaymentStatus = "used",
        )
        assertEquals(0L, usedPayout?.amountPaise)

        listOf("sale_order", "credit_note").forEach { kind ->
            assertEquals(null, HomeTransactionActionPolicy.transactionAmountSummary(
                kind = kind, paymentMode = "credit", outstandingPaise = 500L,
                savedInvoiceStatus = "unpaid", savedPurchaseStatus = "unpaid", savedPaymentStatus = "unused",
            ))
        }
    }
}
