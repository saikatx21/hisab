package com.example.pos.ui.shell

data class DashboardLoanAccount(val lenderName: String, val outstandingPaise: Long, val isActive: Boolean)

object DashboardLoanPolicy {
    fun visibleAccounts(accounts: List<DashboardLoanAccount>): List<DashboardLoanAccount> =
        accounts.filter(DashboardLoanAccount::isActive)
}
