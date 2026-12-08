package com.example.pos

import com.example.pos.ui.shell.DashboardOpenSaleOrderPolicy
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
        val snapshot = DashboardOpenSaleOrderPolicy.snapshot(
            rows = listOf(
                order("sale", "open", "North Shop", "2026-12-01", 12345),
                order("purchase", "open", "Supplier", "2026-12-02", 9000),
                order("sale", "cancelled", "Old Shop", "2026-12-03", 4000),
            ),
            hasMoreValue = true,
        )

        assertEquals(true, snapshot?.hasMore)
        assertEquals(1, snapshot?.orders?.size)
        assertEquals("North Shop", snapshot?.orders?.single()?.partyName)
        assertEquals("2026-12-01", snapshot?.orders?.single()?.orderDate)
        assertEquals(12_345L, snapshot?.orders?.single()?.subtotalPaise)
    }

    @Test
    fun snapshotRejectsFractionalPaiseInsteadOfRoundingOrderValue() {
        val snapshot = DashboardOpenSaleOrderPolicy.snapshot(
            rows = listOf(order("sale", "open", "North Shop", "2026-12-01", 12.5)),
            hasMoreValue = false,
        )

        assertNull(snapshot)
    }

    @Test
    fun missingOrderRowsAreUnavailableRatherThanAnEmptyRegister() {
        assertNull(DashboardOpenSaleOrderPolicy.snapshot(rows = null, hasMoreValue = false))
    }

    private fun order(
        type: String,
        status: String,
        party: String,
        date: String,
        subtotalPaise: Number,
    ): Map<String, Any?> = mapOf(
        "order_type" to type,
        "status" to status,
        "party_name" to party,
        "order_date" to date,
        "subtotal_paise" to subtotalPaise,
    )
}
