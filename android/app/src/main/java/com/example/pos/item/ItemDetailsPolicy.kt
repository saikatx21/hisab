package com.example.pos.item

import com.example.pos.stock.StockQuantityPolicy
import java.math.BigDecimal

/** Presentation-only formatting for the cached item detail screen. */
object ItemDetailsPolicy {
    fun kindLabel(kind: String): String = if (kind == "service") "Service" else "Goods"

    fun stockSummary(kind: String, stockMilli: Long?, unit: String): String = when {
        kind == "service" -> "Non-stock item"
        stockMilli == null -> "Quantity unknown"
        else -> "${StockQuantityPolicy.decimalText(stockMilli)} $unit cached"
    }

    fun gstRateLabel(rateBps: Int): String =
        "${BigDecimal.valueOf(rateBps.toLong(), 2).stripTrailingZeros().toPlainString()}%"
}
