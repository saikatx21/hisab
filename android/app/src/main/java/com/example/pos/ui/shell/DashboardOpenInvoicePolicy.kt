package com.example.pos.ui.shell

import java.math.BigDecimal

data class DashboardOpenInvoice(
    val partyName: String,
    val invoiceDate: String,
    val outstandingPaise: Long,
)

data class DashboardOpenInvoiceSnapshot(
    val invoices: List<DashboardOpenInvoice>,
    val totalOutstandingPaise: Long,
    val hasMore: Boolean,
)

object DashboardOpenInvoicePolicy {
    const val LIMIT = 5
    fun reportPath(asOf: String): String = "/reports/party-invoice-balances?as_of=$asOf"

    fun allTimeSnapshot(
        rows: List<Map<String, Any?>>?,
        totalOutstanding: Any?,
        hasMore: Any?,
    ): DashboardOpenInvoiceSnapshot? {
        rows ?: return null
        val total = (totalOutstanding as? Number)?.let {
            runCatching { BigDecimal(it.toString()).longValueExact() }.getOrNull()
        }?.takeIf { it >= 0L } ?: return null
        val more = hasMore as? Boolean ?: return null
        val invoices = mutableListOf<DashboardOpenInvoice>()
        var displayedTotal = 0L
        for (row in rows) {
            val partyName = (row["party_name"] as? String)?.trim()?.takeIf(String::isNotEmpty) ?: return null
            val invoiceDate = (row["invoice_date"] as? String)?.takeIf { ISO_DATE.matches(it) } ?: return null
            val outstanding = row["outstanding_paise"] as? Number ?: return null
            val amount = runCatching { BigDecimal(outstanding.toString()).longValueExact() }.getOrNull()
                ?.takeIf { it > 0L } ?: return null
            displayedTotal = runCatching { Math.addExact(displayedTotal, amount) }.getOrNull() ?: return null
            invoices += DashboardOpenInvoice(partyName, invoiceDate, amount)
        }
        if (invoices.size > LIMIT) return null
        if (total < displayedTotal || (more && total == displayedTotal) || (!more && total != displayedTotal)) return null
        return DashboardOpenInvoiceSnapshot(invoices, total, more)
    }

    fun snapshot(rows: List<Map<String, Any?>>?): DashboardOpenInvoiceSnapshot? {
        rows ?: return null
        val invoices = mutableListOf<DashboardOpenInvoice>()
        var total = 0L
        for (row in rows) {
            val partyName = (row["party_name"] as? String)?.trim()?.takeIf(String::isNotEmpty) ?: return null
            val invoiceDate = (row["invoice_date"] as? String)?.takeIf { ISO_DATE.matches(it) } ?: return null
            val outstanding = row["outstanding_paise"] as? Number ?: return null
            val amount = runCatching { BigDecimal(outstanding.toString()).longValueExact() }.getOrNull()
                ?.takeIf { it >= 0L } ?: return null
            if (amount == 0L) continue
            total = runCatching { Math.addExact(total, amount) }.getOrNull() ?: return null
            invoices += DashboardOpenInvoice(partyName, invoiceDate, amount)
        }
        return DashboardOpenInvoiceSnapshot(
            invoices = invoices.take(LIMIT),
            totalOutstandingPaise = total,
            hasMore = invoices.size > LIMIT,
        )
    }

    private val ISO_DATE = Regex("^[0-9]{4}-[0-9]{2}-[0-9]{2}$")
}
