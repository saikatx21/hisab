package com.example.pos.ledger

import com.example.pos.data.LocalLedgerVoucherReportLineEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class LocalLedgerRegisterPolicyTest {
    @Test
    fun dayBookGroupsBalancedVoucherLinesAndTotalsExactly() {
        val rows = listOf(
            row("v1", "sale", "INV-1", "2026-12-01", "1000", "Cash", 1_000, 0),
            row("v1", "sale", "INV-1", "2026-12-01", "4000", "Sales", 0, 1_000),
            row("v2", "expense", "EXP-1", "2026-12-02", "6000", "Rent", 500, 0),
            row("v2", "expense", "EXP-1", "2026-12-02", "1000", "Cash", 0, 500),
        )
        val report = LocalLedgerRegisterPolicy.dayBook("2026-12-01", "2026-12-02", rows)
        assertEquals(2, (report["vouchers"] as List<*>).size)
        assertEquals(1_500L, (report["totals"] as Map<*, *>)["debit_paise"])
        assertEquals(1_500L, (report["totals"] as Map<*, *>)["credit_paise"])
    }

    @Test
    fun cashBookCarriesOpeningAndReconcilesReceiptsPayments() {
        val rows = listOf(
            row("open", "opening", "OPEN", "2026-11-30", "1000", "Cash", 10_000, 0),
            row("sale", "sale", "INV-1", "2026-12-01", "1000", "Cash", 2_000, 0),
            row("expense", "expense", "EXP-1", "2026-12-02", "1000", "Cash", 0, 1_000),
        )
        val report = LocalLedgerRegisterPolicy.cashBook("2026-12-01", "2026-12-31", rows)
        assertEquals(10_000L, report["opening_paise"])
        assertEquals(11_000L, report["closing_paise"])
        assertEquals(2_000L, (report["totals"] as Map<*, *>)["receipts_paise"])
        assertEquals(1_000L, (report["totals"] as Map<*, *>)["payments_paise"])
        val entries = report["entries"] as List<*>
        assertEquals(12_000L, (entries.first() as Map<*, *>)["running_balance_paise"])
        assertEquals(11_000L, ((report["entries"] as List<*>).last() as Map<*, *>)["running_balance_paise"])
    }

    @Test
    fun dayBookRejectsUnbalancedVoucherProjection() {
        assertThrows(IllegalArgumentException::class.java) {
            LocalLedgerRegisterPolicy.dayBook(
                "2026-12-01", "2026-12-31", listOf(row("v1", "sale", "INV-1", "2026-12-01", "1000", "Cash", 1, 0)),
            )
        }
    }

    @Test
    fun bankRegisterUsesOnlyBankControlAccountNetMovements() {
        val report = LocalLedgerRegisterPolicy.bankRegister(
            "2026-12-01", "2026-12-31",
            listOf(
                row("v1", "receipt", "PIN-1", "2026-12-01", "1010", "Bank", 2_000, 0),
                row("v2", "payment", "PAY-1", "2026-12-02", "1010", "Bank", 0, 500),
                row("v2", "payment", "PAY-1", "2026-12-02", "6000", "Rent", 500, 0),
                row("v3", "sale", "INV-1", "2026-12-03", "1000", "Cash", 1_000, 0),
            ),
        )
        val account = (report["accounts"] as List<*>).single() as Map<*, *>
        assertEquals(1_500L, account["net_movement_paise"])
        assertEquals(2L, account["transaction_count"])
        assertEquals(1_500L, report["total_net_movement_paise"])
    }

    @Test
    fun expenseAndOtherIncomeRegistersAreDerivedFromPostedVoucherLines() {
        val rows = listOf(
            row("expense", "expense", "EXP-1", "2026-12-01", "6000", "Rent", 500, 0),
            row("expense", "expense", "EXP-1", "2026-12-01", "1000", "Cash", 0, 500),
            row("income", "other_income", "INC-1", "2026-12-02", "4200", "Other Income", 0, 800),
            row("income", "other_income", "INC-1", "2026-12-02", "1000", "Cash", 800, 0),
        )
        val summary = LocalLedgerRegisterPolicy.expenseSummary("2026-12-01", "2026-12-31", rows)
        assertEquals(500L, summary["total_expense_paise"])
        assertEquals(800L, summary["other_income_paise"])
        assertEquals("Rent", ((summary["categories"] as List<*>).single() as Map<*, *>)["name"])

        val expense = LocalLedgerRegisterPolicy.expenseTransactions("2026-12-01", "2026-12-31", rows)
        val expenseRow = (expense["transactions"] as List<*>).single() as Map<*, *>
        assertEquals("cash", expenseRow["mode"])
        assertEquals(500L, expenseRow["amount_paise"])
        val income = LocalLedgerRegisterPolicy.otherIncomeTransactions("2026-12-01", "2026-12-31", rows)
        val incomeRow = (income["transactions"] as List<*>).single() as Map<*, *>
        assertEquals("cash", incomeRow["mode"])
        assertEquals(800L, incomeRow["amount_paise"])
    }

    @Test
    fun itemAndCategoryReportsAggregateSavedSourcesWithinInclusiveDates() {
        val expenses = listOf(
            LocalLedgerRegisterPolicy.Source("co", "2026-12-01", 200, "item-a", "Bolt", "Repairs"),
            LocalLedgerRegisterPolicy.Source("co", "2026-12-02", 300, null, null, "Repairs"),
            LocalLedgerRegisterPolicy.Source("other", "2026-12-02", 9_000, "foreign", "Foreign", "Other"),
            LocalLedgerRegisterPolicy.Source("co", "2026-11-30", 800, "old", "Old", "Other"),
        )
        assertThrows(IllegalArgumentException::class.java) {
            LocalLedgerRegisterPolicy.itemCategoryReport("co", "2026-12-01", "2026-12-02", expenses, byCategory = false)
        }
        val companyExpenses = expenses.filter { it.scope == "co" }
        val items = LocalLedgerRegisterPolicy.itemCategoryReport("co", "2026-12-01", "2026-12-02", companyExpenses, byCategory = false)
        assertEquals(500L, items["total_expense_paise"])
        val itemRows = items["items"] as List<*>
        assertEquals("Bolt", (itemRows[0] as Map<*, *>)["item_name"])
        assertEquals("Unassigned", (itemRows[1] as Map<*, *>)["item_name"])
        assertEquals(300L, (itemRows[1] as Map<*, *>)["total_paise"])

        val categories = LocalLedgerRegisterPolicy.itemCategoryReport("co", "2026-12-01", "2026-12-02", companyExpenses, byCategory = true, income = true)
        assertEquals(500L, categories["total_income_paise"])
        assertEquals("Repairs", ((categories["categories"] as List<*>).single() as Map<*, *>)["category_name"])
    }

    private fun row(
        voucherRef: String,
        type: String,
        reference: String,
        date: String,
        code: String,
        name: String,
        debit: Long,
        credit: Long,
    ) = LocalLedgerVoucherReportLineEntity(
        voucherRef, type, reference, "memo", date, 1, maxOf(debit, credit), code, name,
        when (code) {
            "6000" -> "expense"
            "4000", "4200" -> "income"
            "2000", "2040" -> "liability"
            "3000" -> "equity"
            else -> "asset"
        },
        debit, credit,
    )
}
