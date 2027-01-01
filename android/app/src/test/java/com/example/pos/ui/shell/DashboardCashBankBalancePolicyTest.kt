package com.example.pos.ui.shell

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DashboardCashBankBalancePolicyTest {
    @Test
    fun overlaysCurrentPeriodLocalJournalIncomeAndExpensesOnFreshWorkerProfit() {
        val server = JSONObject(
            """{"revenue":{"goods_paise":10000,"services_paise":2000,"other_paise":500,"total_paise":12500},"cost_of_goods_sold_paise":3000,"gross_profit_paise":9500,"expenses":[{"code":"6000","name":"Rent","amount_paise":4000}],"total_other_expenses_paise":4000,"net_profit_paise":5500}""",
        )
        val result = DashboardCashBankBalancePolicy.overlayProfit(
            server,
            "2027-01-01",
            "2027-01-31",
            listOf(
                DashboardCashBankBalancePolicy.LedgerLine(
                    "journal", 10L, "4000", 0L, 1500L,
                    accountType = "income", accountName = "Sales",
                    voucherDate = "2027-01-02",
                ),
                DashboardCashBankBalancePolicy.LedgerLine(
                    "journal", 11L, "6000", 2500L, 0L,
                    accountType = "expense", accountName = "Rent",
                    voucherDate = "2027-01-03",
                ),
                DashboardCashBankBalancePolicy.LedgerLine(
                    "journal", 12L, "6001", 700L, 0L,
                    accountType = "expense", accountName = "Utilities",
                    voucherDate = "2026-12-31",
                ),
            ),
        )!!

        assertEquals(11500L, result.getJSONObject("revenue").getLong("goods_paise"))
        assertEquals(14000L, result.getJSONObject("revenue").getLong("total_paise"))
        assertEquals(6500L, result.getJSONArray("expenses").getJSONObject(0).getLong("amount_paise"))
        assertEquals(6500L, result.getLong("total_other_expenses_paise"))
        assertEquals(4500L, result.getLong("net_profit_paise"))
        assertEquals(5500L, server.getLong("net_profit_paise"))
    }

    @Test
    fun combinesFreshWorkerBalancesWithLocalManualJournalMovement() {
        val server = JSONObject("""{"assets":{"cash_paise":0,"bank_paise":25000}}""")
        val result = DashboardCashBankBalancePolicy.overlay(
            server,
            listOf(
                DashboardCashBankBalancePolicy.JournalLine("1000", 50000, 0),
                DashboardCashBankBalancePolicy.JournalLine("1010", 0, 7500),
                DashboardCashBankBalancePolicy.JournalLine("4000", 1000, 1000),
            ),
        )!!
        assertEquals(50000L, result.getJSONObject("assets").getLong("cash_paise"))
        assertEquals(17500L, result.getJSONObject("assets").getLong("bank_paise"))
        assertEquals(0L, server.getJSONObject("assets").getLong("cash_paise"))
    }

    @Test
    fun rejectsOverflowInsteadOfDisplayingAnIncorrectBalance() {
        val server = JSONObject().put("assets", JSONObject().put("cash_paise", Long.MAX_VALUE).put("bank_paise", 0L))
        assertNull(
            DashboardCashBankBalancePolicy.overlay(
                server,
                listOf(DashboardCashBankBalancePolicy.JournalLine("1000", 1, 0)),
            ),
        )
    }

    @Test
    fun cachedBalancesOverlayNewerLocalSalesAndKeepLocalJournalEntries() {
        val cached = JSONObject("""{"assets":{"cash_paise":1000,"bank_paise":5000}}""")
        val result = DashboardCashBankBalancePolicy.overlayCached(
            cached,
            100L,
            listOf(
                DashboardCashBankBalancePolicy.LedgerLine("sale", 101L, "1000", 2500L, 0L),
                DashboardCashBankBalancePolicy.LedgerLine("sale", 100L, "1000", 7000L, 0L),
                DashboardCashBankBalancePolicy.LedgerLine("party_receipt", 102L, "1010", 0L, 500L),
                DashboardCashBankBalancePolicy.LedgerLine("journal", 90L, "1000", 400L, 0L),
            ),
        )!!

        assertEquals(3900L, result.getJSONObject("assets").getLong("cash_paise"))
        assertEquals(4500L, result.getJSONObject("assets").getLong("bank_paise"))
    }
}
