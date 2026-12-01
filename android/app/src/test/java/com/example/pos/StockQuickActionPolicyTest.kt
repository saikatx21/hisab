package com.example.pos

import com.example.pos.ui.shell.StockQuickAction
import org.junit.Assert.assertEquals
import org.junit.Test

class StockQuickActionPolicyTest {
    @Test
    fun exposesEveryItemAndStockActionFromOneTouchMenu() {
        assertEquals(
            listOf("CREATE_ITEM", "ADJUST_STOCK", "IMPORT_ITEMS", "RECONCILE_STOCK", "ADD_STOCK", "SCAN_ITEM", "STOCK_REPORTS", "EXPORT_ITEMS"),
            StockQuickAction.entries.map { it.name },
        )
    }
}
