package com.example.pos.item

import com.example.pos.stock.StockQuantityPolicy
import com.example.pos.ui.IndianNumberPolicy
import com.example.pos.ui.displayName
import java.math.BigDecimal

/** Presentation-only formatting for the cached item detail screen. */
object ItemDetailsPolicy {
    fun kindLabel(kind: String): String = if (kind == "service") "Service" else "Goods"

    fun stockSummary(kind: String, stockMilli: Long?, unit: String): String = when {
        kind == "service" -> "Non-Stock Item"
        stockMilli == null -> "Quantity Unknown"
        else -> "${StockQuantityPolicy.decimalText(stockMilli)} ${displayName(unit)} Cached"
    }

    fun gstRateLabel(rateBps: Int): String =
        "${BigDecimal.valueOf(rateBps.toLong(), 2).stripTrailingZeros().toPlainString()}%"

    fun liveStockSummary(kind: String, stock: String, unit: String): String = when {
        kind == "service" -> "Non-Stock Item"
        else -> "${StockQuantityPolicy.decimalText(StockQuantityPolicy.parseMilli(stock))} ${displayName(unit)}"
    }

    fun rupees(paise: Long): String = IndianNumberPolicy.amountFromPaise(paise)

}
