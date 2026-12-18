package com.example.pos.ledger

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class LocalInvoiceHistoryPolicyTest {
    @Test
    fun formatsIntegerPaiseForHistoryWithoutFloatingPoint() {
        assertEquals("₹0.00", LocalInvoiceHistoryPolicy.formatAmount(0))
        assertEquals("₹123.45", LocalInvoiceHistoryPolicy.formatAmount(12_345))
        assertEquals("₹12,34,567.89", LocalInvoiceHistoryPolicy.formatAmount(123_456_789))
    }

    @Test
    fun refusesNegativeInvoiceTotals() {
        assertThrows(IllegalArgumentException::class.java) {
            LocalInvoiceHistoryPolicy.formatAmount(-1)
        }
    }
}
