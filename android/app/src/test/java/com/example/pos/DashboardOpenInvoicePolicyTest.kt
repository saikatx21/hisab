package com.example.pos

import com.example.pos.ui.shell.DashboardOpenInvoicePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DashboardOpenInvoicePolicyTest {
    @Test
    fun reportUsesCompanyConfiguredFinancialYearAndCurrentAsOfDate() {
        assertEquals(
            "/reports/party-invoice-balances?as_of=2026-12-10",
            DashboardOpenInvoicePolicy.reportPath("2026-12-10"),
        )
    }

    @Test
    fun snapshotKeepsOnlyOutstandingInvoicesAndTotalsAllReturnedRowsExactly() {
        val rows = (1..6).map { index ->
            mapOf<String, Any?>(
                "party_name" to "Customer $index",
                "invoice_date" to "2026-12-0$index",
                "outstanding_paise" to (index * 100L),
            )
        } + mapOf(
            "party_name" to "Settled Customer",
            "invoice_date" to "2026-12-07",
            "outstanding_paise" to 0L,
        )

        val snapshot = DashboardOpenInvoicePolicy.snapshot(rows)

        assertEquals(5, snapshot?.invoices?.size)
        assertEquals(2_100L, snapshot?.totalOutstandingPaise ?: -1L)
        assertEquals(true, snapshot?.hasMore)
        assertEquals("Customer 1", snapshot?.invoices?.first()?.partyName)
    }

    @Test
    fun snapshotRejectsMalformedOrNegativeReportValues() {
        assertNull(DashboardOpenInvoicePolicy.snapshot(listOf(
            mapOf("party_name" to "Customer", "invoice_date" to "2026-12-01", "outstanding_paise" to -1L),
        )))
        assertNull(DashboardOpenInvoicePolicy.snapshot(listOf(
            mapOf("party_name" to "Customer", "invoice_date" to "yesterday", "outstanding_paise" to 1L),
        )))
    }

    @Test
    fun allTimeSnapshotUsesServerTotalAndOldestOpenRows() {
        val rows = listOf(
            mapOf<String, Any?>("party_name" to "Older", "invoice_date" to "2025-03-31", "outstanding_paise" to 300L),
            mapOf<String, Any?>("party_name" to "Newer", "invoice_date" to "2026-04-01", "outstanding_paise" to 200L),
        )

        val snapshot = DashboardOpenInvoicePolicy.allTimeSnapshot(rows, 1_000L, true)

        assertEquals(1_000L, snapshot?.totalOutstandingPaise)
        assertEquals(true, snapshot?.hasMore)
        assertEquals("Older", snapshot?.invoices?.first()?.partyName)
    }

    @Test
    fun allTimeSnapshotRejectsInvalidTotal() {
        assertNull(DashboardOpenInvoicePolicy.allTimeSnapshot(emptyList(), -1L, false))
        assertNull(DashboardOpenInvoicePolicy.allTimeSnapshot(
            listOf(mapOf("party_name" to "Customer", "invoice_date" to "2026-12-01", "outstanding_paise" to 100L)),
            100L,
            true,
        ))
    }
}
