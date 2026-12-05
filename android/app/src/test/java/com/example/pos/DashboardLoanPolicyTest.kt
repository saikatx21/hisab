package com.example.pos

import com.example.pos.ui.shell.DashboardLoanAccount
import com.example.pos.ui.shell.DashboardLoanPolicy
import org.junit.Assert.assertEquals
import org.junit.Test

class DashboardLoanPolicyTest {
    @Test
    fun onlyActiveLoanAccountsAppearInDashboardList() {
        val accounts = listOf(
            DashboardLoanAccount("Bank A", 250_000, true),
            DashboardLoanAccount("Closed Lender", 0, false),
        )

        assertEquals(listOf(accounts.first()), DashboardLoanPolicy.visibleAccounts(accounts))
    }
}
