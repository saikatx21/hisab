package com.example.pos.ledger

import com.example.pos.data.CachedPartyEntity
import com.example.pos.data.LocalBootstrapStateEntity
import com.example.pos.data.LocalFifoLotEntity
import com.example.pos.data.LocalGrnEntity
import com.example.pos.data.LocalGrnLineEntity
import com.example.pos.data.LocalGrnRemoteLotMappingEntity
import com.example.pos.data.LocalGrnSyncOutboxEntity
import com.example.pos.data.LocalGrnCostReconciliationEntity
import com.example.pos.data.LocalLedgerAccountEntity
import com.example.pos.data.LocalPurchaseGrnMatchEntity
import com.example.pos.data.LocalPurchaseInvoiceEntity
import com.example.pos.data.LocalShopSnapshotEntity
import com.example.pos.data.PosDb
import com.example.pos.data.ProductEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class LocalPurchaseDebitNotePostingRepositoryTest {
    @Test fun mirrorsLinkedReturnStockFifoGstLedgerAndExactRetry() = runBlocking {
        val db = PosDb.open(RuntimeEnvironment.getApplication(), "local-purchase-debit-note.db")
        val scope = "company-return"
        try {
            seed(db, scope)
            val repository = LocalPurchaseDebitNotePostingRepository(db)
            val draft = draft(scope)
            val receipt = receipt(scope)
            assertEquals(LocalPurchaseDebitNotePrepareResult.PREPARED, repository.prepare(draft))
            assertEquals(listOf(draft), repository.pendingDrafts(scope))
            assertEquals(1, db.dao().pendingLocalPurchaseDebitNoteCount(scope))
            assertEquals(LocalPurchaseDebitNotePostResult.POSTED, repository.complete(draft, receipt))
            assertEquals(LocalPurchaseDebitNotePostResult.ALREADY_POSTED, repository.complete(draft, receipt))

            val dao = db.dao()
            assertEquals(0, dao.pendingLocalPurchaseDebitNoteCount(scope))
            assertEquals(1_000L, dao.product("tea")?.stockMilli)
            assertEquals(1_000L, dao.localFifoLot(scope, 10L)?.qtyRemainingMilli)
            assertEquals(333L, dao.localFifoLot(scope, 10L)?.costRemainingPaise)
            assertEquals(1_000L, dao.localPurchaseReturnedQuantity(scope, 90L))
            val note = requireNotNull(dao.localPurchaseDebitNote(scope, draft.clientRef))
            assertEquals("verified", note.state)
            assertEquals("DN/26-27/0001", note.remoteDebitNoteNumber)
            assertEquals(393L, note.totalPaise)
            assertEquals(393L, dao.localLedgerVoucher(scope, draft.clientRef)?.totalPaise)
            assertEquals(
                LocalPurchaseDebitNotePolicy.voucherLines(
                    listOf(LocalPurchaseDebitNoteLineAmounts(1, 333, 30, 30, 0, 333)),
                    setOf("2000", "1200", "1300", "1310", "1320"),
                ),
                dao.localLedgerLines(scope, draft.clientRef).map {
                    LocalJournalLine(it.accountCode, it.debitPaise, it.creditPaise)
                },
            )
            assertEquals(1, dao.localPurchaseDebitNoteLines(scope, draft.clientRef).size)
        } finally {
            db.close()
        }
    }

    @Test fun rejectsWorkerLotCostMismatchWithoutChangingLocalStockOrLedger() = runBlocking {
        val db = PosDb.open(RuntimeEnvironment.getApplication(), "local-purchase-debit-note-mismatch.db")
        val scope = "company-return-mismatch"
        try {
            seed(db, scope)
            val repository = LocalPurchaseDebitNotePostingRepository(db)
            val draft = draft(scope)
            repository.prepare(draft)
            val originalReceipt = receipt(scope)
            val alteredReceipt = originalReceipt.copy(
                lines = listOf(originalReceipt.lines.single().copy(
                    allocations = listOf(LocalPurchaseDebitNoteAllocation(10L, 900L, 1_000L, 332L)),
                    stockCostPaise = 332L,
                )),
                stockCostPaise = 332L,
                voucherLines = listOf(
                    LocalJournalLine("2000", 393L, 0L),
                    LocalJournalLine("1200", 0L, 332L),
                    LocalJournalLine("1300", 0L, 30L),
                    LocalJournalLine("1310", 0L, 30L),
                ),
            )
            assertThrows(IllegalArgumentException::class.java) { runBlocking { repository.complete(draft, alteredReceipt) } }
            assertEquals(2_000L, db.dao().product("tea")?.stockMilli)
            assertEquals(2_000L, db.dao().localFifoLot(scope, 10L)?.qtyRemainingMilli)
            assertEquals(666L, db.dao().localFifoLot(scope, 10L)?.costRemainingPaise)
            assertEquals(null, db.dao().localLedgerVoucher(scope, draft.clientRef))
            assertEquals(1, db.dao().pendingLocalPurchaseDebitNoteCount(scope))
        } finally {
            db.close()
        }
    }

    @Test fun partialInvoiceLayerReturnUsesExactWorkerRangeCostOnSharedGrnLot() = runBlocking {
        val db = PosDb.open(RuntimeEnvironment.getApplication(), "local-purchase-debit-note-partial-layer.db")
        val scope = "company-return-partial-layer"
        try {
            seed(db, scope, partialLayer = true)
            val draft = draft(scope)
            val receipt = receipt(scope, partialLayer = true)
            val repository = LocalPurchaseDebitNotePostingRepository(db)
            assertEquals(LocalPurchaseDebitNotePrepareResult.PREPARED, repository.prepare(draft))
            assertEquals(LocalPurchaseDebitNotePostResult.POSTED, repository.complete(draft, receipt))
            assertEquals(1_000L, db.dao().product("tea")?.stockMilli)
            assertEquals(1_000L, db.dao().localFifoLot(scope, 10L)?.qtyRemainingMilli)
            assertEquals(333L, db.dao().localFifoLot(scope, 10L)?.costRemainingPaise)
            assertEquals(1_000L, db.dao().localPurchaseReturnedQuantity(scope, 90L))
        } finally {
            db.close()
        }
    }

    private fun draft(scope: String) = LocalPurchaseDebitNoteDraft(
        scope = scope,
        clientRef = "return-1",
        remotePurchaseId = 70L,
        purchaseClientRef = "invoice-1",
        businessDate = "2026-12-28",
        reason = "wrong_item",
        actorUserId = 9,
        createdAtMillis = 2_000L,
        lines = listOf(LocalPurchaseDebitNoteLineDraft(90L, 1)),
    )

    private fun receipt(scope: String, partialLayer: Boolean = false): LocalPurchaseDebitNoteReceipt {
        val layerQuantity = if (partialLayer) 1_000L else 2_000L
        val layerTaxable = if (partialLayer) 333L else 666L
        val layerTax = if (partialLayer) 30L else 60L
        val layerCost = if (partialLayer) 333L else 666L
        val match = LocalPurchaseGrnMatchEntity(
            scope = scope,
            purchaseClientRef = "invoice-1",
            lineNumber = 1,
            remotePurchaseLineId = 90L,
            grnClientRef = "grn-1",
            grnLineNumber = 1,
            productId = "tea",
            invoiceTaxablePaise = layerTaxable,
            invoiceCgstPaise = layerTax,
            invoiceSgstPaise = layerTax,
            invoiceIgstPaise = 0L,
            matchedQuantityMilli = layerQuantity,
            matchedStartQuantityMilli = if (partialLayer) 1_000L else 0L,
            matchedOnHandQuantityMilli = layerQuantity,
            provisionalCostPaise = layerCost,
            invoiceCostPaise = layerCost,
            inventoryVariancePaise = 0L,
            cogsVariancePaise = 0L,
        )
        return LocalPurchaseDebitNoteReceipt(
            clientRef = "return-1",
            debitNoteNumber = "DN/26-27/0001",
            remotePurchaseId = 70L,
            purchaseClientRef = "invoice-1",
            businessDate = "2026-12-28",
            reason = "wrong_item",
            taxablePaise = if (partialLayer) 333L else 333L,
            cgstPaise = 30L,
            sgstPaise = 30L,
            igstPaise = 0L,
            stockCostPaise = 333L,
            totalPaise = 393L,
            lines = listOf(
                LocalPurchaseDebitNoteReturnedLine(
                    remoteLineId = 800L,
                    remotePurchaseLineId = 90L,
                    purchaseMatch = match,
                    quantityMilli = 1_000L,
                    taxablePaise = 333L,
                    cgstPaise = 30L,
                    sgstPaise = 30L,
                    igstPaise = 0L,
                    stockCostPaise = 333L,
                    allocations = listOf(LocalPurchaseDebitNoteAllocation(10L, 900L, 1_000L, 333L)),
                ),
            ),
            voucherLines = listOf(
                LocalJournalLine("2000", 393L, 0L),
                LocalJournalLine("1200", 0L, 333L),
                LocalJournalLine("1300", 0L, 30L),
                LocalJournalLine("1310", 0L, 30L),
            ),
        )
    }

    private suspend fun seed(db: PosDb, scope: String, partialLayer: Boolean = false) {
        val dao = db.dao()
        val matchQuantity = if (partialLayer) 1_000L else 2_000L
        val matchTaxable = if (partialLayer) 333L else 666L
        val matchTax = if (partialLayer) 30L else 60L
        dao.upsertLocalBootstrapState(LocalBootstrapStateEntity(scope, true, 1_000L))
        dao.upsertLocalShopSnapshot(LocalShopSnapshotEntity(scope, scope, "{}", 1_000L))
        dao.upsertCompanyParties(listOf(CachedPartyEntity(scope, 4, "SUP-4", "Supplier", "supplier", null, null, null, null)))
        dao.replaceCatalogWhenLocalSalesAreClear(scope, listOf(ProductEntity("tea", "Tea", 1_000, 2_000L, "good")))
        dao.insertLocalLedgerAccounts(
            listOf("2000", "1200", "1300", "1310", "1320").map { code ->
                LocalLedgerAccountEntity(scope, code, "Account $code", if (code == "2000") "liability" else "asset")
            },
        )
        dao.insertLocalGrn(LocalGrnEntity(scope, "grn-1", 4, "2026-12-25", "GRN/26-27/1", "{}", 666L, 8, 1_000L))
        dao.upsertLocalFifoLots(listOf(LocalFifoLotEntity(scope, 10L, "tea", null, 2_000L, 666L, "2026-12-25 10:00:00")))
        dao.insertLocalGrnLines(
            listOf(LocalGrnLineEntity(scope, "grn-1", 1, "tea", 2_000L, 333L, 666L, "approved_po", false, 10L)),
        )
        dao.insertLocalGrnSyncOutbox(LocalGrnSyncOutboxEntity(scope, "grn-1"))
        dao.insertLocalGrnRemoteLotMappings(listOf(LocalGrnRemoteLotMappingEntity(scope, "grn-1", 1, 10L, 900L, "tea")))
        dao.insertLocalGrnCostReconciliation(
            LocalGrnCostReconciliationEntity(scope, "grn-1", 1, 333L, 666L, "PO/1", false, false, false, 2_000L, 666L, 1_650L),
        )
        dao.verifyLocalGrnSync(scope, "grn-1", 80L, 1_700L)
        dao.insertLocalPurchaseInvoice(
            LocalPurchaseInvoiceEntity(
                scope = scope,
                clientRef = "invoice-1",
                supplierId = 4,
                businessDate = "2026-12-27",
                supplierInvoiceNo = "SUP-1",
                taxablePaise = matchTaxable,
                sourceJson = "{}",
                actorUserId = 8,
                createdAtMillis = 1_800L,
            ),
        )
        if (partialLayer) {
            dao.insertLocalPurchaseInvoice(
                LocalPurchaseInvoiceEntity(
                    scope = scope,
                    clientRef = "invoice-previous",
                    supplierId = 4,
                    businessDate = "2026-12-26",
                    supplierInvoiceNo = "SUP-0",
                    taxablePaise = 333L,
                    sourceJson = "{}",
                    actorUserId = 8,
                    createdAtMillis = 1_700L,
                ),
            )
            dao.verifyLocalPurchaseInvoice(scope, "invoice-previous", 69L, 393L)
        }
        dao.verifyLocalPurchaseInvoice(scope, "invoice-1", 70L, matchTaxable + matchTax * 2L)
        dao.insertLocalPurchaseGrnMatches(
            buildList {
                if (partialLayer) {
                    add(
                        LocalPurchaseGrnMatchEntity(
                            scope = scope,
                            purchaseClientRef = "invoice-previous",
                            lineNumber = 1,
                            remotePurchaseLineId = 89L,
                            grnClientRef = "grn-1",
                            grnLineNumber = 1,
                            productId = "tea",
                            invoiceTaxablePaise = 333L,
                            invoiceCgstPaise = 30L,
                            invoiceSgstPaise = 30L,
                            invoiceIgstPaise = 0L,
                            matchedQuantityMilli = 1_000L,
                            matchedStartQuantityMilli = 0L,
                            matchedOnHandQuantityMilli = 1_000L,
                            provisionalCostPaise = 333L,
                            invoiceCostPaise = 333L,
                            inventoryVariancePaise = 0L,
                            cogsVariancePaise = 0L,
                        ),
                    )
                }
                add(LocalPurchaseGrnMatchEntity(
                    scope = scope,
                    purchaseClientRef = "invoice-1",
                    lineNumber = 1,
                    remotePurchaseLineId = 90L,
                    grnClientRef = "grn-1",
                    grnLineNumber = 1,
                    productId = "tea",
                    invoiceTaxablePaise = matchTaxable,
                    invoiceCgstPaise = matchTax,
                    invoiceSgstPaise = matchTax,
                    invoiceIgstPaise = 0L,
                    matchedQuantityMilli = matchQuantity,
                    matchedStartQuantityMilli = if (partialLayer) 1_000L else 0L,
                    matchedOnHandQuantityMilli = matchQuantity,
                    provisionalCostPaise = if (partialLayer) 333L else 666L,
                    invoiceCostPaise = if (partialLayer) 333L else 666L,
                    inventoryVariancePaise = 0L,
                    cogsVariancePaise = 0L,
                ))
            },
        )
    }
}
