package com.example.pos.ledger

import com.example.pos.data.CachedPartyEntity
import com.example.pos.data.LocalLedgerAccountEntity
import com.example.pos.data.LocalVoucherCounterEntity
import com.example.pos.data.LocalSaleDocumentEntity
import com.example.pos.data.PosDb
import com.example.pos.party.PartyTransactionPolicy
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class LocalReceiptRobolectricTest {
    @Test
    fun allocatesReceiptAndLeavesRemainderAsAdvanceWithExactRetry() {
        runBlocking {
        val db = PosDb.open(RuntimeEnvironment.getApplication(), "ra-${UUID.randomUUID()}.db")
        try {
            val dao = db.dao()
            dao.upsertCompanyParties(listOf(CachedPartyEntity("receipt-allocated", 51, "CUST-51", "Customer A", "customer", null, null, null, null)))
            dao.insertLocalLedgerAccounts(listOf(
                LocalLedgerAccountEntity("receipt-allocated", "1000", "Cash", "asset"),
                LocalLedgerAccountEntity("receipt-allocated", "1100", "Sundry Debtors", "asset"),
                LocalLedgerAccountEntity("receipt-allocated", "2010", "Advance from Customer", "liability"),
            ))
            dao.insertLocalVoucherCounter(LocalVoucherCounterEntity("receipt-allocated", "26-27", "RCV", 1L))
            dao.insertLocalSaleDocument(creditSale("receipt-allocated", "sale-1", "5100", 8_000L, 51))
            val draft = receiptDraft("receipt-allocated", "allocated-ref").copy(
                amountPaise = 6_000L,
                allocations = listOf(PartyTransactionPolicy.InvoiceAllocation("sale-1", 4_000L)),
            )
            val repository = LocalLedgerRepository(db)

            val posted = repository.postCustomerReceipt(draft)
            val retry = repository.postCustomerReceipt(draft)
            val lines = dao.localLedgerLines("receipt-allocated", draft.clientRef)

            assertEquals(LocalLedgerPostResult.POSTED, posted.ledgerResult)
            assertEquals(LocalLedgerPostResult.ALREADY_POSTED, retry.ledgerResult)
            assertEquals(3, lines.size)
            assertEquals(6_000L, lines.single { it.accountCode == "1000" }.debitPaise)
            assertEquals(4_000L, lines.single { it.accountCode == "1100" }.creditPaise)
            assertEquals(2_000L, lines.single { it.accountCode == "2010" }.creditPaise)
            assertEquals(6_000L, lines.sumOf { it.debitPaise })
            assertEquals(lines.sumOf { it.debitPaise }, lines.sumOf { it.creditPaise })
            assertEquals(1, dao.localCustomerReceiptAllocations("receipt-allocated", draft.clientRef).size)
            assertEquals(4_000L, dao.localCustomerOpenInvoices("receipt-allocated", "51", "2026-12-20").single().outstandingPaise)
            assertEquals(0, dao.localCustomerOpenInvoices("another-company", "51", "2026-12-20").size)
            assertThrows(LocalCustomerReceiptIdentityConflict::class.java) {
                runBlocking { repository.postCustomerReceipt(draft.copy(allocations = emptyList())) }
            }
        } finally {
            db.close()
        }
        }
    }

    @Test
    fun allocatesFifoAcrossDatedInvoicesAndRetriesWithoutAdvancingCounter() = runBlocking {
        val db = PosDb.open(RuntimeEnvironment.getApplication(), "rf-${UUID.randomUUID()}.db")
        try {
            val dao = db.dao()
            dao.upsertCompanyParties(
                listOf(CachedPartyEntity("receipt-fifo", 51, "CUST-51", "Customer A", "customer", null, null, null, null)),
            )
            dao.insertLocalLedgerAccounts(
                listOf(
                    LocalLedgerAccountEntity("receipt-fifo", "1000", "Cash", "asset"),
                    LocalLedgerAccountEntity("receipt-fifo", "1100", "Sundry Debtors", "asset"),
                    LocalLedgerAccountEntity("receipt-fifo", "2010", "Advance from Customer", "liability"),
                ),
            )
            dao.insertLocalVoucherCounter(LocalVoucherCounterEntity("receipt-fifo", "26-27", "RCV", 4L))
            dao.insertLocalSaleDocument(creditSale("receipt-fifo", "sale-new", "5102", 7_000L, 51).copy(businessDate = "2026-12-19"))
            dao.insertLocalSaleDocument(creditSale("receipt-fifo", "sale-old", "5101", 5_000L, 51).copy(businessDate = "2026-12-18"))

            val openInvoices = dao.localCustomerOpenInvoices("receipt-fifo", "51", "2026-12-20")
                .map { PartyTransactionPolicy.OpenDocument(it.reference, it.date, it.outstandingPaise) }
            val allocations = PartyTransactionPolicy.fifoProposal(8_000L, openInvoices)
            val draft = receiptDraft("receipt-fifo", "fifo-receipt").copy(amountPaise = 10_000L, allocations = allocations)
            val repository = LocalLedgerRepository(db)

            val posted = repository.postCustomerReceipt(draft)
            val retry = repository.postCustomerReceipt(draft)
            val savedAllocations = dao.localCustomerReceiptAllocations("receipt-fifo", draft.clientRef)
            val lines = dao.localLedgerLines("receipt-fifo", draft.clientRef)
            val balances = dao.localCustomerOpenInvoices("receipt-fifo", "51", draft.date)
                .associate { it.reference to it.outstandingPaise }

            assertEquals(LocalLedgerPostResult.POSTED, posted.ledgerResult)
            assertEquals(LocalLedgerPostResult.ALREADY_POSTED, retry.ledgerResult)
            assertEquals("RCV/26-27/0004", posted.paymentInNo)
            assertEquals(posted.paymentInNo, retry.paymentInNo)
            assertEquals(
                listOf("sale-old" to 5_000L, "sale-new" to 3_000L),
                allocations.map { it.documentRef to it.amountPaise },
            )
            assertEquals(
                listOf("sale-new" to 3_000L, "sale-old" to 5_000L),
                savedAllocations.map { it.documentRef to it.amountPaise },
            )
            assertEquals(mapOf("sale-new" to 4_000L), balances)
            assertEquals(3, lines.size)
            assertEquals(10_000L, lines.single { it.accountCode == "1000" }.debitPaise)
            assertEquals(8_000L, lines.single { it.accountCode == "1100" }.creditPaise)
            assertEquals(2_000L, lines.single { it.accountCode == "2010" }.creditPaise)
            assertEquals(lines.sumOf { it.debitPaise }, lines.sumOf { it.creditPaise })
            assertEquals(5L, dao.localVoucherCounter("receipt-fifo", "26-27", "RCV")?.nextNumber)
            assertEquals(1, dao.localLedgerVoucherCountForType("receipt-fifo", "party_receipt"))
        } finally {
            db.close()
        }
    }

    @Test
    fun postsReceiptAndRetriesOnce() = runBlocking {
        val db = PosDb.open(RuntimeEnvironment.getApplication(), "r-${UUID.randomUUID()}.db")
        try {
            val dao = db.dao()
            dao.upsertCompanyParties(
                listOf(CachedPartyEntity("receipt-company", 51, "CUST-51", "Customer A", "customer", null, null, null, null)),
            )
            dao.insertLocalLedgerAccounts(
                listOf(
                    LocalLedgerAccountEntity("receipt-company", "1000", "Cash", "asset"),
                    LocalLedgerAccountEntity("receipt-company", "2010", "Advance from Customer", "liability"),
                ),
            )
            dao.insertLocalVoucherCounter(LocalVoucherCounterEntity("receipt-company", "26-27", "RCV", 9L))
            val draft = LocalCustomerReceiptDraft(
                scope = "receipt-company",
                clientRef = "RCPT-LINK-SETTING-ONACCOUNT",
                amountPaise = 2_147_483_648L,
                date = "2026-04-02",
                mode = "cash",
                narration = "On-account receipt",
                actorUserId = 7,
                partyId = 51,
                partyName = "Customer A",
                paymentInSeries = "RCV",
                financialYearStart = "04-01",
                linkPaymentsToInvoicesEnabled = false,
                postedAtMillis = 1_000L,
            )

            val repository = LocalLedgerRepository(db)
            val first = repository.postCustomerReceipt(draft)
            val retry = repository.postCustomerReceipt(draft.copy(linkPaymentsToInvoicesEnabled = true))

            assertEquals(LocalLedgerPostResult.POSTED, first.ledgerResult)
            assertEquals(LocalLedgerPostResult.ALREADY_POSTED, retry.ledgerResult)
            assertEquals("RCV/26-27/0009", first.paymentInNo)
            assertEquals(first.paymentInNo, retry.paymentInNo)
            val lines = dao.localLedgerLines("receipt-company", draft.clientRef)
            assertEquals(2, lines.size)
            assertEquals(draft.amountPaise, lines.single { it.accountCode == "1000" }.debitPaise)
            assertEquals(draft.amountPaise, lines.single { it.accountCode == "2010" }.creditPaise)
            assertEquals(lines.sumOf { it.debitPaise }, lines.sumOf { it.creditPaise })
            val history = dao.localCustomerReceipts("receipt-company", 51)
            assertEquals(1, history.size)
            val source = history.single()
            assertEquals("receipt-company", source.scope)
            assertEquals(draft.clientRef, source.clientRef)
            assertEquals(51, source.partyId)
            assertEquals("Customer A", source.partyName)
            assertEquals(draft.amountPaise, source.amountPaise)
            assertEquals("cash", source.mode)
            assertEquals("RCV/26-27/0009", source.paymentInNo)
            assertEquals(draft.date, source.date)
            assertEquals(draft.narration, source.narration)
            assertEquals(draft.postedAtMillis, source.postedAtMillis)
            assertEquals(draft.actorUserId, source.actorUserId)
            assertEquals(1, dao.localLedgerVoucherCountForType("receipt-company", "party_receipt"))
            assertEquals(10L, dao.localVoucherCounter("receipt-company", "26-27", "RCV")?.nextNumber)
            assertTrue(dao.localCustomerReceipts("another-company", 51).isEmpty())
        } finally {
            db.close()
        }
    }

    @Test
    fun splitReceiptPersistsBreakdownAndBindsItToExactRetry() = runBlocking {
        val db = PosDb.open(RuntimeEnvironment.getApplication(), "rs-${UUID.randomUUID()}.db")
        try {
            val dao = db.dao()
            dao.upsertCompanyParties(
                listOf(CachedPartyEntity("receipt-split", 51, "CUST-51", "Customer A", "customer", null, null, null, null)),
            )
            dao.insertLocalLedgerAccounts(
                listOf(
                    LocalLedgerAccountEntity("receipt-split", "1000", "Cash", "asset"),
                    LocalLedgerAccountEntity("receipt-split", "1010", "Bank", "asset"),
                    LocalLedgerAccountEntity("receipt-split", "2010", "Advance from Customer", "liability"),
                ),
            )
            dao.insertLocalVoucherCounter(LocalVoucherCounterEntity("receipt-split", "26-27", "RCV", 1L))
            val settlements = listOf(
                LocalReceiptSettlement("cash", 2_000L),
                LocalReceiptSettlement("bank", 3_000L),
                LocalReceiptSettlement("upi", 5_000L),
            )
            val draft = receiptDraft("receipt-split", "split-receipt-1").copy(
                amountPaise = 10_000L,
                mode = "split",
                settlements = settlements,
            )

            val repository = LocalLedgerRepository(db)
            val posted = repository.postCustomerReceipt(draft)
            val retry = repository.postCustomerReceipt(draft.copy(settlements = settlements.reversed()))

            assertEquals(LocalLedgerPostResult.POSTED, posted.ledgerResult)
            assertEquals(LocalLedgerPostResult.ALREADY_POSTED, retry.ledgerResult)
            assertEquals(
                settlements.sortedBy { it.mode },
                dao.localCustomerReceiptSettlements(draft.scope, draft.clientRef)
                    .map { LocalReceiptSettlement(it.mode, it.amountPaise) },
            )
            val lines = dao.localLedgerLines(draft.scope, draft.clientRef)
            assertEquals(4, lines.size)
            assertEquals(2_000L, lines.single { it.accountCode == "1000" }.debitPaise)
            assertEquals(8_000L, lines.filter { it.accountCode == "1010" }.sumOf { it.debitPaise })
            assertEquals(10_000L, lines.single { it.accountCode == "2010" }.creditPaise)
            assertEquals(lines.sumOf { it.debitPaise }, lines.sumOf { it.creditPaise })
            assertThrows(LocalCustomerReceiptIdentityConflict::class.java) {
                runBlocking {
                    repository.postCustomerReceipt(
                        draft.copy(settlements = listOf(
                            LocalReceiptSettlement("cash", 2_001L),
                            LocalReceiptSettlement("bank", 2_999L),
                            LocalReceiptSettlement("upi", 5_000L),
                        )),
                    )
                }
            }
            assertEquals(1, dao.localLedgerVoucherCountForType(draft.scope, "party_receipt"))
            assertEquals(2L, dao.localVoucherCounter(draft.scope, "26-27", "RCV")?.nextNumber)
        } finally {
            db.close()
        }
    }

    @Test
    fun sameReferenceWorksPerCompany() = runBlocking {
        val db = PosDb.open(RuntimeEnvironment.getApplication(), "rt-${UUID.randomUUID()}.db")
        try {
            val dao = db.dao()
            listOf("receipt-company-a", "receipt-company-b").forEach { scope ->
                dao.upsertCompanyParties(
                    listOf(CachedPartyEntity(scope, 51, "CUST-51", "Customer A", "customer", null, null, null, null)),
                )
                dao.insertLocalLedgerAccounts(
                    listOf(
                        LocalLedgerAccountEntity(scope, "1000", "Cash", "asset"),
                        LocalLedgerAccountEntity(scope, "2010", "Advance from Customer", "liability"),
                    ),
                )
                dao.insertLocalVoucherCounter(LocalVoucherCounterEntity(scope, "26-27", "RCV", 3L))
            }
            val repository = LocalLedgerRepository(db)
            val first = repository.postCustomerReceipt(receiptDraft("receipt-company-a", "shared-receipt-ref"))
            val second = repository.postCustomerReceipt(receiptDraft("receipt-company-b", "shared-receipt-ref"))

            assertEquals("RCV/26-27/0003", first.paymentInNo)
            assertEquals("RCV/26-27/0003", second.paymentInNo)
            for (scope in listOf("receipt-company-a", "receipt-company-b")) {
                val source = dao.localCustomerReceipt(scope, "shared-receipt-ref")
                assertEquals(scope, source?.scope)
                assertEquals("shared-receipt-ref", source?.clientRef)
                assertEquals(1, dao.localLedgerVoucherCountForType(scope, "party_receipt"))
                val lines = dao.localLedgerLines(scope, "shared-receipt-ref")
                assertEquals(listOf("1000", "2010"), lines.map { it.accountCode })
                assertEquals(1_250L, lines.single { it.accountCode == "1000" }.debitPaise)
                assertEquals(1_250L, lines.single { it.accountCode == "2010" }.creditPaise)
                assertEquals(lines.sumOf { it.debitPaise }, lines.sumOf { it.creditPaise })
                assertEquals(4L, dao.localVoucherCounter(scope, "26-27", "RCV")?.nextNumber)
            }
        } finally {
            db.close()
        }
    }

    @Test
    fun lockedYearBlocksReceipt() = runBlocking {
        val db = PosDb.open(RuntimeEnvironment.getApplication(), "rl-${UUID.randomUUID()}.db")
        try {
            val dao = db.dao()
            dao.upsertCompanyParties(
                listOf(CachedPartyEntity("receipt-locked", 51, "CUST-51", "Customer A", "customer", null, null, null, null)),
            )
            dao.insertLocalLedgerAccounts(
                listOf(
                    LocalLedgerAccountEntity("receipt-locked", "1000", "Cash", "asset"),
                    LocalLedgerAccountEntity("receipt-locked", "2010", "Advance from Customer", "liability"),
                ),
            )
            dao.insertLocalVoucherCounter(LocalVoucherCounterEntity("receipt-locked", "26-27", "RCV", 4L, isLocked = true))

            assertThrows(IllegalStateException::class.java) {
                runBlocking { LocalLedgerRepository(db).postCustomerReceipt(receiptDraft("receipt-locked", "locked-receipt-ref")) }
            }

            assertEquals(4L, dao.localVoucherCounter("receipt-locked", "26-27", "RCV")?.nextNumber)
            assertEquals(0, dao.localLedgerVoucherCountForType("receipt-locked", "party_receipt"))
            assertTrue(dao.localLedgerVoucher("receipt-locked", "locked-receipt-ref") == null)
            assertTrue(dao.localCustomerReceipt("receipt-locked", "locked-receipt-ref") == null)
            assertTrue(dao.localLedgerLines("receipt-locked", "locked-receipt-ref").isEmpty())
        } finally {
            db.close()
        }
    }

    @Test
    fun localReceiptAllocationPolicyKeepsUnappliedRemainderAsCustomerAdvance() {
        val draft = receiptDraft("receipt-local", "partial-allocation")
            .copy(amountPaise = 10_000L, allocations = listOf(PartyTransactionPolicy.InvoiceAllocation("sale-1", 6_000L)))
        val lines = LocalCustomerReceiptPolicy.build(draft, setOf("1000", "1100", "2010"))

        assertEquals(10_000L, lines.single { it.accountCode == "1000" }.debitPaise)
        assertEquals(6_000L, lines.single { it.accountCode == "1100" }.creditPaise)
        assertEquals(4_000L, lines.single { it.accountCode == "2010" }.creditPaise)
        assertEquals(lines.sumOf { it.debitPaise }, lines.sumOf { it.creditPaise })
    }

    private fun receiptDraft(scope: String, clientRef: String) = LocalCustomerReceiptDraft(
        scope = scope,
        clientRef = clientRef,
        amountPaise = 1_250L,
        date = "2026-12-20",
        mode = "cash",
        narration = "On-account receipt",
        actorUserId = 7,
        partyId = 51,
        partyName = "Customer A",
        paymentInSeries = "RCV",
        financialYearStart = "04-01",
        linkPaymentsToInvoicesEnabled = false,
        postedAtMillis = 1_000L,
    )

    private fun creditSale(scope: String, ref: String, number: String, total: Long, partyId: Int) =
        LocalSaleDocumentEntity(
            scope = scope,
            clientRef = ref,
            businessDate = "2026-12-19",
            documentNumber = number,
            totalPaise = total,
            paymentMode = "credit",
            partyId = partyId.toString(),
            sourceJson = "{}",
            calculationJson = "{}",
            createdAtMillis = 10L,
        )
}
