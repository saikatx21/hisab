package com.example.pos.item

import java.math.BigDecimal

/** Presentation-only formatting for the cached item detail screen. */
object ItemDetailsPolicy {
    fun kindLabel(kind: String): String = if (kind == "service") "Service" else "Goods"

    fun stockSummary(kind: String, stock: Int?, unit: String): String = when {
        kind == "service" -> "Non-stock item"
        stock == null -> "Quantity unknown"
        else -> "$stock $unit cached"
    }

    fun gstRateLabel(rateBps: Int): String =
        "${BigDecimal.valueOf(rateBps.toLong(), 2).stripTrailingZeros().toPlainString()}%"
}
