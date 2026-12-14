package com.example.pos.ui.shell

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.SimpleDateFormat
import java.util.Locale

data class OrderLineDraft(
    val productId: String,
    val quantityMilli: Long,
    val unitPricePaise: Long,
)

data class OrderDraft(
    val orderType: String,
    val partyId: Int,
    val orderDate: String,
    val deliveryDate: String?,
    val lines: List<OrderLineDraft>,
    val documentKind: String = "order",
)

/** Exact input validation for non-posting orders. The Worker computes subtotals. */
object OrderDraftPolicy {
    private const val MAX_SAFE_INTEGER = 9_007_199_254_740_991L
    private val datePattern = Regex("\\d{4}-\\d{2}-\\d{2}")

    fun quantityMilli(raw: String): Long? = runCatching {
        val value = BigDecimal(raw.trim()).setScale(3, RoundingMode.UNNECESSARY)
        val milli = value.movePointRight(3).longValueExact()
        milli.takeIf { it in 1..100_000_000_000L }
    }.getOrNull()

    fun unitPricePaise(raw: String): Long? = runCatching {
        val value = BigDecimal(raw.trim()).movePointRight(2).setScale(0, RoundingMode.UNNECESSARY)
        value.longValueExact().takeIf { it in 0..MAX_SAFE_INTEGER }
    }.getOrNull()

    fun validate(
        orderType: String,
        partyId: Int,
        partyType: String,
        orderDate: String,
        deliveryDate: String?,
        lines: List<OrderLineDraft>,
        documentKind: String = "order",
    ): OrderDraft? {
        val requiredPartyType = if (orderType == "sale") "customer" else "supplier"
        if (orderType !in setOf("sale", "purchase") || partyId <= 0 || partyType != requiredPartyType) return null
        if (documentKind !in setOf("order", "estimate", "proforma_invoice") ||
            (documentKind != "order" && orderType != "sale")
        ) return null
        if (!validDate(orderDate) || (deliveryDate != null && !validDate(deliveryDate))) return null
        if (deliveryDate != null && deliveryDate < orderDate) return null
        if (lines.isEmpty() || lines.size > 100 || lines.any {
                it.productId.isBlank() || it.productId.length > 128 ||
                    it.quantityMilli !in 1..100_000_000_000L ||
                    it.unitPricePaise !in 0..MAX_SAFE_INTEGER
            }
        ) return null
        return OrderDraft(orderType, partyId, orderDate, deliveryDate, lines.toList(), documentKind)
    }

    private fun validDate(value: String): Boolean {
        if (!datePattern.matches(value)) return false
        val parser = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { isLenient = false }
        parser.timeZone = java.util.TimeZone.getTimeZone("UTC")
        return runCatching { parser.parse(value)?.let { parser.format(it) == value } == true }.getOrDefault(false)
    }
}
