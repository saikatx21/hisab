package com.example.pos.item

/** Narrows the server's saved item activity report to one Hisab item ID. */
object ItemActivityReportPolicy {
    private val totalFields = listOf(
        "sale_qty", "sales_return_qty", "net_sales_qty",
        "sales_gross_paise", "sales_returns_paise", "net_sales_paise",
        "cogs_paise", "cogs_reversed_paise", "net_cogs_paise", "gross_profit_paise",
        "purchase_qty", "purchase_return_qty", "net_purchase_qty",
        "purchases_gross_paise", "purchase_returns_paise", "net_purchase_paise",
    )

    fun forItem(report: Map<String, Any?>, itemId: String): Map<String, Any?>? {
        if (itemId.isBlank()) return null
        val items = report["items"] as? List<*> ?: return null
        val item = items.firstOrNull { row ->
            (row as? Map<*, *>)?.get("product_id")?.toString() == itemId
        } as? Map<*, *>
        val normalizedItem = item?.entries?.associate { it.key.toString() to it.value }
        val totals = normalizedItem?.let { row ->
            totalFields.associateWith { field -> row[field] ?: 0 }
        } ?: totalFields.associateWith { 0 }
        return report + mapOf(
            "items" to listOfNotNull(normalizedItem),
            "count" to if (normalizedItem == null) 0 else 1,
            "totals" to totals,
        )
    }
}
