package com.example.pos

import com.example.pos.stock.ItemStockReportPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class ItemStockReportPolicyTest {
    @Test fun `filters stock movement history and replaces company totals`() {
        val movements = listOf(mapOf("qty_delta" to 2.5, "value_delta_paise" to 400))
        val report = mapOf<String, Any?>(
            "totals" to mapOf("qty" to 100, "value_paise" to 90000, "closing_qty" to 100),
            "items" to listOf(
                mapOf("id" to "item-a", "name" to "Tea", "qty" to 2.5, "value_paise" to 400,
                    "closing_qty" to 2.5, "closing_value_paise" to 400, "movements" to movements),
                mapOf("id" to "item-b", "name" to "Coffee", "qty" to 97.5, "value_paise" to 89600),
            ),
        )
        val selected = ItemStockReportPolicy.forItem(report, "item-a")!!
        val row = (selected["items"] as List<*>).single() as Map<*, *>
        assertEquals("Tea", row["name"])
        assertSame(movements, row["movements"])
        assertEquals(400, (selected["totals"] as Map<*, *>)["value_paise"])
        assertEquals(2.5, (selected["totals"] as Map<*, *>)["closing_qty"])
    }

    @Test fun `unknown item becomes an empty report and blank id is rejected`() {
        val report = ItemStockReportPolicy.forItem(
            mapOf("items" to listOf(mapOf("id" to "other")), "totals" to mapOf("value_paise" to 700)),
            "missing",
        )!!
        assertEquals(emptyList<Any>(), report["items"])
        assertEquals(0, (report["totals"] as Map<*, *>)["value_paise"])
        assertNull(ItemStockReportPolicy.forItem(mapOf("items" to emptyList<Any>()), " "))
    }
}
