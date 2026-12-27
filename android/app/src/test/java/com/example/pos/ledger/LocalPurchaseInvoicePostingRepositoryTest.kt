package com.example.pos.ledger

import com.example.pos.data.LocalBootstrapStateEntity
import com.example.pos.data.LocalFifoLotEntity
import com.example.pos.data.LocalGrnEntity
import com.example.pos.data.LocalGrnLineEntity
import com.example.pos.data.LocalGrnRemoteLotMappingEntity
import com.example.pos.data.LocalGrnSyncOutboxEntity
import com.example.pos.data.LocalLedgerAccountEntity
import com.example.pos.data.LocalShopSnapshotEntity
import com.example.pos.data.LocalSaleDocumentEntity
import com.example.pos.data.LocalSaleFifoAllocationEntity
import com.example.pos.data.LocalSaleDocumentEntity
import com.example.pos.data.LocalSaleFifoAllocationEntity
import com.example.pos.data.LocalVoucherCounterEntity
import com.example.pos.data.CachedPartyEntity
import com.example.pos.data.PosDb
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class LocalPurchaseInvoicePostingRepositoryTest {
    @Test fun mirrorsWorkerG2InventoryAndCogsVarianceAndBlocksSaleUntilComplete() = runBlocking {
        val db = PosDb.open(RuntimeEnvironment.getApplication(), "local-purchase-g2-mirror.db")
        val scope = "company-purchase-g2"
        val repo = LocalPurchaseInvoicePostingRepository(db)
        val draft = draft(scope)
        val receipt = receipt()
        try {
            seed(db, scope)
            assertEquals(LocalPurchaseInvoicePrepareResult.PREPARED, repo.prepare(draft))
            assertEquals(1, db.dao().pendingLocalPurchaseInvoiceMirrorCount(scope))
            assertEquals(listOf(draft), repo.pendingDrafts(scope))
            assertEquals(LocalPurchaseInvoicePostResult.POSTED, repo.complete(draft, receipt))
            assertEquals(LocalPurchaseInvoicePrepareResult.ALREADY_POSTED, repo.prepare(draft))
            assertEquals(LocalPurchaseInvoicePostResult.ALREADY_POSTED, repo.complete(draft, receipt))

            val dao = db.dao()
            assertEquals(0, dao.pendingLocalPurchaseInvoiceMirrorCount(scope))
            assertEquals(450L, dao.localFifoLot(scope, 10L)?.costRemainingPaise,
                "only the on-hand half of the 100-paise variance changes the remaining FIFO lot")
            val invoice = requireNotNull(dao.localPurchaseInvoice(scope, draft.clientRef))
            assertEquals("verified", invoice.state)
            assertEquals(70L, invoice.remotePurchaseId)
            assertEquals(900L, invoice.totalPaise)
            assertEquals(1, dao.localPurchaseGrnMatches(scope, draft.clientRef).size)
            val voucher = requireNotNull(dao.localLedgerVoucher(scope, draft.clientRef))
            assertEquals("purchase", voucher.type)
            assertEquals(900L, voucher.totalPaise)
            assertEquals(
                listOf(
                    LocalJournalLine("2000", 800L, 0L),
                    LocalJournalLine("1200", 50L, 0L),
                    LocalJournalLine("5000", 50L, 0L),
                    LocalJournalLine("2000", 0L, 900L),
                ),
                dao.localLedgerLines(scope, draft.clientRef).map { LocalJournalLine(it.accountCode, it.debitPaise, it.creditPaise) },
            )
            assertEquals(1_000L, dao.localGrnInvoicedQuantity(scope, "grn-1", 1))
        } finally {
            db.close()
        }
    }

    @Test fun rejectsLocalAndWorkerOnHandDivergenceWithoutRemovingTheSaleFence() = runBlocking {
        val db = PosDb.open(RuntimeEnvironment.getApplication(), "local-purchase-g2-diverged.db")
        val scope = "company-purchase-g2-diverged"
        val repo = LocalPurchaseInvoicePostingRepository(db)
        val draft = draft(scope)
        try {
            seed(db, scope, localRemainingMilli = 900L)
            repo.prepare(draft)
            assertThrows(IllegalArgumentException::class.java) { runBlocking { repo.complete(draft, receipt()) } }
            assertEquals(1, db.dao().pendingLocalPurchaseInvoiceMirrorCount(scope))
            assertEquals(null, db.dao().localLedgerVoucher(scope, draft.clientRef))
            assertEquals(400L, db.dao().localFifoLot(scope, 10L)?.costRemainingPaise)
        } finally {
            db.close()
        }
    }

    private fun draft(scope: String) = LocalPurchaseInvoiceDraft(
        scope = scope,
        clientRef = "purchase-invoice-1",
        supplierId = 4,
        supplierName = "Supplier",
        supplierGstin = "27ABCDE1234F1Z5",
        businessDate = "2026-12-27",
        supplierInvoiceNo = "SUP-INV-1",
        supplierState = "27",
        paymentMode = "credit",
        taxablePaise = 900L,
        actorUserId = 9,
        createdAtMillis = 2_000L,
        lines = listOf(
            LocalPurchaseInvoiceLineDraft(
                productId = "tea",
                quantityMilli = 2_000L,
                taxablePaise = 900L,
                remoteGrnLineId = 500L,
                grnClientRef = "grn-1",
                grnLineNumber = 1,
                invoicePriceApproved = true,
                invoicePriceApprovalReason = "Approved supplier invoice value",
            ),
        ),
    )

    private fun receipt() = LocalPurchaseInvoiceReceipt(
        remotePurchaseId = 70L,
        supplierId = 4,
        supplierName = "Supplier",
        businessDate = "2026-12-27",
        supplierInvoiceNo = "SUP-INV-1",
        taxablePaise = 900L,
        totalPaise = 900L,
        matches = listOf(
            LocalPurchaseInvoiceMatchDraft(
                remotePurchaseLineId = 600L,
                remoteGrnLineId = 500L,
                grnClientRef = "grn-1",
                grnLineNumber = 1,
                productId = "tea",
                invoiceTaxablePaise = 900L,
                invoiceCgstPaise = 0L,
                invoiceSgstPaise = 0L,
                invoiceIgstPaise = 0L,
                quantityMilli = 2_000L,
                matchedOnHandQuantityMilli = 1_000L,
                provisionalCostPaise = 800L,
                invoiceCostPaise = 900L,
                inventoryVariancePaise = 50L,
                cogsVariancePaise = 50L,
            ),
        ),
        voucherLines = listOf(
            LocalJournalLine("2000", 800L, 0L),
            LocalJournalLine("1200", 50L, 0L),
            LocalJournalLine("5000", 50L, 0L),
            LocalJournalLine("2000", 0L, 900L),
        ),
    )

    private suspend fun seed(db: PosDb, scope: String, localRemainingMilli: Long = 1_000L) {
        val dao = db.dao()
        dao.upsertLocalBootstrapState(LocalBootstrapStateEntity(scope, true, 1_000L))
        dao.upsertLocalShopSnapshot(
            LocalShopSnapshotEntity(scope, scope, "{\"financial_year_start\":\"04-01\",\"offline_invoice_series\":\"INV\"}", 1_000L),
        )
        dao.upsertCompanyParties(listOf(CachedPartyEntity(scope, 4, "SUP-4", "Supplier", "supplier", "27ABCDE1234F1Z5", null, null, null)))
        dao.insertLocalLedgerAccounts(
            listOf(
                LocalLedgerAccountEntity(scope, "1200", "Inventory", "asset"),
                LocalLedgerAccountEntity(scope, "2000", "Sundry Creditors", "liability"),
                LocalLedgerAccountEntity(scope, "5000", "COGS", "expense"),
            ),
        )
        dao.insertLocalGrn(LocalGrnEntity(scope, "grn-1", 4, "2026-12-25", "GRN/26-27/0001", "{}", 800L, 8, 1_500L))
        dao.upsertLocalFifoLots(listOf(LocalFifoLotEntity(scope, 10L, "tea", null, localRemainingMilli, 400L, "2026-12-25 10:00:00")))
        val soldQuantityMilli = 2_000L - localRemainingMilli
        dao.insertLocalSaleDocument(
            LocalSaleDocumentEntity(
                scope = scope,
                clientRef = "sale-before-purchase-invoice",
                businessDate = "2026-12-26",
                documentNumber = "INV/26-27/0001",
                totalPaise = 1_000L,
                paymentMode = "cash",
                partyId = null,
                sourceJson = "{}",
                calculationJson = "{}",
                createdAtMillis = 1_400L,
            ),
        )
        dao.insertLocalSaleFifoAllocations(
            listOf(
                LocalSaleFifoAllocationEntity(
                    scope = scope,
                    clientRef = "sale-before-purchase-invoice",
                    lineNumber = 1,
                    allocationNumber = 0,
                    lotId = 10L,
                    quantityMilli = soldQuantityMilli,
                    costPaise = 400L,
                ),
            ),
        )
        val soldQuantityMilli = 2_000L - localRemainingMilli
        dao.insertLocalSaleDocument(
            LocalSaleDocumentEntity(
                scope = scope,
                clientRef = "sale-before-purchase-invoice",
                businessDate = "2026-12-26",
                documentNumber = "INV/26-27/0001",
                totalPaise = 1_000L,
                paymentMode = "cash",
                partyId = null,
                sourceJson = "{}",
                calculationJson = "{}",
                createdAtMillis = 1_400L,
            ),
        )
        dao.insertLocalSaleFifoAllocations(
            listOf(
                LocalSaleFifoAllocationEntity(
                    scope = scope,
                    clientRef = "sale-before-purchase-invoice",
                    lineNumber = 1,
                    allocationNumber = 0,
                    lotId = 10L,
                    quantityMilli = soldQuantityMilli,
                    costPaise = 400L,
                ),
            ),
        )
        dao.insertLocalGrnLines(
            listOf(
                LocalGrnLineEntity(
                    scope = scope,
                    grnClientRef = "grn-1",
                    lineNumber = 1,
                    productId = "tea",
                    quantityMilli = 2_000L,
                    unitCostPaise = 400L,
                    totalCostPaise = 800L,
                    costSource = "approved_po",
                    costPending = false,
                    lotId = 10L,
                    purchaseOrderId = "po-1",
                    purchaseOrderLineNumber = 1,
                    poUnitPricePaise = 400L,
                ),
            ),
        )
        dao.insertLocalGrnSyncOutbox(LocalGrnSyncOutboxEntity(scope, "grn-1"))
        dao.insertLocalGrnRemoteLotMappings(listOf(LocalGrnRemoteLotMappingEntity(scope, "grn-1", 1, 10L, 900L, "tea")))
        dao.verifyLocalGrnSync(scope, "grn-1", 80L, 1_700L)
        dao.insertLocalVoucherCounter(LocalVoucherCounterEntity(scope, "26-27", "INV", 1L))
    }
}
