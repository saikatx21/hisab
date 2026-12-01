package com.example.pos.stock

import java.math.BigDecimal
import java.math.RoundingMode

/** Stable CSV columns shared with the seven-column item import template. */
object StockItemExportPolicy {
    data class Item(
        val id: String,
        val name: String,
        val salePricePaise: Long,
        val purchasePricePaise: Long?,
        val stockQuantity: String,
        val stockValuePaise: Long,
        val category: String,
    )

    private val headers = listOf(
        "Unique ID", "Item Name", "Sale Price", "Purchase Price",
        "Item Stock Qty", "Item Stock Value", "Item Category",
    )

    fun csv(items: List<Item>): String = buildString {
        append(headers.joinToString(",", transform = ::quote)).append('\n')
        items.forEach { item ->
            val quantity = BigDecimal(item.stockQuantity).setScale(3, RoundingMode.HALF_UP)
                .stripTrailingZeros().toPlainString()
            val cells = listOf(
                item.id,
                item.name,
                rupees(item.salePricePaise),
                item.purchasePricePaise?.let(::rupees).orEmpty(),
                quantity,
                rupees(item.stockValuePaise),
                item.category,
            )
            append(cells.joinToString(",", transform = ::quote)).append('\n')
        }
    }

    private fun rupees(paise: Long): String = BigDecimal.valueOf(paise, 2).toPlainString()

    private fun quote(value: String): String = "\"${value.replace("\"", "\"\"")}\""
}
