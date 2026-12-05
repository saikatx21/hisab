package com.example.pos

import com.example.pos.ui.shell.StockQuickAction
import org.junit.Assert.assertEquals
import org.junit.Test

class StockQuickActionPolicyTest {
    @Test
    fun exposesItemAndStockActionsWithoutLegacyBulkAdd() {
        assertEquals(
            listOf(
                "CREATE_ITEM", "SEARCH_ITEMS", "ADJUST_STOCK", "IMPORT_ITEMS", "RECONCILE_STOCK",
                "SCAN_ITEM", "STOCK_REPORTS", "ITEM_ACTIVITY_REPORT", "LOW_STOCK_REPORT", "EXPORT_ITEMS",
            ),
            StockQuickAction.entries.map { it.name },
        )
    }
}
