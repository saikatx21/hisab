package com.example.pos.ledger

import com.example.pos.data.CachedPartyEntity
import com.example.pos.data.LocalBootstrapStateEntity
import com.example.pos.data.LocalLedgerAccountEntity
import com.example.pos.data.LocalFifoLotEntity
import com.example.pos.data.LocalGrnEntity
import com.example.pos.data.LocalGrnLineEntity
import com.example.pos.data.LocalPurchaseInvoiceEntity
import com.example.pos.data.LocalPurchaseGrnMatchEntity
import com.example.pos.data.LocalSaleDocumentEntity
import com.example.pos.data.LocalSaleFifoAllocationEntity
import com.example.pos.data.LocalPurchaseOrderEntity
import com.example.pos.data.LocalPurchaseOrderLineEntity
import com.example.pos.data.LocalShopSnapshotEntity
import com.example.pos.data.LocalVoucherCounterEntity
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
class LocalGrnPostingRepositoryTest {
    @Test fun approvedPoReceiptPostsStockFifoBalancedAccrualAndSequentialNumberAtomically() = runBlocking {
        val db = PosDb.open(RuntimeEnvironment.getApplication(), "local-grn-approved-po.db")
        val scope = "company-grn-po"
        val draft = LocalGrnPostingDraft(
            scope = scope,
            clientRef = "grn-po-1",
            supplierId = 4,
            businessDate = "2026-12-18",
            createdAtMillis = 2_000L,
            actorUserId = 9,
            lines = listOf(LocalGrnLineDraft("po-1", 1, 2_500L)),
        )
        try {
            seed(db, scope, quantityMilli = 5_000L, unitPricePaise = 8_100L)
            val dao = db.dao()
            val repository = LocalGrnPostingRepository(db)

            assertEquals(LocalGrnPostResult.POSTED, repository.post(draft))
            assertEquals(LocalGrnPostResult.ALREADY_POSTED, repository.post(draft))
            assertThrows(LocalGrnIdentityConflict::class.java) {
                runBlocking { repository.post(draft.copy(lines = listOf(LocalGrnLineDraft("po-1", 1, 2_000L)))) }
            }

            val grn = requireNotNull(dao.localGrn(scope, draft.clientRef))
            assertEquals("GRN/26-27/0001", grn.documentNumber)
            assertEquals(20_250L, grn.totalCostPaise)
            assertEquals("pending", dao.localGrnSyncOutbox(scope, draft.clientRef)?.state)
            assertEquals(1, dao.unverifiedLocalGrnSyncCount(scope))
            assertEquals(2_500L, dao.product("tea")?.stockMilli)
            val lot = dao.allLocalFifoLots(scope).single()
            assertEquals(2_500L, lot.qtyRemainingMilli)
            assertEquals(20_250L, lot.costRemainingPaise)
            assertEquals(false, lot.costPending)
            val grnLine = dao.localGrnLines(scope, draft.clientRef).single()
            assertEquals("approved_po", grnLine.costSource)
            assertEquals("po-1", grnLine.purchaseOrderId)
            assertEquals(1, grnLine.purchaseOrderLineNumber)
            val voucher = requireNotNull(dao.localLedgerVoucher(scope, draft.clientRef))
            assertEquals("grn_accrual", voucher.type)
            assertEquals(20_250L, voucher.totalPaise)
            assertEquals(
                listOf(
                    LocalJournalLine("1200", 20_250L, 0L),
                    LocalJournalLine("2000", 0L, 20_250L),
                ),
                dao.localLedgerLines(scope, draft.clientRef).map {
                    LocalJournalLine(it.accountCode, it.debitPaise, it.creditPaise)
                },
            )
            assertEquals(2L, dao.localVoucherCounter(scope, "26-27", "GRN")?.nextNumber)
            assertEquals(false, dao.replaceFifoLotSnapshotWhenPostingHasNotStarted(scope, emptyList()))
            assertEquals(false, dao.replaceCatalogWhenLocalSalesAreClear(scope, emptyList()))
        } finally {
            db.close()
        }
    }

