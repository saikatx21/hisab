package com.example.pos

import com.example.pos.ui.shell.DashboardSalesTrendPolicy
import com.example.pos.ui.shell.SalesTrendChange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DashboardSalesTrendPolicyTest {
    @Test
    fun percentageChangeUsesExactPaiseAndOneDecimalRounding() {
        val up = DashboardSalesTrendPolicy.change(1_100, 1_000)
        assertEquals(SalesTrendChange.Direction.UP, up?.direction)
        assertEquals("10.0", up?.percentage?.toPlainString())

        val down = DashboardSalesTrendPolicy.change(899, 1_000)
        assertEquals(SalesTrendChange.Direction.DOWN, down?.direction)
        assertEquals("-10.1", down?.percentage?.toPlainString())
    }

    @Test
    fun noPercentageIsShownWithoutPositivePriorSales() {
        assertNull(DashboardSalesTrendPolicy.change(100, 0))
        assertNull(DashboardSalesTrendPolicy.change(null, 100))
    }
}
