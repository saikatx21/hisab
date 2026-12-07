package com.example.pos.ui.shell

import org.json.JSONObject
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

    fun snapshot(payload: JSONObject?): DashboardOpenSaleOrderSnapshot? {
        payload ?: return null
        val rows = payload.optJSONArray("orders") ?: return null
        val hasMore = payload.opt("has_more") as? Boolean ?: return null
        val orders = mutableListOf<DashboardOpenSaleOrder>()
        for (index in 0 until rows.length()) {
            val row = rows.optJSONObject(index) ?: return null
            if (row.optString("order_type") != "sale" || row.optString("status") != "open") continue
            val partyName = row.optString("party_name").trim().takeIf(String::isNotEmpty) ?: return null
            val orderDate = row.optString("order_date").takeIf { ISO_DATE.matches(it) } ?: return null
            val amount = row.opt("subtotal_paise") as? Number ?: return null
            val subtotalPaise = runCatching { BigDecimal(amount.toString()).longValueExact() }.getOrNull()
                ?.takeIf { it >= 0 } ?: return null
            orders += DashboardOpenSaleOrder(partyName, orderDate, subtotalPaise)
        }
        return DashboardOpenSaleOrderSnapshot(orders, hasMore)
    }

    private val ISO_DATE = Regex("^[0-9]{4}-[0-9]{2}-[0-9]{2}$")
}
