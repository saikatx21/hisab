package com.example.pos.item

/** Keeps every party row for one Hisab item in the item-details report. */
object ItemPartyReportPolicy {
    fun forItem(report: Map<String, Any?>, itemId: String): Map<String, Any?>? {
        if (itemId.isBlank()) return null
        val rows = report["items"] as? List<*> ?: return null
        val matches = rows.mapNotNull { row ->
            val values = row as? Map<*, *> ?: return@mapNotNull null
            if (values["product_id"]?.toString() != itemId) return@mapNotNull null
            values.entries.associate { it.key.toString() to it.value }
        }
        return report + mapOf("items" to matches, "count" to matches.size)
    }
}
