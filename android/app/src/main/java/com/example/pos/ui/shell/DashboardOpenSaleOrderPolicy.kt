package com.example.pos.ui.shell

import java.math.BigDecimal

data class DashboardOpenSaleOrder(
    val partyName: String,
    val orderDate: String,
    val subtotalPaise: Long,
)

data class DashboardOpenSaleOrderSnapshot(
    val orders: List<DashboardOpenSaleOrder>,
    val hasMore: Boolean,
)

object DashboardOpenSaleOrderPolicy {
    const val REPORT_PATH = "/reports/order-transactions?type=sale&status=open&limit=5&offset=0"

    fun snapshot(rows: List<Map<String, Any?>>?, hasMoreValue: Any?): DashboardOpenSaleOrderSnapshot? {
        rows ?: return null
        val hasMore = hasMoreValue as? Boolean ?: return null
        val orders = mutableListOf<DashboardOpenSaleOrder>()
        for (row in rows) {
            val orderType = row["order_type"] as? String ?: return null
            val status = row["status"] as? String ?: return null
            if (orderType != "sale" || status != "open") continue
            val partyName = (row["party_name"] as? String)?.trim()?.takeIf(String::isNotEmpty) ?: return null
            val orderDate = (row["order_date"] as? String)?.takeIf { ISO_DATE.matches(it) } ?: return null
            val amount = row["subtotal_paise"] as? Number ?: return null
            val subtotalPaise = runCatching { BigDecimal(amount.toString()).longValueExact() }.getOrNull()
                ?.takeIf { it >= 0 } ?: return null
            orders += DashboardOpenSaleOrder(partyName, orderDate, subtotalPaise)
        }
        return DashboardOpenSaleOrderSnapshot(orders, hasMore)
    }

    private val ISO_DATE = Regex("^[0-9]{4}-[0-9]{2}-[0-9]{2}$")
}
