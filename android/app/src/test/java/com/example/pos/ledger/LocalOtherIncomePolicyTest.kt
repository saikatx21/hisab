package com.example.pos.ledger

import com.example.pos.party.PartyTransactionPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class LocalOtherIncomePolicyTest {
    private val accounts = setOf("1000", "1010", "1020", "4200")

    @Test fun cashBankAndChequeMatchWorkerLedgerVectors() {
        val expectedSettlement = mapOf("cash" to "1000", "bank" to "1010", "cheque" to "1020")
        expectedSettlement.forEach { (mode, account) ->
            val draft = draft(mode, if (mode == "cheque") cheque else null)
            assertEquals(
                listOf(LocalJournalLine(account, 12_500L, 0L), LocalJournalLine("4200", 0L, 12_500L)),
                LocalOtherIncomePolicy.build(draft, accounts),
            )
        }
    }

    @Test fun workerBankOtherIncomeContractPostsExactLedgerLines() {
        // Matches worker/test/expenses-http.test.js's `inc1` request.
        val request = draft(mode = "bank", amountPaise = 15_000L)
        assertEquals(
            listOf(LocalJournalLine("1010", 15_000L, 0L), LocalJournalLine("4200", 0L, 15_000L)),
            LocalOtherIncomePolicy.build(request, accounts),
        )
    }

    @Test fun validatesAmountDateModeSnapshotsAndChequeBeforePosting() {
        assertThrows(IllegalArgumentException::class.java) {
            LocalOtherIncomePolicy.build(draft(amountPaise = 0), accounts)
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalOtherIncomePolicy.build(draft(date = "2026-02-30"), accounts)
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalOtherIncomePolicy.build(draft(mode = "credit"), accounts)
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalOtherIncomePolicy.build(draft(itemId = "tea", itemName = null), accounts)
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalOtherIncomePolicy.build(draft("cheque", null), accounts)
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalOtherIncomePolicy.build(draft("cash", cheque), accounts)
        }
    }

    private val cheque = PartyTransactionPolicy.ChequeDetails("001234", "2026-12-20", "Sample Bank")

    private fun draft(
        mode: String = "cash",
        cheque: PartyTransactionPolicy.ChequeDetails? = null,
        amountPaise: Long = 12_500L,
        date: String = "2026-12-20",
        itemId: String? = null,
        itemName: String? = null,
    ) = LocalOtherIncomeDraft(
        scope = "company-a",
        clientRef = "income-1",
        amountPaise = amountPaise,
        date = date,
        mode = mode,
        narration = "Interest received",
        actorUserId = 7,
        itemId = itemId,
        itemName = itemName,
        categoryName = "Interest",
        cheque = cheque,
        postedAtMillis = 1_234L,
    )
}
