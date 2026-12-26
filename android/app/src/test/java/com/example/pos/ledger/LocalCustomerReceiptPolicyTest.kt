package com.example.pos.ledger

import com.example.pos.party.PartyTransactionPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class LocalCustomerReceiptPolicyTest {
    private fun draft(mode: String = "cash", cheque: PartyTransactionPolicy.ChequeDetails? = null) =
        LocalCustomerReceiptDraft(
            scope = "company-a", clientRef = "receipt-1", amountPaise = 75_250L,
            date = "2026-12-20", mode = mode, narration = "Customer advance", actorUserId = 12,
            partyId = 51, partyName = "Customer A", paymentInSeries = "RCV",
            financialYearStart = "04-01", linkPaymentsToInvoicesEnabled = false,
            cheque = cheque, postedAtMillis = 300L,
        )

    @Test fun onAccountReceiptMirrorsWorkerSettlementAndAdvanceAccounts() {
        val accounts = setOf("1000", "1010", "1020", "2010")
        val expectedSettlement = mapOf("cash" to "1000", "bank" to "1010", "upi" to "1010", "card" to "1010", "cheque" to "1020")
        expectedSettlement.forEach { (mode, settlement) ->
            val cheque = if (mode == "cheque") PartyTransactionPolicy.ChequeDetails("00123456", "2026-12-21", "Sample Bank") else null
            assertEquals(
                mode,
                listOf(LocalJournalLine(settlement, 75_250L, 0L), LocalJournalLine("2010", 0L, 75_250L)),
                LocalCustomerReceiptPolicy.build(draft(mode, cheque), accounts),
            )
        }
    }

    @Test fun workerOnAccountReceiptContractPostsCashAgainstCustomerAdvance() {
        // Matches party-ledger-http.test.js's RCPT-LINK-SETTING-ONACCOUNT request.
        val androidRequest = draft().copy(amountPaise = 100L, allocations = emptyList())
        assertEquals(
            listOf(LocalJournalLine("1000", 100L, 0L), LocalJournalLine("2010", 0L, 100L)),
            LocalCustomerReceiptPolicy.build(androidRequest, setOf("1000", "2010")),
        )
    }

    @Test fun unallocatedReceiptRequiresInvoiceLinkingExplicitlyDisabled() {
        assertThrows(IllegalArgumentException::class.java) {
            LocalCustomerReceiptPolicy.build(draft().copy(linkPaymentsToInvoicesEnabled = true), setOf("1000", "2010"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalCustomerReceiptPolicy.build(draft().copy(linkPaymentsToInvoicesEnabled = null), setOf("1000", "2010"))
        }
    }

    @Test fun partiallyAllocatedReceiptCreditsDebtorsAndKeepsRemainderAsAdvance() {
        val receipt = draft().copy(
            amountPaise = 10_000L,
            linkPaymentsToInvoicesEnabled = true,
            allocations = listOf(PartyTransactionPolicy.InvoiceAllocation("sale-1", 6_000L)),
        )
        assertEquals(
            listOf(
                LocalJournalLine("1000", 10_000L, 0L),
                LocalJournalLine("1100", 0L, 6_000L),
                LocalJournalLine("2010", 0L, 4_000L),
            ),
            LocalCustomerReceiptPolicy.build(receipt, setOf("1000", "1100", "2010")),
        )
    }

    @Test fun splitReceiptPostsEachModeToItsWorkerSettlementAccount() {
        val receipt = draft("split").copy(
            amountPaise = 10_000L,
            settlements = listOf(
                LocalReceiptSettlement("cash", 2_000L),
                LocalReceiptSettlement("bank", 3_000L),
                LocalReceiptSettlement("upi", 5_000L),
            ),
            allocations = listOf(PartyTransactionPolicy.InvoiceAllocation("sale-1", 6_000L)),
        )
        assertEquals(
            listOf(
                LocalJournalLine("1000", 2_000L, 0L),
                LocalJournalLine("1010", 3_000L, 0L),
                LocalJournalLine("1010", 5_000L, 0L),
                LocalJournalLine("1100", 0L, 6_000L),
                LocalJournalLine("2010", 0L, 4_000L),
            ),
            LocalCustomerReceiptPolicy.build(receipt, setOf("1000", "1010", "1100", "2010")),
        )
    }

    @Test fun splitReceiptRequiresUniquePositiveSupportedModesAndExactTotal() {
        val accounts = setOf("1000", "1010", "1020", "2010")
        val valid = listOf(LocalReceiptSettlement("cash", 2_000L), LocalReceiptSettlement("bank", 73_250L))
        assertThrows(IllegalArgumentException::class.java) {
            LocalCustomerReceiptPolicy.build(draft("split").copy(settlements = valid.dropLast(1)), accounts)
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalCustomerReceiptPolicy.build(draft("split").copy(settlements = listOf(
                LocalReceiptSettlement("cash", 2_000L), LocalReceiptSettlement("cash", 73_250L),
            )), accounts)
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalCustomerReceiptPolicy.build(draft("split").copy(settlements = listOf(
                LocalReceiptSettlement("cash", 2_000L), LocalReceiptSettlement("credit", 73_250L),
            )), accounts)
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalCustomerReceiptPolicy.build(draft("split").copy(settlements = listOf(
                LocalReceiptSettlement("cash", 2_000L), LocalReceiptSettlement("bank", 73_249L),
            )), accounts)
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalCustomerReceiptPolicy.build(draft("split").copy(settlements = listOf(
                LocalReceiptSettlement("cash", 2_000L), LocalReceiptSettlement("cheque", 73_250L),
            )), accounts)
        }
    }

    @Test fun splitSettlementEditorValidationRequiresExactPositiveModeBreakdown() {
        LocalCustomerReceiptPolicy.validateSettlements(
            10_000L,
            listOf(LocalReceiptSettlement("cash", 4_000L), LocalReceiptSettlement("card", 6_000L)),
        )
        assertThrows(IllegalArgumentException::class.java) {
            LocalCustomerReceiptPolicy.validateSettlements(10_000L, listOf(LocalReceiptSettlement("cash", 10_000L)))
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalCustomerReceiptPolicy.validateSettlements(
                10_000L,
                listOf(LocalReceiptSettlement("cash", 5_000L), LocalReceiptSettlement("cash", 5_000L)),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalCustomerReceiptPolicy.validateSettlements(
                10_000L,
                listOf(LocalReceiptSettlement("cash", 9_999L), LocalReceiptSettlement("bank", 2L)),
            )
        }
    }

    @Test fun allocatedReceiptNeedsDebtorsAccountAndRejectsUnsafeAllocationTotals() {
        val receipt = draft().copy(
            allocations = listOf(PartyTransactionPolicy.InvoiceAllocation("sale-1", 75_250L)),
        )
        assertThrows(IllegalArgumentException::class.java) {
            LocalCustomerReceiptPolicy.build(receipt, setOf("1000", "2010"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalCustomerReceiptPolicy.build(
                receipt.copy(allocations = listOf(
                    PartyTransactionPolicy.InvoiceAllocation("sale-1", Long.MAX_VALUE),
                    PartyTransactionPolicy.InvoiceAllocation("sale-2", 1L),
                )),
                setOf("1000", "1100", "2010"),
            )
        }
    }

    @Test fun localReceiptAllocationsUseCachedDocumentsWithoutRemoteLoading() {
        assertEquals(true, LocalCustomerReceiptPolicy.canPostUnallocatedReceipt(false))
        assertEquals(false, LocalCustomerReceiptPolicy.canPostUnallocatedReceipt(true))
        assertEquals(false, LocalCustomerReceiptPolicy.canPostUnallocatedReceipt(null))
        assertEquals(false, LocalCustomerReceiptPolicy.shouldLoadAllocationDocuments(true, true))
        assertEquals(false, LocalCustomerReceiptPolicy.shouldLoadAllocationDocuments(true, false))
        assertEquals(true, LocalCustomerReceiptPolicy.shouldLoadAllocationDocuments(false, true))
        val receipt = draft().copy(
            amountPaise = 10_000L,
            allocations = listOf(PartyTransactionPolicy.InvoiceAllocation("sale-1", 6_000L)),
        )
        assertEquals(
            listOf(
                LocalJournalLine("1000", 10_000L, 0L),
                LocalJournalLine("1100", 0L, 6_000L),
                LocalJournalLine("2010", 0L, 4_000L),
            ),
            LocalCustomerReceiptPolicy.build(receipt, setOf("1000", "1100", "2010")),
        )
    }

    @Test fun receiptRejectsInvalidCompanyPartyModeAndChequeDetails() {
        val accounts = setOf("1000", "1010", "1020", "2010")
        assertThrows(IllegalArgumentException::class.java) { LocalCustomerReceiptPolicy.build(draft().copy(partyId = 0), accounts) }
        assertThrows(IllegalArgumentException::class.java) { LocalCustomerReceiptPolicy.build(draft("credit"), accounts) }
        assertThrows(IllegalArgumentException::class.java) { LocalCustomerReceiptPolicy.build(draft("cheque"), accounts) }
        assertThrows(IllegalArgumentException::class.java) { LocalCustomerReceiptPolicy.build(draft().copy(scope = " "), accounts) }
    }

    @Test fun paymentInNumberMatchesWorkerFormatAndBounds() {
        assertEquals("RCV/26-27/0009", LocalPaymentInNumberPolicy.format("RCV", "26-27", 9L))
        assertThrows(IllegalArgumentException::class.java) { LocalPaymentInNumberPolicy.format("TOOLONG", "26-27", 1L) }
        assertThrows(IllegalArgumentException::class.java) { LocalPaymentInNumberPolicy.format("RCV", "26-27", 0L) }
    }
}
