package com.example.pos.ledger

import com.example.pos.data.LocalVoucherCounterEntity
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalVoucherCounterReadinessPolicyTest {
    @Test
    fun onlyCurrentCompanySeriesAndYearCounterSatisfiesBootstrap() {
        val counters = listOf(
            LocalVoucherCounterEntity("company-a", "25-26", "INV", 12),
            LocalVoucherCounterEntity("company-a", "26-27", "INV", 1),
            LocalVoucherCounterEntity("company-a", "26-27", "CRN", 3),
            LocalVoucherCounterEntity("company-b", "26-27", "INV", 7),
            LocalVoucherCounterEntity("company-a", "26-27", "BAD", 0),
            LocalVoucherCounterEntity("company-a", "26-27", "HUGE", 9_007_199_254_740_992L),
        )

        assertTrue(LocalVoucherCounterReadinessPolicy.hasCurrentCounter("company-a", counters, "26-27", "INV"))
        assertFalse(LocalVoucherCounterReadinessPolicy.hasCurrentCounter("company-a", counters, "27-28", "INV"))
        assertFalse(LocalVoucherCounterReadinessPolicy.hasCurrentCounter("company-a", counters, "26-27", "GST"))
        assertFalse(LocalVoucherCounterReadinessPolicy.hasCurrentCounter("company-c", counters, "26-27", "INV"))
        assertFalse(LocalVoucherCounterReadinessPolicy.hasCurrentCounter("company-a", counters, "26-27", "HUGE"))
        assertFalse(LocalVoucherCounterReadinessPolicy.hasCurrentCounter("", counters, "26-27", "INV"))
        assertFalse(LocalVoucherCounterReadinessPolicy.hasCurrentCounter("company-a", emptyList(), "26-27", "INV"))
    }
}
