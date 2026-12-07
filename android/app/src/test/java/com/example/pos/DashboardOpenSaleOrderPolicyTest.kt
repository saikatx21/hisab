package com.example.pos

import com.example.pos.ui.shell.DashboardOpenSaleOrderPolicy
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DashboardOpenSaleOrderPolicyTest {
    @Test
    fun reportPathRequestsOnlyCompanyScopedOpenSaleOrdersWithSmallPage() {
        assertEquals(
            "/reports/order-transactions?type=sale&status=open&limit=5&offset=0",
            DashboardOpenSaleOrderPolicy.REPORT_PATH,
        )
    }

    @Test
    fun snapshotShowsOnlyOpenSaleOrdersAndKeepsPaiseExact() {
        val snapshot = DashboardOpenSaleOrderPolicy.snapshot(JSONObject("""
            {"orders":[
              {"order_type":"sale","status":"open","party_name":"North Shop","order_date":"2026-12-01","subtotal_paise":12345},
              {"order_type":"purchase","status":"open","party_name":"Supplier","order_date":"2026-12-02","subtotal_paise":9000},
              {"order_type":"sale","status":"cancelled","party_name":"Old Shop","order_date":"2026-12-03","subtotal_paise":4000}
            ],"has_more":true}
        """.trimIndent()))

        assertEquals(true, snapshot?.hasMore)
        assertEquals(1, snapshot?.orders?.size)
        assertEquals("North Shop", snapshot?.orders?.single()?.partyName)
        assertEquals("2026-12-01", snapshot?.orders?.single()?.orderDate)
        assertEquals(12_345L, snapshot?.orders?.single()?.subtotalPaise)
    }

    @Test
    fun snapshotRejectsFractionalPaiseInsteadOfRoundingOrderValue() {
        val snapshot = DashboardOpenSaleOrderPolicy.snapshot(JSONObject("""
            {"orders":[{"order_type":"sale","status":"open","party_name":"North Shop","order_date":"2026-12-01","subtotal_paise":12.5}],"has_more":false}
        """.trimIndent()))

        assertNull(snapshot)
    }

    @Test
    fun missingOrderRowsAreUnavailableRatherThanAnEmptyRegister() {
        assertNull(DashboardOpenSaleOrderPolicy.snapshot(JSONObject("{}")))
    }
}
