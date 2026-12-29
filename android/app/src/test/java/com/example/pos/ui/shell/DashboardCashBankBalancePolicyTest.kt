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
