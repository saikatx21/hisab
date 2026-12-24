package com.example.pos.ui.shell

import org.junit.Assert.assertEquals
import org.junit.Test

class LocalDashboardPolicyTest {
    @Test
    fun balanceSheetEarningsUseConfiguredFinancialYearStartWithWorkerDefault() {
        assertEquals("2025-04-01", LocalDashboardPolicy.financialYearStart("2026-03-31", "04-01"))
        assertEquals("2026-07-01", LocalDashboardPolicy.financialYearStart("2026-12-31", "07-01"))
        assertEquals("2025-04-01", LocalDashboardPolicy.financialYearStart("2026-03-31", "bad"))
    }

    @Test
    fun salesTrendSubtractsCommercialCreditNotesAndKeepsDailyIntegerPaise() {
        val trend = LocalDashboardPolicy.salesTrend(
            "2026-12-01",
            "2026-12-03",
            listOf(
                LocalDashboardPolicy.Document("2026-12-01", 1_250),
                LocalDashboardPolicy.Document("2026-12-02", 2_000),
            ),
            listOf(LocalDashboardPolicy.Document("2026-12-02", 500)),
        )
        assertEquals(2_750L, trend["total_paise"])
        assertEquals(3L, trend["document_count"])
        val days = trend["days"] as List<*>
        assertEquals(3, days.size)
        assertEquals(1_500L, (days[1] as Map<*, *>)["total_paise"])
        assertEquals(0L, (days[2] as Map<*, *>)["total_paise"])
    }

    @Test
    fun profitAndBalanceTotalsComeFromAccountTypeAndKnownControlAccounts() {
        val lines = listOf(
            LocalDashboardPolicy.LedgerLine("4000", "Sales", "income", 0, 10_000),
            LocalDashboardPolicy.LedgerLine("5000", "Cost of Goods Sold", "expense", 3_000, 0),
            LocalDashboardPolicy.LedgerLine("6000", "Rent", "expense", 1_000, 0),
            LocalDashboardPolicy.LedgerLine("1000", "Cash", "asset", 5_000, 0),
            LocalDashboardPolicy.LedgerLine("1010", "Bank", "asset", 4_000, 0),
            LocalDashboardPolicy.LedgerLine("1100", "Sundry Debtors", "asset", 2_000, 0),
            LocalDashboardPolicy.LedgerLine("2000", "Sundry Creditors", "liability", 0, 1_500),
            LocalDashboardPolicy.LedgerLine("3000", "Capital", "equity", 0, 3_500),
        )

        val profit = LocalDashboardPolicy.profitLoss(lines)
        assertEquals(6_000L, profit["net_profit_paise"])
        assertEquals(1_000L, profit["total_other_expenses_paise"])
        val revenue = profit["revenue"] as Map<*, *>
        assertEquals(10_000L, revenue["goods_paise"])
        assertEquals(3_000L, profit["cost_of_goods_sold_paise"])
        val balance = LocalDashboardPolicy.balanceSheet("2026-12-31", lines, lines)
        assertEquals(true, balance["balanced"])
        val totals = balance["totals"] as Map<*, *>
        assertEquals(11_000L, totals["assets_paise"])
        assertEquals(11_000L, totals["liabilities_and_equity_paise"])
        val dashboard = LocalDashboardPolicy.dashboardBalances(lines)
        val assets = dashboard["assets"] as Map<*, *>
        val liabilities = dashboard["liabilities"] as Map<*, *>
        assertEquals(5_000L, assets["cash_paise"])
        assertEquals(4_000L, assets["bank_paise"])
        assertEquals(2_000L, assets["sundry_debtors_paise"])
        assertEquals(1_500L, liabilities["sundry_creditors_paise"])
    }
}
