package com.example.pos.stock

/** Builds read-only stock reports from one company's cached FIFO lots. */
internal object LocalStockSummaryPolicy {
    data class Item(
        val id: String,
        val name: String,
        val category: String,
        val pricePaise: Long,
        val purchasePricePaise: Long?,
        val stockMilli: Long?,
        val isGood: Boolean,
    )

    data class Lot(val scope: String, val productId: String, val quantityMilli: Long, val costPaise: Long)

    fun payload(
        scope: String,
        items: List<Item>,
        lots: List<Lot>,
        categories: Boolean = false,
        onlyItemsWithStock: Boolean = false,
        inventoryLedgerValuePaise: Long? = null,
    ): Map<String, Any?> {
        require(scope.isNotBlank())
        require(items.map(Item::id).distinct().size == items.size) { "Local catalog contains duplicate item ids" }
        require(lots.all { it.scope == scope && it.productId.isNotBlank() && it.quantityMilli >= 0 && it.costPaise >= 0 }) {
            "FIFO report rows are invalid or outside company scope"
        }
        val lotsByItem = lots.groupBy(Lot::productId)
        val rows = items.filter(Item::isGood).mapNotNull { item ->
            require(item.id.isNotBlank() && item.stockMilli != null && item.stockMilli >= 0)
            require(item.pricePaise >= 0 && (item.purchasePricePaise == null || item.purchasePricePaise >= 0))
            val itemLots = lotsByItem[item.id].orEmpty()
            val quantity = itemLots.fold(0L) { total, lot -> Math.addExact(total, lot.quantityMilli) }
            val value = itemLots.fold(0L) { total, lot -> Math.addExact(total, lot.costPaise) }
            require(quantity == item.stockMilli) { "Cached quantity does not reconcile to company FIFO lots" }
            if (onlyItemsWithStock && quantity == 0L) null else StockRow(item, quantity, value)
        }
        val totalQuantity = rows.fold(0L) { total, row -> Math.addExact(total, row.quantityMilli) }
        val totalValue = rows.fold(0L) { total, row -> Math.addExact(total, row.valuePaise) }
        inventoryLedgerValuePaise?.let { ledgerValue ->
            require(ledgerValue >= 0 && ledgerValue == totalValue) {
                "FIFO stock value does not reconcile to the local inventory ledger account"
            }
        }
        if (categories) {
            val grouped = rows.groupBy { it.item.category.ifBlank { "general" } }.toSortedMap()
            return mapOf(
                "categories" to grouped.map { (category, categoryRows) ->
                    mapOf(
                        "category" to category,
                        "qty" to StockQuantityPolicy.decimalText(categoryRows.sumExact(StockRow::quantityMilli)),
                        "value_paise" to categoryRows.sumExact(StockRow::valuePaise),
                        "item_count" to categoryRows.size.toLong(),
                    )
                },
                "totals" to mapOf(
                    "qty" to StockQuantityPolicy.decimalText(totalQuantity),
                    "value_paise" to totalValue,
                ),
            )
        }
        return mapOf(
            "items" to rows.map { row ->
                mapOf(
                    "item_id" to row.item.id,
                    "name" to row.item.name,
                    "category" to row.item.category,
                    "price" to row.item.pricePaise,
                    "purchase_price_paise" to row.item.purchasePricePaise,
                    "qty" to StockQuantityPolicy.decimalText(row.quantityMilli),
                    "value_paise" to row.valuePaise,
                )
            },
            "totals" to mapOf(
                "qty" to StockQuantityPolicy.decimalText(totalQuantity),
                "value_paise" to totalValue,
            ),
        )
    }

    private data class StockRow(val item: Item, val quantityMilli: Long, val valuePaise: Long)

    private fun List<StockRow>.sumExact(selector: (StockRow) -> Long): Long =
        fold(0L) { total, row -> Math.addExact(total, selector(row)) }
}
