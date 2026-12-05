package com.example.pos.ui.shell

data class DashboardExpenseCategory(val name: String, val amountPaise: Long)

object DashboardExpensePolicy {
    fun visibleCategories(categories: List<DashboardExpenseCategory>): List<DashboardExpenseCategory> =
        categories.filter { it.amountPaise != 0L }
}
