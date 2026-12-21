package com.example.pos

import com.example.pos.ui.shell.AddTransactionMenuPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AddTransactionMenuPolicyTest {
    @Test
    fun menuContainsEveryRequestedActionInItsSection() {
        val entries = AddTransactionMenuPolicy.entries(isAdmin = true)

        assertEquals(17, entries.size)
        assertEquals(8, entries.count { it.group == AddTransactionMenuPolicy.Group.SALE })
        assertEquals(5, entries.count { it.group == AddTransactionMenuPolicy.Group.PURCHASE })
        assertEquals(4, entries.count { it.group == AddTransactionMenuPolicy.Group.OTHER })
        assertEquals(entries.size, entries.map { it.action }.distinct().size)
    }

    @Test
    fun unavailableFlowsAreNeverPresentedAsWorkingAndAdminFlowsAreGated() {
        val admin = AddTransactionMenuPolicy.entries(isAdmin = true).associateBy { it.action }
        val staff = AddTransactionMenuPolicy.entries(isAdmin = false).associateBy { it.action }

        assertTrue(admin.getValue(AddTransactionMenuPolicy.Action.SALE_INVOICE).available)
        assertTrue(admin.getValue(AddTransactionMenuPolicy.Action.PURCHASE_ORDER).available)
        assertTrue(admin.getValue(AddTransactionMenuPolicy.Action.PURCHASE_ASSET).available)
        assertFalse(admin.getValue(AddTransactionMenuPolicy.Action.PURCHASE).available)
        assertTrue(admin.getValue(AddTransactionMenuPolicy.Action.JOURNAL).available)
        assertTrue(admin.getValue(AddTransactionMenuPolicy.Action.PARTY_TRANSFER).available)
        assertFalse(staff.getValue(AddTransactionMenuPolicy.Action.PAY_IN).available)
        assertFalse(staff.getValue(AddTransactionMenuPolicy.Action.EXPENSE).available)
    }
}
