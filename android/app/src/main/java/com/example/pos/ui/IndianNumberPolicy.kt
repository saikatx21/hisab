package com.example.pos.ui

import java.math.BigDecimal
import java.math.RoundingMode

/** Exact Indian digit grouping for display-only money values. */
object IndianNumberPolicy {
    fun amountFromPaise(paise: Long): String = amount(BigDecimal.valueOf(paise, 2))

    fun currencyFromPaise(paise: Long): String = currency(BigDecimal.valueOf(paise, 2))

    fun currency(amount: BigDecimal): String {
        val sign = if (amount.signum() < 0) "-" else ""
        return sign + "₹ " + groupedAmount(amount.abs())
    }

    private fun amount(value: BigDecimal): String =
        (if (value.signum() < 0) "-" else "") + groupedAmount(value.abs())

    private fun groupedAmount(value: BigDecimal): String {
        val fixed = value.setScale(2, RoundingMode.HALF_UP).toPlainString()
        val parts = fixed.split('.')
        val whole = parts[0]
        val decimal = parts.getOrElse(1) { "00" }
        val grouped = when {
            whole.length <= 3 -> whole
            else -> {
                val headEnd = whole.length - 3
                val head = whole.substring(0, headEnd).reversed()
                    .chunked(2)
                    .joinToString(",")
                    .reversed()
                "$head,${whole.substring(headEnd)}"
            }
        }
        return "$grouped.$decimal"
    }
}
