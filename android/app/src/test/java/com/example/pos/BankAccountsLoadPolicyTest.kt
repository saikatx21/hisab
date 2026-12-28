package com.example.pos

import com.example.pos.ui.shell.BankAccountDisplayPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BankAccountsLoadPolicyTest {
    @Test
    fun currentAccountSnapshotCanBeApplied() {
        assertTrue(BankAccountDisplayPolicy.isCurrentScope("company-a", "session-a", "company-a", "session-a"))
    }

    @Test
    fun accountSnapshotIsRejectedAfterCompanySwitch() {
        assertFalse(BankAccountDisplayPolicy.isCurrentScope("company-a", "session-a", "company-b", "session-a"))
    }

    @Test
    fun accountSnapshotIsRejectedAfterLoginSwitch() {
        assertFalse(BankAccountDisplayPolicy.isCurrentScope("company-a", "session-a", "company-a", "session-b"))
    }

    @Test
    fun bankAdjustmentIsVisibleOnlyForActiveAccountsToAdmins() {
        assertTrue(BankAccountDisplayPolicy.canRecordAdjustment(accountActive = true, isAdmin = true))
        assertFalse(BankAccountDisplayPolicy.canRecordAdjustment(accountActive = false, isAdmin = true))
        assertFalse(BankAccountDisplayPolicy.canRecordAdjustment(accountActive = true, isAdmin = false))
    }
}
