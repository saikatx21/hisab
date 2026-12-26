package com.example.pos.ledger

import com.example.pos.party.PartyTransactionPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class LocalSupplierAdvancePolicyTest {
    private val accounts = setOf("1000", "1010", "1120", "2040")

    @Test fun onAccountSupplierPostingRequiresInvoiceLinkingToBeExplicitlyDisabled() {
        assertEquals(true, LocalSupplierAdvancePolicy.canPostOnAccount(false))
        assertEquals(false, LocalSupplierAdvancePolicy.canPostOnAccount(true))
        assertEquals(false, LocalSupplierAdvancePolicy.canPostOnAccount(null))
    }

    @Test fun postsSupplierAdvanceAgainstEachWorkerSettlementAccount() {
        val cases = mapOf("cash" to "1000", "bank" to "1010", "upi" to "1010", "card" to "1010", "cheque" to "2040")
        for ((mode, settlement) in cases) {
            val cheque = if (mode == "cheque") PartyTransactionPolicy.ChequeDetails("1234", "2026-12-20", "Sample Bank") else null
            val lines = LocalSupplierAdvancePolicy.build(
                LocalSupplierAdvanceDraft("company-a", "payment-$mode", 2500, "2026-12-20", mode,
                    "Supplier advance", 7, 44, "Supplier", cheque, postedAtMillis = 1,
                    linkPaymentsToInvoicesEnabled = false),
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
                linkPaymentsToInvoicesEnabled = false,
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

    @Test fun supplierAdvancePostingRequiresInvoiceLinkingExplicitlyDisabled() {
        val valid = LocalSupplierAdvanceDraft(
            scope = "company-a", clientRef = "payment", amountPaise = 2_500L, date = "2026-12-20",
            mode = "cash", narration = "", actorUserId = 7, partyId = 44, partyName = "Supplier",
            postedAtMillis = 1, linkPaymentsToInvoicesEnabled = false,
        )
        assertThrows(IllegalArgumentException::class.java) {
            LocalSupplierAdvancePolicy.build(valid.copy(linkPaymentsToInvoicesEnabled = true), accounts)
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalSupplierAdvancePolicy.build(valid.copy(linkPaymentsToInvoicesEnabled = null), accounts)
        }
    }

    @Test fun splitSupplierAdvanceMatchesEachWorkerSettlementLineAndRequiresExactTotal() {
        val draft = LocalSupplierAdvanceDraft(
            scope = "company-a", clientRef = "split-payment", amountPaise = 10_000L,
            date = "2026-12-20", mode = "split", narration = "", actorUserId = 1,
            partyId = 44, partyName = "Supplier",
            settlements = listOf(
                LocalReceiptSettlement("cash", 2_000L),
                LocalReceiptSettlement("bank", 3_000L),
                LocalReceiptSettlement("upi", 5_000L),
            ),
            postedAtMillis = 1,
            linkPaymentsToInvoicesEnabled = false,
        )
        // Worker sorts the split by mode before building the voucher (bank, cash, upi).
        val expected = listOf(
            LocalJournalLine("1120", 10_000L, 0L),
            LocalJournalLine("1010", 0L, 3_000L),
            LocalJournalLine("1000", 0L, 2_000L),
            LocalJournalLine("1010", 0L, 5_000L),
        )
        assertEquals(expected, LocalSupplierAdvancePolicy.build(draft, accounts))
        assertEquals(expected, LocalSupplierAdvancePolicy.build(draft.copy(settlements = draft.settlements.reversed()), accounts))
        assertThrows(IllegalArgumentException::class.java) {
            LocalSupplierAdvancePolicy.build(draft.copy(settlements = draft.settlements.dropLast(1)), accounts)
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalSupplierAdvancePolicy.build(
                draft.copy(settlements = draft.settlements + LocalReceiptSettlement("cheque", 1L)), accounts,
            )
        }
    }

    @Test fun requiresValidSupplierIdentityAndRejectsUnknownOrIncompleteMode() {
        val valid = LocalSupplierAdvanceDraft("company-a", "payment", 2500, "2026-12-20", "cash",
            "", 7, 44, "Supplier", postedAtMillis = 1, linkPaymentsToInvoicesEnabled = false)
        assertThrows(IllegalArgumentException::class.java) { LocalSupplierAdvancePolicy.build(valid.copy(partyId = 0), accounts) }
        assertThrows(IllegalArgumentException::class.java) { LocalSupplierAdvancePolicy.build(valid.copy(mode = "credit"), accounts) }
        assertThrows(IllegalArgumentException::class.java) {
            LocalSupplierAdvancePolicy.build(valid.copy(mode = "cheque", cheque = null), accounts)
        }
    }
}
