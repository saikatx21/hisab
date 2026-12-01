package com.example.pos

import com.example.pos.item.ItemActivityReportPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ItemActivityReportPolicyTest {
    @Test fun `filters by Hisab ID and replaces global totals with selected item totals`() {
        val report = mapOf<String, Any?>(
            "period" to mapOf("from" to "2026-04-01", "to" to "2026-04-30"),
            "totals" to mapOf("net_sales_paise" to 9900),
            "items" to listOf(
                mapOf("product_id" to "id-a", "name" to "Tea", "sale_qty" to 1.25, "net_sales_paise" to 2500),
                mapOf("product_id" to "id-b", "name" to "Coffee", "sale_qty" to 4, "net_sales_paise" to 7400),
            ),
        )
        val selected = ItemActivityReportPolicy.forItem(report, "id-a")
        assertNotNull(selected)
        assertEquals("2026-04-01", (selected!!["period"] as Map<*, *>)["from"])
        assertEquals("Tea", ((selected["items"] as List<*>).single() as Map<*, *>)["name"])
        assertEquals(2500, ((selected["totals"] as Map<*, *>)["net_sales_paise"]))
        assertEquals(0, ((selected["totals"] as Map<*, *>)["purchase_qty"]))
        assertEquals(1, selected["count"])
    }

    @Test fun `unknown item becomes a valid empty report without global metrics`() {
        val selected = ItemActivityReportPolicy.forItem(
            mapOf("items" to listOf(mapOf("product_id" to "other")), "totals" to mapOf("net_sales_paise" to 500)),
            "missing",
        )!!
        assertEquals(emptyList<Any>(), selected["items"])
        assertEquals(0, selected["count"])
        assertEquals(0, (selected["totals"] as Map<*, *>)["net_sales_paise"])
    }

    @Test fun `missing rows or item identifier fail closed`() {
        assertNull(ItemActivityReportPolicy.forItem(emptyMap(), "id-a"))
        assertNull(ItemActivityReportPolicy.forItem(mapOf("items" to emptyList<Any>()), " "))
    }
}
