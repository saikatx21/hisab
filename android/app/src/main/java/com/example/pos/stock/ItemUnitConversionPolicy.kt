package com.example.pos.stock

/** Converts a fixed-scale entered unit quantity to the item's primary stock unit without rounding. */
object ItemUnitConversionPolicy {
    fun toPrimaryMilli(quantityMilli: Long, secondaryToPrimaryMilli: Long?): Long {
        require(quantityMilli > 0L) { "Quantity must be positive" }
        if (secondaryToPrimaryMilli == null) return quantityMilli
        require(secondaryToPrimaryMilli > 0L) { "Conversion factor must be positive" }
        val product = Math.multiplyExact(quantityMilli, secondaryToPrimaryMilli)
        require(product % StockQuantityPolicy.SCALE == 0L) {
            "This quantity cannot be represented exactly in the primary unit"
        }
        return product / StockQuantityPolicy.SCALE
    }
}
