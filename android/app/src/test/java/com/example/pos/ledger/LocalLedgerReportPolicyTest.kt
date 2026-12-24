package com.example.pos.ledger

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class LocalLedgerReportPolicyTest {
    @Test
    fun trialBalanceAggregatesCompanyScopedIntegerPaiseAndReconciles() {
        val result = LocalLedgerReportPolicy.trialBalance(
            listOf(
                LocalLedgerReportPolicy.Line("1000", "Cash", "asset", 1_250, 0),
                LocalLedgerReportPolicy.Line("1000", "Cash", "asset", 0, 250),
                LocalLedgerReportPolicy.Line("4000", "Sales", "income", 0, 1_000),
            ),
        )

        assertEquals(1_250L, result.totalDebitsPaise)
        assertEquals(1_250L, result.totalCreditsPaise)
        assertEquals(1_000L, result.accounts.single { it.accountCode == "1000" }.debitBalancePaise)
        assertEquals(1_000L, result.accounts.single { it.accountCode == "4000" }.creditBalancePaise)
        val payload = LocalLedgerReportPolicy.presentationPayload(result)
        assertEquals(true, payload["balanced"])
        assertEquals(0L, payload["net"])
        assertEquals(2, (payload["accounts"] as List<*>).size)
    }

    @Test
    fun rejectsUnbalancedLedgerProjectionAndOverflow() {
        assertThrows(IllegalArgumentException::class.java) {
            LocalLedgerReportPolicy.trialBalance(
                listOf(LocalLedgerReportPolicy.Line("1000", "Cash", "asset", 100, 0)),
            )
        }
        assertThrows(ArithmeticException::class.java) {
            LocalLedgerReportPolicy.trialBalance(
                listOf(
                    LocalLedgerReportPolicy.Line("1000", "Cash", "asset", Long.MAX_VALUE, 0),
                    LocalLedgerReportPolicy.Line("1000", "Cash", "asset", 1, 0),
                ),
            )
        }
    }
}
