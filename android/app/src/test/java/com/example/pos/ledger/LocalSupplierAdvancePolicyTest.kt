package com.example.pos.ledger

import com.example.pos.party.PartyTransactionPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class LocalSupplierAdvancePolicyTest {
    private val accounts = setOf("1000", "1010", "1120", "2040")

    @Test fun postsSupplierAdvanceAgainstEachWorkerSettlementAccount() {
        val cases = mapOf("cash" to "1000", "bank" to "1010", "upi" to "1010", "card" to "1010", "cheque" to "2040")
        for ((mode, settlement) in cases) {
            val cheque = if (mode == "cheque") PartyTransactionPolicy.ChequeDetails("1234", "2026-12-20", "Sample Bank") else null
            val lines = LocalSupplierAdvancePolicy.build(
                LocalSupplierAdvanceDraft("company-a", "payment-$mode", 2500, "2026-12-20", mode,
                    "Supplier advance", 7, 44, "Supplier", cheque, postedAtMillis = 1),
                accounts,
            )
            assertEquals(listOf(LocalJournalLine("1120", 2500, 0), LocalJournalLine(settlement, 0, 2500)), lines)
        }
    }

    @Test fun matchesWorkerOnAccountSupplierPaymentVoucherInExactPaise() {
        val lines = LocalSupplierAdvancePolicy.build(
            LocalSupplierAdvanceDraft(
                scope = "default",
                clientRef = "PAY-LINK-SETTING-ONACCOUNT",
                amountPaise = 2_147_483_648L,
                date = "2026-04-02",
                mode = "bank",
                narration = "",
                actorUserId = 1,
                partyId = 7,
                partyName = "Supplier",
                postedAtMillis = 1,
            ),
            accounts,
        )
        assertEquals(
            listOf(
                LocalJournalLine("1120", 2_147_483_648L, 0L),
                LocalJournalLine("1010", 0L, 2_147_483_648L),
            ),
            lines,
        )
    }

    @Test fun requiresValidSupplierIdentityAndRejectsUnknownOrIncompleteMode() {
        val valid = LocalSupplierAdvanceDraft("company-a", "payment", 2500, "2026-12-20", "cash",
            "", 7, 44, "Supplier", postedAtMillis = 1)
        assertThrows(IllegalArgumentException::class.java) { LocalSupplierAdvancePolicy.build(valid.copy(partyId = 0), accounts) }
        assertThrows(IllegalArgumentException::class.java) { LocalSupplierAdvancePolicy.build(valid.copy(mode = "credit"), accounts) }
        assertThrows(IllegalArgumentException::class.java) {
            LocalSupplierAdvancePolicy.build(valid.copy(mode = "cheque", cheque = null), accounts)
        }
    }
}
