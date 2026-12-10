package com.example.pos

import com.example.pos.ui.shell.HomeTransactionActionPolicy
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeTransactionActionPolicyTest {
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
    fun unsyncedSaleDoesNotOfferBillActions() {
        assertEquals(
            listOf(HomeTransactionActionPolicy.Action.OPEN_SALES_REGISTER),
            HomeTransactionActionPolicy.actions("sale", null, hasParty = false),
        )
    }

    @Test
    fun openSaleOrderHasItsOwnStatusAndReportAction() {
        assertEquals(HomeTransactionActionPolicy.SaleOrderStatus.OPEN, HomeTransactionActionPolicy.saleOrderStatus("sale_order", "open"))
        assertEquals(null, HomeTransactionActionPolicy.saleOrderStatus("sale_order", "cancelled"))
        assertEquals(null, HomeTransactionActionPolicy.saleOrderStatus("sale", "open"))
        assertEquals(
            listOf(HomeTransactionActionPolicy.Action.OPEN_PARTY, HomeTransactionActionPolicy.Action.OPEN_ORDER_REGISTER),
            HomeTransactionActionPolicy.actions("sale_order", null, hasParty = true),
        )
    }
}