    @Test fun refusesOverReceiptBeforeChangingStockNumberOrLedger() = runBlocking {
        val db = PosDb.open(RuntimeEnvironment.getApplication(), "local-grn-over-receipt.db")
        val scope = "company-grn-over"
        try {
            seed(db, scope, quantityMilli = 2_000L, unitPricePaise = 8_100L)
            val repository = LocalGrnPostingRepository(db)
            val first = LocalGrnPostingDraft(
                scope, "grn-first", 4, "2026-12-18", 2_000L, 9,
                listOf(LocalGrnLineDraft("po-1", 1, 1_500L)),
            )
            assertEquals(LocalGrnPostResult.POSTED, repository.post(first))

            val over = first.copy(clientRef = "grn-over", lines = listOf(LocalGrnLineDraft("po-1", 1, 1_000L)))
            assertThrows(IllegalArgumentException::class.java) { runBlocking { repository.post(over) } }
            val dao = db.dao()
            assertEquals(null, dao.localGrn(scope, over.clientRef))
            assertEquals(null, dao.localLedgerVoucher(scope, over.clientRef))
            assertEquals(1_500L, dao.product("tea")?.stockMilli)
            assertEquals(1_500L, dao.allLocalFifoLots(scope).sumOf { it.qtyRemainingMilli })
            assertEquals(2L, dao.localVoucherCounter(scope, "26-27", "GRN")?.nextNumber)

            val approvedOverReceipt = over.copy(
                clientRef = "grn-over-owner-approved",
                lines = listOf(
                    LocalGrnLineDraft(
                        quantityMilli = 1_000L,
                        purchaseOrderId = "po-1",
                        purchaseOrderLineNumber = 1,
                        allowOverReceipt = true,
                        ownerApprovalReason = "Supplier delivered additional goods",
                    ),
                ),
            )
            assertEquals(LocalGrnPostResult.POSTED, repository.post(approvedOverReceipt))
            val approvedLine = dao.localGrnLines(scope, approvedOverReceipt.clientRef).single()
            assertEquals(true, approvedLine.overReceiptApproved)
            assertEquals(9, approvedLine.overReceiptApproverUserId)
            assertEquals("Supplier delivered additional goods", approvedLine.ownerApprovalReason)
            assertEquals(2_500L, dao.product("tea")?.stockMilli)
            assertEquals(3L, dao.localVoucherCounter(scope, "26-27", "GRN")?.nextNumber)
        } finally {
            db.close()
        }
    }

    @Test fun deliveryDocumentSourceRequiresOwnerEvidenceAndPostsResolvedCost() = runBlocking {
        val db = PosDb.open(RuntimeEnvironment.getApplication(), "local-grn-delivery-cost.db")
        val scope = "company-grn-delivery"
        try {
            seed(db, scope, quantityMilli = 0L, unitPricePaise = 0L, includePo = false)
            val draft = LocalGrnPostingDraft(
                scope, "grn-delivery", 4, "2026-12-18", 3_000L, 9,
                listOf(
                    LocalGrnLineDraft(
                        quantityMilli = 2_500L,
                        productId = "tea",
                        deliveryDocumentRef = "DC/SUP-4/28",
                        deliveryUnitCostPaise = 8_100L,
                        deliveryPriceApproved = true,
                        ownerApprovalReason = "Matched supplier delivery document",
                    ),
                ),
            )
            val dao = db.dao()
            val repository = LocalGrnPostingRepository(db)

            assertEquals(LocalGrnPostResult.POSTED, repository.post(draft))
            val grnLine = dao.localGrnLines(scope, draft.clientRef).single()
            assertEquals("delivery_document", grnLine.costSource)
            assertEquals("DC/SUP-4/28", grnLine.sourceDocumentRef)
            assertEquals(8_100L, grnLine.unitCostPaise)
            assertEquals(20_250L, grnLine.totalCostPaise)
            assertEquals(true, grnLine.ownerApproved)
            assertEquals("Matched supplier delivery document", grnLine.ownerApprovalReason)
            assertEquals(20_250L, dao.localLedgerVoucher(scope, draft.clientRef)?.totalPaise)

            val unapproved = draft.copy(
                clientRef = "grn-delivery-unapproved",
                lines = listOf(draft.lines.single().copy(deliveryPriceApproved = false, ownerApprovalReason = null)),
            )
            assertThrows(IllegalArgumentException::class.java) { runBlocking { repository.post(unapproved) } }
            assertEquals(null, dao.localGrn(scope, unapproved.clientRef))
        } finally {
            db.close()
        }
    }

