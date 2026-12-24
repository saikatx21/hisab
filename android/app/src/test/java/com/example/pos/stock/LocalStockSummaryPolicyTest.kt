package com.example.pos.stock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class LocalStockSummaryPolicyTest {
    @Test
    fun summaryAndCategoryUseCompanyFifoMilliQuantityAndPaiseValue() {
        val items = listOf(
            LocalStockSummaryPolicy.Item("a", "Tea", "Grocery", 1_250, 700, 1_500, true),
            LocalStockSummaryPolicy.Item("b", "Cup", "Kitchen", 500, 250, 0, true),
            LocalStockSummaryPolicy.Item("service", "Repair", "Service", 2_000, null, null, false),
        )
        val lots = listOf(
            LocalStockSummaryPolicy.Lot("company-a", "a", 1_000, 1_000),
            LocalStockSummaryPolicy.Lot("company-a", "a", 500, 625),
        )

        val summary = LocalStockSummaryPolicy.payload("company-a", items, lots)
        val summaryItems = summary.getValue("items") as List<*>
        assertEquals(2, summaryItems.size)
        assertEquals("1.5", (summaryItems.first() as Map<*, *>)["qty"])
        assertEquals(1_625L, (summaryItems.first() as Map<*, *>)["value_paise"])
        assertEquals("1.5", (summary.getValue("totals") as Map<*, *>)["qty"])

        val categoryReport = LocalStockSummaryPolicy.payload("company-a", items, lots, categories = true)
        val categories = categoryReport.getValue("categories") as List<*>
        assertEquals(listOf("Grocery", "Kitchen"), categories.map { (it as Map<*, *>)["category"] })
        assertEquals(1_625L, (categories.first() as Map<*, *>)["value_paise"])
        assertEquals(
            1_625L,
            (LocalStockSummaryPolicy.payload("company-a", items, lots, inventoryLedgerValuePaise = 1_625)
                .getValue("totals") as Map<*, *>)["value_paise"],
        )
    }

    @Test
    fun rejectsForeignLotsAndQuantityMismatchInsteadOfShowingFalseStock() {
        val items = listOf(LocalStockSummaryPolicy.Item("a", "Tea", "Grocery", 100, 50, 1_000, true))
        assertThrows(IllegalArgumentException::class.java) {
            LocalStockSummaryPolicy.payload(
                "company-a", items,
                listOf(LocalStockSummaryPolicy.Lot("company-b", "a", 1_000, 100)),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalStockSummaryPolicy.payload("company-a", items, emptyList())
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalStockSummaryPolicy.payload(
                "company-a", listOf(items.single().copy(stockMilli = 0)),
                listOf(LocalStockSummaryPolicy.Lot("company-a", "a", 0, 0)),
                inventoryLedgerValuePaise = 1,
            )
        }
    }
}
