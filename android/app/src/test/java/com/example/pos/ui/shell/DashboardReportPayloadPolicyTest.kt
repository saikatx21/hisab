package com.example.pos.ui.shell

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DashboardReportPayloadPolicyTest {
    @Test
    fun validEmptySalesTrendIsAccepted() {
        assertTrue(
            DashboardReportPayloadPolicy.isValid(
                "/reports/sales-trend?from=2026-12-01&to=2026-12-12",
                mapOf("days" to emptyList<Any>(), "total_paise" to 0L, "document_count" to 0L),
            ),
        )
    }

    @Test
    fun rejectsMissingOrNonIntegerFinancialFields() {
        val path = "/reports/sales-trend?from=2026-12-01&to=2026-12-12"
        assertFalse(DashboardReportPayloadPolicy.isValid(path, mapOf("days" to emptyList<Any>())))
        assertFalse(
            DashboardReportPayloadPolicy.isValid(
                path,
                mapOf("days" to emptyList<Any>(), "total_paise" to "0", "document_count" to 0L),
            ),
        )
    }

    @Test
    fun rejectsMalformedTrendRowsAndUnsafeBalanceSheetAmounts() {
        assertFalse(
            DashboardReportPayloadPolicy.isValid(
                "/reports/sales-trend?from=2026-12-01&to=2026-12-12",
                mapOf(
                    "days" to listOf(mapOf("date" to "2026-12-12", "total_paise" to 10.5, "document_count" to 1L)),
                    "total_paise" to 10L,
                    "document_count" to 1L,
                ),
            ),
        )
        assertFalse(
            DashboardReportPayloadPolicy.isValid(
                "/reports/balance-sheet?as_of=2026-12-12",
                mapOf(
                    "assets" to mapOf("sundry_debtors_paise" to 9_007_199_254_740_992L,
                        "cash_paise" to 0L, "bank_paise" to 0L),
                    "liabilities" to mapOf("sundry_creditors_paise" to 0L),
                ),
            ),
        )
    }

    @Test
    fun acceptsEmptyCollectionsForValidOperationalReports() {
        assertTrue(
            DashboardReportPayloadPolicy.isValid(
                "/reports/profit-loss?from=2026-12-01&to=2026-12-12",
                mapOf("net_profit_paise" to 0L, "total_other_expenses_paise" to 0L),
            ),
        )
        assertTrue(
            DashboardReportPayloadPolicy.isValid(
                "/reports/purchase-register?from=2026-12-01&to=2026-12-12",
                mapOf("purchases" to emptyList<Any>(), "totals" to mapOf("total_paise" to 0L)),
            ),
        )
        assertTrue(
            DashboardReportPayloadPolicy.isValid(
                "/reports/expense-summary?from=2026-12-01&to=2026-12-12",
                mapOf("categories" to emptyList<Any>(), "total_expense_paise" to 0L, "other_income_paise" to 0L),
            ),
        )
        assertTrue(
            DashboardReportPayloadPolicy.isValid(
                "/reports/loan-summary",
                mapOf("loans" to emptyList<Any>(), "total_outstanding_paise" to 0L),
            ),
        )
        assertTrue(
            DashboardReportPayloadPolicy.isValid(
                "/reports/bank-register?from=2026-12-01&to=2026-12-12",
                mapOf("accounts" to emptyList<Any>(), "total_net_movement_paise" to 0L),
            ),
        )
        assertTrue(
            DashboardReportPayloadPolicy.isValid(
                "/reports/stock",
                mapOf("items" to emptyList<Any>(), "totals" to mapOf("value_paise" to 0L)),
            ),
        )
        assertTrue(
            DashboardReportPayloadPolicy.isValid(
                "/reports/stock?filter=low_stock",
                mapOf("items" to emptyList<Any>()),
            ),
        )
    }

    @Test
    fun acceptsEmptyOrderAndInvoiceFeedsButRejectsWrongRowTypes() {
        assertTrue(
            DashboardReportPayloadPolicy.isValid(
                DashboardOpenSaleOrderPolicy.REPORT_PATH,
                mapOf("orders" to emptyList<Any>(), "has_more" to false),
            ),
        )
        assertFalse(
            DashboardReportPayloadPolicy.isValid(
                DashboardOpenSaleOrderPolicy.REPORT_PATH,
                mapOf("orders" to listOf("bad row"), "has_more" to false),
            ),
        )
        assertTrue(
            DashboardReportPayloadPolicy.isValid(
                DashboardOpenInvoicePolicy.reportPath("2026-12-12"),
                mapOf(
                    "all_time_open_invoices" to mapOf(
                        "invoices" to emptyList<Any>(), "total_outstanding_paise" to 0L, "has_more" to false,
                    ),
                ),
            ),
        )
    }

    @Test
    fun unknownDashboardReportIsNotAcceptedAsFresh() {
        assertFalse(DashboardReportPayloadPolicy.isValid("/reports/unknown", emptyMap()))
    }
}