    @Test fun cachedLastApprovedInvoiceIsEstimatedAndOwnerApproved() = runBlocking {
        val db = PosDb.open(RuntimeEnvironment.getApplication(), "local-grn-last-invoice-cost.db")
        val scope = "company-grn-last-invoice"
        try {
            seed(db, scope, quantityMilli = 0L, unitPricePaise = 0L, includePo = false)
            val dao = db.dao()
            dao.insertLocalGrn(
                LocalGrnEntity(scope, "historical-grn", 4, "2026-10-20", "GRN/26-27/OLD", "{}", 10_000L, 8, 4_000L),
            )
            dao.upsertLocalFifoLots(
                listOf(LocalFifoLotEntity(scope, 100L, "tea", null, 5_000L, 10_000L, "2026-10-20 09:00:00")),
            )
            dao.insertLocalGrnLines(
                listOf(LocalGrnLineEntity(scope, "historical-grn", 1, "tea", 5_000L, 2_000L, 10_000L, "approved_po", false, 100L)),
            )
            dao.insertLocalPurchaseInvoice(
                LocalPurchaseInvoiceEntity(
                    scope = scope,
                    clientRef = "invoice-historical",
                    supplierId = 4,
                    businessDate = "2026-10-21",
                    supplierInvoiceNo = "SUP-INV-26",
                    taxablePaise = 10_000L,
                    sourceJson = "{}",
                    actorUserId = 8,
                    createdAtMillis = 2_500L,
                ),
            )
            dao.verifyLocalPurchaseInvoice(scope, "invoice-historical", 70L, 11_800L)
            dao.insertLocalPurchaseGrnMatches(
                listOf(
                    LocalPurchaseGrnMatchEntity(
                        scope = scope,
                        purchaseClientRef = "invoice-historical",
                        lineNumber = 1,
                        remotePurchaseLineId = 90L,
                        grnClientRef = "historical-grn",
                        grnLineNumber = 1,
                        productId = "tea",
                        invoiceTaxablePaise = 10_000L,
                        invoiceCgstPaise = 900L,
                        invoiceSgstPaise = 900L,
                        invoiceIgstPaise = 0L,
                        matchedQuantityMilli = 5_000L,
                        matchedOnHandQuantityMilli = 5_000L,
                        provisionalCostPaise = 10_000L,
                        invoiceCostPaise = 10_000L,
                        inventoryVariancePaise = 0L,
                        cogsVariancePaise = 0L,
                    ),
                ),
            )
            val draft = LocalGrnPostingDraft(
                scope, "grn-last-invoice", 4, "2026-12-18", 3_000L, 9,
                listOf(
                    LocalGrnLineDraft(
                        quantityMilli = 1_500L,
                        productId = "tea",
                        lastInvoicePriceApproved = true,
                        ownerApprovalReason = "Approved latest locally verified supplier invoice estimate",
                    ),
                ),
            )

            assertEquals(LocalGrnPostResult.POSTED, LocalGrnPostingRepository(db).post(draft))
            val line = dao.localGrnLines(scope, draft.clientRef).single()
            assertEquals("last_approved_invoice", line.costSource)
            assertEquals("SUP-INV-26", line.sourceDocumentRef)
            assertEquals(2_000L, line.unitCostPaise)
            assertEquals(3_000L, line.totalCostPaise)
            assertEquals(true, line.ownerApproved)
            val receipt = requireNotNull(dao.localGrn(scope, draft.clientRef))
            val remoteLot = com.example.pos.net.PosApi.RemoteGrnLot(
                lineNumber = 1,
                productId = "tea",
                unitCostPaise = 2_500L,
                totalCostPaise = 3_750L,
                costSource = "last_approved_invoice",
                costPending = false,
                sourceDocumentRef = "SUP-INV/REMOTE",
                estimated = true,
                ownerApproved = true,
                allowPendingSale = false,
                remoteLotId = 500L,
                remainingQuantityMilli = 1_500L,
                remainingCostPaise = 3_750L,
            )
            val reconciler = LocalGrnPostingRepository(db)
            reconciler.reconcileWorkerCosts(receipt, dao.localGrnLines(scope, draft.clientRef), listOf(remoteLot))
            assertEquals(3_750L, dao.localFifoLot(scope, line.lotId)?.costRemainingPaise)
            val evidence = requireNotNull(dao.localGrnCostReconciliation(scope, draft.clientRef, 1))
            assertEquals(2_500L, evidence.remoteUnitCostPaise)
            assertEquals("SUP-INV/REMOTE", evidence.sourceDocumentRef)
            assertEquals(750L, dao.localLedgerVoucher(scope, reconciliationRef(scope, draft.clientRef, 1))?.totalPaise)
            assertEquals("grn_cost_reconciliation", dao.localLedgerVoucher(scope, reconciliationRef(scope, draft.clientRef, 1))?.type)
            reconciler.reconcileWorkerCosts(receipt, dao.localGrnLines(scope, draft.clientRef), listOf(remoteLot))
            assertEquals(750L, dao.localLedgerVoucher(scope, reconciliationRef(scope, draft.clientRef, 1))?.totalPaise)
        } finally {
            db.close()
        }
    }

