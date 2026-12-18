package com.example.pos.ledger

import java.time.LocalDate

/** Selects the most recent configured product rate effective on a POS invoice/supply date. */
object ProductGstRatePolicy {
    data class Rate(
        val scope: String,
        val productId: String,
        val effectiveFrom: LocalDate,
        val rateBps: Int,
    )

    fun rateOn(scope: String, productId: String, date: LocalDate, rates: List<Rate>): Int? {
        require(scope.isNotBlank() && productId.isNotBlank()) { "GST rate lookup needs company and product scope" }
        require(rates.all { it.scope.isNotBlank() && it.productId.isNotBlank() && it.rateBps >= 0 }) {
            "GST rate rows require scope, product, and a non-negative basis-point rate"
        }
        val matching = rates.filter { it.scope == scope && it.productId == productId }
        require(matching.map { it.effectiveFrom }.distinct().size == matching.size) {
            "Duplicate effective GST rate dates for $productId"
        }
        return matching.filter { !date.isBefore(it.effectiveFrom) }
            .maxByOrNull { it.effectiveFrom }
            ?.rateBps
    }
}
