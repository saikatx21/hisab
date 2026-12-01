package com.example.pos.stock

import java.math.RoundingMode

/** Narrows a stock register response to one item without retaining company totals. */
object ItemStockReportPolicy {
    fun forItem(report: Map<String, Any?>, itemId: String): Map<String, Any?>? {
        if (itemId.isBlank()) return null
        val items = report["items"] as? List<*> ?: return null
        val row = items.firstOrNull { item ->
            (item as? Map<*, *>)?.get("id")?.toString() == itemId
        } as? Map<*, *> ?: return report + mapOf(
            "items" to emptyList<Any>(),
            "totals" to mapOf("qty" to 0, "value_paise" to 0, "closing_qty" to 0),
        )
        val item = row.entries.associate { it.key.toString() to it.value }
        val totals = mapOf(
            "qty" to (item["qty"] ?: item["closing_qty"] ?: 0),
            "value_paise" to (item["value_paise"] ?: item["closing_value_paise"] ?: 0),
            "closing_qty" to (item["closing_qty"] ?: item["qty"] ?: 0),
        )
        return report + mapOf("items" to listOf(item), "totals" to totals)
    }

    /** Adds saved stock-out adjustments to the detail timeline without recalculating balances. */
    fun withStockOutAdjustments(
        report: Map<String, Any?>,
        itemId: String,
        adjustments: List<*>,
    ): Map<String, Any?>? {
        if (itemId.isBlank()) return null
        val items = report["items"] as? List<*> ?: return null
        val source = items.firstOrNull { row ->
            (row as? Map<*, *>)?.get("id")?.toString() == itemId
        } as? Map<*, *> ?: return report
        val period = report["period"] as? Map<*, *> ?: return null
        val from = period["from"]?.toString() ?: return null
        val to = period["to"]?.toString() ?: return null
        val item = source.entries.associate { it.key.toString() to it.value }
        val movements = (item["movements"] as? List<*>).orEmpty()

        val adjustmentMovements = adjustments.mapNotNull { value ->
            val row = value as? Map<*, *> ?: return null
            if (row["product_id"]?.toString() != itemId || row["direction"]?.toString() != "out") {
                return@mapNotNull null
            }
            val date = row["txn_date"]?.toString() ?: return null
            val businessDate = date.take(10)
            if (businessDate < from || businessDate > to) return@mapNotNull null
            val quantity = row["qty"]?.toString()?.toBigDecimalOrNull()
                ?.setScale(3, RoundingMode.UNNECESSARY) ?: return null
            val costPaise = row["cost_paise"]?.toString()?.toLongOrNull() ?: return null
            val reason = row["reason"]?.toString()?.takeIf(String::isNotBlank) ?: "adjustment"
            mapOf(
                "event_type" to "stock_adjustment_out_$reason",
                "event_id" to row["id"].toString(),
                "occurred_at" to date,
                "qty_delta" to quantity.negate().stripTrailingZeros().toPlainString(),
                "value_delta_paise" to -costPaise,
            )
        }
        if (adjustmentMovements.isEmpty()) return report
        val merged = (movements + adjustmentMovements).mapNotNull { it as? Map<*, *> }
            .sortedBy { it["occurred_at"]?.toString().orEmpty() }
        val updatedItem = item + ("movements" to merged)
        return report + ("items" to listOf(updatedItem))
    }
}
