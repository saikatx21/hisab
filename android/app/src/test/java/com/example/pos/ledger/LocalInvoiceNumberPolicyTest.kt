package com.example.pos.ledger

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.LocalDate

class LocalInvoiceNumberPolicyTest {
    @Test fun fiscalYearUsesConfiguredBoundaryLikeWorker() {
        assertEquals("26-27", LocalInvoiceNumberPolicy.financialYear(LocalDate.parse("2027-06-30"), "07-01"))
        assertEquals("27-28", LocalInvoiceNumberPolicy.financialYear(LocalDate.parse("2027-07-01"), "07-01"))
        assertEquals("26-27", LocalInvoiceNumberPolicy.financialYear(LocalDate.parse("2027-03-31"), "04-01"))
        assertEquals("27-28", LocalInvoiceNumberPolicy.financialYear(LocalDate.parse("2027-04-01"), "04-01"))
    }

    @Test fun fiscalYearRejectsMalformedBoundary() {
        assertThrows(IllegalArgumentException::class.java) {
            LocalInvoiceNumberPolicy.financialYear(LocalDate.parse("2027-04-01"), "2027-04-01")
        }
    }

    @Test fun matchesWorkerNumberShapeAndPadsSequence() {
        assertEquals("A/26-27/0001", LocalInvoiceNumberPolicy.format("A", "26-27", 1))
        assertEquals("SALE1/26-27/10432", LocalInvoiceNumberPolicy.format("SALE1", "26-27", 10_432))
    }

    @Test fun rejectsInvalidSeriesYearAndSequence() {
        assertThrows(IllegalArgumentException::class.java) { LocalInvoiceNumberPolicy.format("", "26-27", 1) }
        assertThrows(IllegalArgumentException::class.java) { LocalInvoiceNumberPolicy.format("A", "2026-27", 1) }
        assertThrows(IllegalArgumentException::class.java) { LocalInvoiceNumberPolicy.format("A", "26-27", 0) }
        assertThrows(IllegalArgumentException::class.java) { LocalInvoiceNumberPolicy.format("A", "26-27", Long.MAX_VALUE) }
    }
}
