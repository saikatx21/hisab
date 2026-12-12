package com.example.pos.item

import com.example.pos.stock.StockQuantityPolicy
import com.example.pos.ui.IndianNumberPolicy
import com.example.pos.ui.displayName
import java.math.BigDecimal

/** Presentation-only formatting for the cached item detail screen. */
object ItemDetailsPolicy {
    enum class LocationChangeState { CLEAR, PENDING_SALES, UNAVAILABLE }

    fun locationChangeState(pendingSalesCount: Int?): LocationChangeState = when {
        pendingSalesCount == null || pendingSalesCount < 0 -> LocationChangeState.UNAVAILABLE
        pendingSalesCount > 0 -> LocationChangeState.PENDING_SALES
        else -> LocationChangeState.CLEAR
    }

    fun isCurrentScopedRequest(
        requestCompanyId: String?,
        requestSessionId: String?,
        currentCompanyId: String?,
        currentSessionId: String?,
    ): Boolean = !requestCompanyId.isNullOrBlank() && requestCompanyId == currentCompanyId &&
        !requestSessionId.isNullOrBlank() && requestSessionId == currentSessionId

    fun isCurrentLocationRequest(
        requestCompanyId: String?,
        requestSessionId: String?,
        currentCompanyId: String?,
        currentSessionId: String?,
    ): Boolean = isCurrentScopedRequest(
        requestCompanyId, requestSessionId, currentCompanyId, currentSessionId,
    )

    fun kindLabel(kind: String): String = if (kind == "service") "Service" else "Goods"

    fun stockSummary(kind: String, stockMilli: Long?, unit: String): String = when {
        kind == "service" -> "Non-stock item"
        stockMilli == null -> "Quantity unknown"
        else -> "${StockQuantityPolicy.decimalText(stockMilli)} ${unit.trim()} cached"
    }

    fun gstRateLabel(rateBps: Int): String =
        "${BigDecimal.valueOf(rateBps.toLong(), 2).stripTrailingZeros().toPlainString()}%"

    fun liveStockSummary(kind: String, stock: String, unit: String): String = when {
        kind == "service" -> "Non-stock item"
        else -> "${StockQuantityPolicy.decimalText(StockQuantityPolicy.parseMilli(stock))} ${unit.trim()}"
    }

    fun rupees(paise: Long): String = IndianNumberPolicy.amountFromPaise(paise)

}
