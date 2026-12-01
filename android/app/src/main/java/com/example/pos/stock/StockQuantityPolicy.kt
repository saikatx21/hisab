package com.example.pos.stock

import java.math.BigDecimal
import java.math.RoundingMode

/** Exact fixed-scale quantity helpers. The cache stores stock as integer milli-units. */
object StockQuantityPolicy {
    const val SCALE: Long = 1_000L

    fun parseMilli(value: String): Long {
        val decimal = value.trim().toBigDecimalOrNull()
            ?: throw IllegalArgumentException("Invalid stock quantity")
        require(decimal >= BigDecimal.ZERO && decimal.scale() <= 3) {
            "Stock quantity must be non-negative with at most 3 decimal places"
        }
        return decimal.movePointRight(3).setScale(0, RoundingMode.UNNECESSARY).longValueExact()
    }

    fun decimalText(milli: Long): String = BigDecimal.valueOf(milli, 3)
        .stripTrailingZeros().toPlainString()

    fun wholeUnits(milli: Long): Int = (milli.coerceAtLeast(0) / SCALE)
        .coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

    fun afterWholeUnitSale(milli: Long, quantity: Int): Long {
        require(quantity >= 0) { "Sale quantity cannot be negative" }
        return (milli - quantity.toLong() * SCALE).coerceAtLeast(0)
    }
}
