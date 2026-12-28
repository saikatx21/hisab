package com.example.pos

import com.example.pos.party.PartyDetailsPolicy
import org.junit.Assert.assertEquals
import org.junit.Test

class PartyDetailsPolicyTest {

    @Test fun partySubtitleIncludesTypeAndAvailableContactFields() {
        assertEquals(
            "Customer · GSTIN: 27AAPFU0939F1ZV · 9999999999",
            PartyDetailsPolicy.subtitle("customer", "27AAPFU0939F1ZV", "9999999999"),
        )
        assertEquals("Supplier", PartyDetailsPolicy.subtitle("supplier", null, null))
    }

    @Test fun agingSummaryUsesServerBucketsAndSharedMoneyFormatter() {
        assertEquals(
            "0–30: ₹ 10.00 · 31–60: ₹ 0.00 · 61–90: ₹ 2.50 · 90+: ₹ 100.00",
            PartyDetailsPolicy.agingSummary(mapOf("0_30" to 1000L, "61_90" to 250L, "90_plus" to 10000L)),
        )
    }

    @Test fun customerQuickActionsStayCustomerScopedAndIncludeCashAndCreditSale() {
        assertEquals(
            listOf(
                PartyDetailsPolicy.TransactionAction.PAY_IN,
                PartyDetailsPolicy.TransactionAction.CASH_SALE,
                PartyDetailsPolicy.TransactionAction.CREDIT_SALE,
                PartyDetailsPolicy.TransactionAction.SALE_ORDER,
                PartyDetailsPolicy.TransactionAction.SALE_ASSET,
                PartyDetailsPolicy.TransactionAction.PARTY_TRANSFER,
                PartyDetailsPolicy.TransactionAction.EXPENSE,
            ),
            PartyDetailsPolicy.transactionActions("customer"),
        )
    }

    @Test fun supplierQuickActionsIncludePurchaseOrderAndAsset() {
        assertEquals(
            listOf(
                PartyDetailsPolicy.TransactionAction.PAY_OUT,
                PartyDetailsPolicy.TransactionAction.PURCHASE,
                PartyDetailsPolicy.TransactionAction.PURCHASE_ORDER,
                PartyDetailsPolicy.TransactionAction.PURCHASE_ASSET,
                PartyDetailsPolicy.TransactionAction.PARTY_TRANSFER,
                PartyDetailsPolicy.TransactionAction.EXPENSE,
            ),
            PartyDetailsPolicy.transactionActions("supplier"),
        )
    }
}