    @Test fun lastInvoiceCostMismatchAfterLocalSaleDoesNotRewriteCogsOrFifo() = runBlocking {
        val db = PosDb.open(RuntimeEnvironment.getApplication(), "local-grn-last-invoice-sold-mismatch.db")
        val scope = "company-grn-last-invoice-sold"
        try {
            seed(db, scope, quantityMilli = 0L, unitPricePaise = 0L, includePo = false)
            val dao = db.dao()
            dao.insertLocalGrn(
                LocalGrnEntity(scope, "historical-grn", 4, "2026-10-20", "GRN/26-27/OLD", "{}", 10_000L, 8, 4_000L),
            )
            dao.upsertLocalFifoLots(listOf(LocalFifoLotEntity(scope, 100L, "tea", null, 5_000L, 10_000L, "2026-10-20 09:00:00")))
            dao.insertLocalGrnLines(listOf(LocalGrnLineEntity(scope, "historical-grn", 1, "tea", 5_000L, 2_000L, 10_000L, "approved_po", false, 100L)))
            dao.insertLocalPurchaseInvoice(
                LocalPurchaseInvoiceEntity(scope, "invoice-historical", supplierId = 4, businessDate = "2026-10-21",
                    supplierInvoiceNo = "SUP-INV-26", taxablePaise = 10_000L, sourceJson = "{}", actorUserId = 8, createdAtMillis = 2_500L),
            )
            dao.verifyLocalPurchaseInvoice(scope, "invoice-historical", 70L, 11_800L)
            dao.insertLocalPurchaseGrnMatches(
                listOf(
                    LocalPurchaseGrnMatchEntity(
                        scope = scope,
                        purchaseClientRef = "invoice-historical",
                        lineNumber = 1,
                        remotePurchaseLineId = 90L,
                        matchedStartQuantityMilli = 0L,
                        grnClientRef = "historical-grn",
                        grnLineNumber = 1,
                        productId = "tea",
                        invoiceTaxablePaise = 10_000L,
                        invoiceCgstPaise = 900L,
                        invoiceSgstPaise = 900L,
                        invoiceIgstPaise = 0L,
                        matchedQuantityMilli = 5_000L,
                        matchedOnHandQuantityMilli = 5_000L,
                        provisionalCostPaise = 10_000L,
                        invoiceCostPaise = 10_000L,
                        inventoryVariancePaise = 0L,
                        cogsVariancePaise = 0L,
                    ),
                ),
            )
            val draft = LocalGrnPostingDraft(scope, "grn-last-invoice-sold", 4, "2026-12-18", 3_000L, 9,
                listOf(LocalGrnLineDraft(1_500L, productId = "tea", lastInvoicePriceApproved = true, ownerApprovalReason = "Owner approved cached invoice")))
            val repository = LocalGrnPostingRepository(db)
            repository.post(draft)
            val line = dao.localGrnLines(scope, draft.clientRef).single()
            dao.insertLocalSaleDocument(LocalSaleDocumentEntity(scope, "sale-on-estimate", "2026-12-19", "INV/26-27/1", 10_000L, "cash", null, "{}", "{}", 3_100L))
            dao.insertLocalSaleFifoAllocations(listOf(LocalSaleFifoAllocationEntity(scope, "sale-on-estimate", 1, 0, line.lotId, 500L, 1_000L)))
            val remote = com.example.pos.net.PosApi.RemoteGrnLot(1, "tea", 2_500L, 3_750L, "last_approved_invoice", false,
                "SUP-INV/REMOTE", true, true, false, 500L, 1_500L, 3_750L)

            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { repository.reconcileWorkerCosts(requireNotNull(dao.localGrn(scope, draft.clientRef)), listOf(line), listOf(remote)) }
            }
            assertEquals(3_000L, dao.localFifoLot(scope, line.lotId)?.costRemainingPaise)
            assertEquals(null, dao.localGrnCostReconciliation(scope, draft.clientRef, 1))
        } finally {
            db.close()
        }
    }

    @Test fun costPendingRequiresOwnerAndPendingSaleOptInIsScopedToThatLot(): Unit = runBlocking {
        val db = PosDb.open(RuntimeEnvironment.getApplication(), "local-grn-cost-pending.db")
        val scope = "company-grn-pending-cost"
        try {
            seed(db, scope, quantityMilli = 0L, unitPricePaise = 0L, includePo = false)
            val base = LocalGrnPostingDraft(
                scope, "grn-pending-cost", 4, "2026-12-18", 3_000L, 9,
                listOf(
                    LocalGrnLineDraft(
                        quantityMilli = 1_000L,
                        productId = "tea",
                        costPendingApproved = true,
                        ownerApprovalReason = "Supplier invoice not yet received",
                    ),
                ),
            )
            val dao = db.dao()
            val repository = LocalGrnPostingRepository(db)
            assertEquals(LocalGrnPostResult.POSTED, repository.post(base))
            val line = dao.localGrnLines(scope, base.clientRef).single()
            assertEquals("cost_pending", line.costSource)
            assertEquals(true, line.costPending)
            assertEquals(true, dao.allLocalFifoLots(scope).single().costPending)
            assertEquals(0L, line.totalCostPaise)
            assertEquals(null, dao.localLedgerVoucher(scope, base.clientRef))
            assertEquals(emptyList<Long>(), dao.localGrnPendingSaleOverrideLotIds(scope))

            val allowed = base.copy(
                clientRef = "grn-pending-cost-approved-sale",
                lines = listOf(base.lines.single().copy(allowPendingCostSale = true)),
            )
            assertEquals(LocalGrnPostResult.POSTED, repository.post(allowed))
            assertEquals(listOf(2L), dao.localGrnPendingSaleOverrideLotIds(scope))

            val invalid = base.copy(
                clientRef = "grn-pending-cost-unapproved-sale",
                lines = listOf(base.lines.single().copy(costPendingApproved = false, allowPendingCostSale = true)),
            )
            assertThrows(IllegalArgumentException::class.java) { runBlocking { repository.post(invalid) } }
        } finally {
            db.close()
        }
    }

    private suspend fun seed(db: PosDb, scope: String, quantityMilli: Long, unitPricePaise: Long, includePo: Boolean = true) {
        val dao = db.dao()
        dao.upsertLocalBootstrapState(LocalBootstrapStateEntity(scope, true, 1_000L))
        dao.replaceCatalogWhenLocalSalesAreClear(scope, listOf(ProductEntity("tea", "Tea", 12_000, 0L, "good", unit = "KG")))
        dao.upsertLocalShopSnapshot(
            LocalShopSnapshotEntity(
                scope = scope,
                companyId = scope,
                settingsJson = "{\"financial_year_start\":\"04-01\",\"offline_invoice_series\":\"INV\"}",
                capturedAtMillis = 1_000L,
            ),
        )
        dao.upsertCompanyParties(
            listOf(CachedPartyEntity(scope, 4, "SUP-4", "Supplier", "supplier", null, null, null, null)),
        )
        dao.insertLocalLedgerAccounts(
            listOf(
                LocalLedgerAccountEntity(scope, "1200", "Inventory", "asset"),
                LocalLedgerAccountEntity(scope, "2000", "Sundry Creditors", "liability"),
            ),
        )
        if (includePo) {
            dao.insertLocalPurchaseOrder(
                LocalPurchaseOrderEntity(
                scope = scope,
                orderId = "po-1",
                clientRef = "po-ref-1",
                supplierId = 4,
                orderDate = "2026-12-01",
                documentKind = "order",
                documentNumber = "PO/26-27/0001",
                status = "open",
                sourceJson = "{}",
                fetchedAtMillis = 1_000L,
                ),
            )
            dao.insertLocalPurchaseOrderLines(
                listOf(LocalPurchaseOrderLineEntity(scope, "po-1", 1, "tea", "Tea", "KG", quantityMilli, unitPricePaise)),
            )
        }
        dao.insertLocalVoucherCounter(LocalVoucherCounterEntity(scope, "26-27", "INV", 1L))
    }

    private fun reconciliationRef(scope: String, grnClientRef: String, lineNumber: Int): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest("$scope|$grnClientRef|$lineNumber".toByteArray(Charsets.UTF_8))
        return "grn-cost-${digest.joinToString("") { "%02x".format(it) }}"
    }
}
