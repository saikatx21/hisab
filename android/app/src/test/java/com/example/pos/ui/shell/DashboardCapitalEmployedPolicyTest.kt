package com.example.pos.ui.shell

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DashboardCapitalEmployedPolicyTest {
    @Test
    fun capitalEmployedIncludesDebtorsAndInventoryAndSubtractsLiabilities() {
        val payload = JSONObject()
            .put("assets", JSONObject().put("accounts", JSONArray()
                .put(account("1000", "Cash", 20_000))
                .put(account("1100", "Sundry Debtors", 70_000))
                .put(account("1200", "Stock in Hand", 100_000))))
            .put("liabilities", JSONObject().put("accounts", JSONArray()
                .put(account("2000", "Sundry Creditors", 40_000))))

        val breakdown = DashboardCapitalEmployedPolicy.fromBalanceSheet(payload)
        assertNotNull(breakdown)
        assertEquals(190_000L, breakdown?.assetsPaise)
        assertEquals(40_000L, breakdown?.liabilitiesPaise)
        assertEquals(150_000L, breakdown?.capitalEmployedPaise)
        assertEquals(listOf("Cash", "Sundry Debtors", "Stock in Hand"), breakdown?.assets?.map { it.name })
    }

    @Test
    fun invalidBalanceSheetDoesNotDisplayAnInventedCapitalEmployedValue() {
        assertNull(DashboardCapitalEmployedPolicy.fromBalanceSheet(JSONObject().put("assets", JSONObject())))
        val fractionalAmount = JSONObject()
            .put("assets", JSONObject().put("accounts", JSONArray().put(account("1200", "Stock", 100).put("closing_paise", 1.5))))
            .put("liabilities", JSONObject().put("accounts", JSONArray()))
        assertNull(DashboardCapitalEmployedPolicy.fromBalanceSheet(fractionalAmount))
    }

    @Test
    fun localDashboardBalancePayloadIncludesDebtorsAndInventoryAccounts() {
        val payload = JSONObject(LocalDashboardPolicy.dashboardBalances(listOf(
            LocalDashboardPolicy.LedgerLine("1100", "Sundry Debtors", "asset", 100_000, 0),
            LocalDashboardPolicy.LedgerLine("1200", "Stock in Hand", "asset", 300_000, 0),
            LocalDashboardPolicy.LedgerLine("2000", "Sundry Creditors", "liability", 0, 50_000),
        )))

        val breakdown = DashboardCapitalEmployedPolicy.fromBalanceSheet(payload)
        assertNotNull(breakdown)
        assertEquals(400_000L, breakdown?.assetsPaise)
        assertEquals(50_000L, breakdown?.liabilitiesPaise)
        assertEquals(350_000L, breakdown?.capitalEmployedPaise)
        assertEquals(listOf("Sundry Debtors", "Stock in Hand"), breakdown?.assets?.map { it.name })
    }

    private fun account(code: String, name: String, closingPaise: Long) = JSONObject()
        .put("code", code)
        .put("name", name)
        .put("closing_paise", closingPaise)
}
