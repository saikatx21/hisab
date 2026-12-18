package com.example.pos.ledger

import com.example.pos.data.LocalVoucherCounterEntity

/** A cached counter satisfies bootstrap only for the active company, series, and fiscal year. */
object LocalVoucherCounterReadinessPolicy {
    fun hasCurrentCounter(
        scope: String,
        counters: List<LocalVoucherCounterEntity>,
        financialYear: String,
        series: String,
    ): Boolean = scope.isNotBlank() && financialYear.isNotBlank() && series.isNotBlank() && counters.any {
        it.scope == scope && it.financialYear == financialYear && it.series == series &&
            it.nextNumber in 1..MAX_SAFE_INTEGER
    }

    private const val MAX_SAFE_INTEGER = 9_007_199_254_740_991L
}
