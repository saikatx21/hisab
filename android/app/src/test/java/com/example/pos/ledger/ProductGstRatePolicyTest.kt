package com.example.pos.ledger

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class ProductGstRatePolicyTest {
    private fun rate(from: String, bps: Int, company: String = "company-a", product: String = "tea") =
        ProductGstRatePolicy.Rate(company, product, LocalDate.parse(from), bps)

    @Test fun selectsLatestEffectiveRateAndKeepsCompanyScope() {
        val rates = listOf(
            rate("2026-01-01", 500),
            rate("2026-07-01", 1200),
            rate("2026-01-01", 1800, company = "company-b"),
        )
        assertEquals(500, ProductGstRatePolicy.rateOn("company-a", "tea", LocalDate.parse("2026-06-30"), rates))
        assertEquals(1200, ProductGstRatePolicy.rateOn("company-a", "tea", LocalDate.parse("2026-07-01"), rates))
        assertEquals(1800, ProductGstRatePolicy.rateOn("company-b", "tea", LocalDate.parse("2026-07-01"), rates))
    }

    @Test fun noRateBeforeFirstEffectiveDateCannotFallBackToCatalog() {
        val rates = listOf(rate("2026-01-01", 500))
        assertNull(ProductGstRatePolicy.rateOn("company-a", "tea", LocalDate.parse("2025-12-31"), rates))
    }

    @Test(expected = IllegalArgumentException::class)
    fun duplicateEffectiveDatesAreRejected() {
        ProductGstRatePolicy.rateOn(
            "company-a", "tea", LocalDate.parse("2026-07-01"),
            listOf(rate("2026-01-01", 500), rate("2026-01-01", 1200)),
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun invalidRatesAreRejectedEvenWhenNotSelected() {
        ProductGstRatePolicy.rateOn(
            "company-a", "tea", LocalDate.parse("2026-07-01"),
            listOf(rate("2026-08-01", -1)),
        )
    }
}
