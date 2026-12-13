package com.example.pos.ui.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AddTransactionMenuPolicyTest {
    @Test
    fun menuContainsTheRequestedActionsInTheirAccountingGroups() {
        val entries = AddTransactionMenuPolicy.entries(isAdmin = true)

        assertEquals(17, entries.size)
        assertEquals(
            listOf(
                AddTransactionMenuPolicy.Action.PAY_IN,
                AddTransactionMenuPolicy.Action.SALE_RETURN,
                AddTransactionMenuPolicy.Action.DELIVERY_CHALLAN,
                AddTransactionMenuPolicy.Action.ESTIMATE,
                AddTransactionMenuPolicy.Action.PROFORMA_INVOICE,
                AddTransactionMenuPolicy.Action.SALE_ORDER,
                AddTransactionMenuPolicy.Action.SALE_INVOICE,
                AddTransactionMenuPolicy.Action.SALE_ASSET,
                AddTransactionMenuPolicy.Action.PURCHASE,
                AddTransactionMenuPolicy.Action.PAY_OUT,
                AddTransactionMenuPolicy.Action.PURCHASE_RETURN,
                AddTransactionMenuPolicy.Action.PURCHASE_ORDER,
                AddTransactionMenuPolicy.Action.PURCHASE_ASSET,
                AddTransactionMenuPolicy.Action.JOURNAL,
                AddTransactionMenuPolicy.Action.EXPENSE,
                AddTransactionMenuPolicy.Action.OTHER_INCOME,
                AddTransactionMenuPolicy.Action.PARTY_TRANSFER,
            ),
            entries.map { it.action },
        )
        assertTrue(entries.filter { it.action in setOf(
            AddTransactionMenuPolicy.Action.PAY_IN,
            AddTransactionMenuPolicy.Action.SALE_RETURN,
            AddTransactionMenuPolicy.Action.DELIVERY_CHALLAN,
            AddTransactionMenuPolicy.Action.ESTIMATE,
            AddTransactionMenuPolicy.Action.PROFORMA_INVOICE,
            AddTransactionMenuPolicy.Action.SALE_ORDER,
            AddTransactionMenuPolicy.Action.SALE_INVOICE,
            AddTransactionMenuPolicy.Action.SALE_ASSET,
        ) }.all { it.group == AddTransactionMenuPolicy.Group.SALE })
    }

    @Test
    fun onlyImplementedAdminFlowsAreEnabledAndInvoiceRemainsAvailableToTill() {
        val adminEntries = AddTransactionMenuPolicy.entries(isAdmin = true).associateBy { it.action }
        assertTrue(adminEntries.getValue(AddTransactionMenuPolicy.Action.SALE_INVOICE).available)
        assertTrue(adminEntries.getValue(AddTransactionMenuPolicy.Action.PURCHASE).available)
        assertTrue(adminEntries.getValue(AddTransactionMenuPolicy.Action.PURCHASE_RETURN).available)
        assertFalse(adminEntries.getValue(AddTransactionMenuPolicy.Action.JOURNAL).available)

        val tillEntries = AddTransactionMenuPolicy.entries(isAdmin = false).associateBy { it.action }
        assertTrue(tillEntries.getValue(AddTransactionMenuPolicy.Action.SALE_INVOICE).available)
        assertFalse(tillEntries.getValue(AddTransactionMenuPolicy.Action.PURCHASE).available)
    }
}
