package com.example.pos

import com.example.pos.ui.shell.DashboardExpenseCategory
import com.example.pos.ui.shell.DashboardExpensePolicy
import org.junit.Assert.assertEquals
import org.junit.Test

class DashboardExpensePolicyTest {
    @Test
    fun keepsCategoriesWithSavedAmountsAndHidesZeroActivity() {
        val rows = listOf(
            DashboardExpenseCategory("Rent", 125_000),
            DashboardExpenseCategory("Travel", 0),
            DashboardExpenseCategory("Refunds", -5_000),
        )

        assertEquals(
            listOf(rows[0], rows[2]),
            DashboardExpensePolicy.visibleCategories(rows),
        )
    }
}
