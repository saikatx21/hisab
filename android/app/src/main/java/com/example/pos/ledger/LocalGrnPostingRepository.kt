package com.example.pos.ledger

import androidx.room.withTransaction
import com.example.pos.data.LocalFifoLotEntity
import com.example.pos.data.LocalGrnEntity
import com.example.pos.data.LocalGrnLineEntity
import com.example.pos.data.LocalGrnCostReconciliationEntity
import com.example.pos.data.LocalGrnSyncOutboxEntity
import com.example.pos.data.LocalVoucherCounterEntity
import com.example.pos.data.PosDb
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import org.json.JSONArray
import org.json.JSONObject

data class LocalGrnLineDraft(
    val quantityMilli: Long,
    val purchaseOrderId: String? = null,
    val purchaseOrderLineNumber: Int? = null,
    val productId: String? = null,
    val deliveryDocumentRef: String? = null,
    val deliveryUnitCostPaise: Long? = null,
    val deliveryPriceApproved: Boolean = false,
    val lastInvoicePriceApproved: Boolean = false,
    val costPendingApproved: Boolean = false,
    val allowPendingCostSale: Boolean = false,
    val allowOverReceipt: Boolean = false,
    val ownerApprovalReason: String? = null,
) {
    constructor(purchaseOrderId: String, purchaseOrderLineNumber: Int, quantityMilli: Long) :
        this(quantityMilli, purchaseOrderId, purchaseOrderLineNumber)
}

data class LocalGrnPostingDraft(
    val scope: String,
    val clientRef: String,
    val supplierId: Int,
    val businessDate: String,
    val createdAtMillis: Long,
    val actorUserId: Int,
    val lines: List<LocalGrnLineDraft>,
)

enum class LocalGrnPostResult { POSTED, ALREADY_POSTED }

data class LocalGrnLastInvoiceCost(val unitCostPaise: Long, val sourceDocumentRef: String)

class LocalGrnIdentityConflict(clientRef: String) :
    IllegalStateException("GRN client reference was already used with different content: $clientRef")

/** Posts receipt quantity, approved-PO FIFO cost, and the GRN accrual atomically. */
class LocalGrnPostingRepository(private val db: PosDb) {
    suspend fun cachedLastInvoiceCost(scope: String, supplierId: Int, productId: String): LocalGrnLastInvoiceCost? {
        val cost = lastApprovedInvoiceCost(db.dao(), scope, supplierId, productId) ?: return null
        return LocalGrnLastInvoiceCost(cost.first, cost.second)
    }

    /** Stores Worker-authoritative line costs; an estimate delta is posted, never back-edited. */
    suspend fun reconcileWorkerCosts(
        grn: LocalGrnEntity,
        localLines: List<LocalGrnLineEntity>,
        remoteLots: List<com.example.pos.net.PosApi.RemoteGrnLot>,
    ) = db.withTransaction {
        val dao = db.dao()
        require(localLines.isNotEmpty() && localLines.size == remoteLots.size)
        val localByLine = localLines.associateBy { it.lineNumber }
        require(localByLine.size == localLines.size && remoteLots.map { it.lineNumber }.toSet().size == remoteLots.size)
        for (remote in remoteLots) {
            val local = localByLine[remote.lineNumber] ?: error("Worker returned an unknown GRN line")
            require(LocalGrnCostPolicy.totalCostPaise(remote.unitCostPaise, local.quantityMilli) == remote.totalCostPaise)
            require(local.productId == remote.productId && local.costSource == remote.costSource &&
                local.costPending == remote.costPending && local.ownerApproved == remote.ownerApproved &&
                local.allowPendingSale == remote.allowPendingSale &&
                (local.costSource == "last_approved_invoice" || local.sourceDocumentRef == remote.sourceDocumentRef)
            ) { "Worker GRN source identity does not match the locally approved source" }
            require(remote.remainingQuantityMilli == local.quantityMilli &&
                remote.remainingCostPaise == remote.totalCostPaise
            ) { "Worker lot changed before local GRN verification; receipt needs manual reconciliation" }

            val existing = dao.localGrnCostReconciliation(grn.scope, grn.clientRef, local.lineNumber)
            if (existing != null) {
                require(existing.remoteUnitCostPaise == remote.unitCostPaise &&
                    existing.remoteTotalCostPaise == remote.totalCostPaise &&
                    existing.sourceDocumentRef == remote.sourceDocumentRef && existing.estimated == remote.estimated &&
                    existing.ownerApproved == remote.ownerApproved && existing.allowPendingSale == remote.allowPendingSale &&
                    existing.remoteRemainingQuantityMilli == remote.remainingQuantityMilli &&
                    existing.remoteRemainingCostPaise == remote.remainingCostPaise
                ) { "Worker GRN cost changed after its immutable reconciliation was recorded" }
                continue
            }

            val delta = Math.subtractExact(remote.totalCostPaise, local.totalCostPaise)
            if (delta != 0L) {
                require(local.costSource == "last_approved_invoice" && remote.costSource == "last_approved_invoice" &&
                    remote.estimated && remote.ownerApproved && !remote.costPending
                ) { "Only an owner-approved last-invoice estimate can be reconciled to Worker cost" }
                require(dao.localFifoLotSoldQuantity(grn.scope, local.lotId) == 0L) {
                    "Worker last-invoice cost differs after local sales; historical COGS adjustment is required"
                }
                val lot = dao.localFifoLot(grn.scope, local.lotId)
                    ?: throw IllegalStateException("Local FIFO lot is missing during cost reconciliation")
                require(lot.qtyRemainingMilli == local.quantityMilli && lot.costRemainingPaise == local.totalCostPaise) {
                    "Local FIFO lot changed before Worker cost reconciliation"
                }
                check(dao.reconcileLocalFifoLotCost(
                    grn.scope, local.lotId, lot.qtyRemainingMilli, lot.costRemainingPaise, remote.totalCostPaise,
                ) == 1) { "Local FIFO cost changed during Worker reconciliation" }
                postCostReconciliationVoucher(grn, local.lineNumber, delta)
            }
            dao.insertLocalGrnCostReconciliation(
                LocalGrnCostReconciliationEntity(
                    scope = grn.scope,
                    grnClientRef = grn.clientRef,
                    lineNumber = local.lineNumber,
                    remoteUnitCostPaise = remote.unitCostPaise,
                    remoteTotalCostPaise = remote.totalCostPaise,
                    sourceDocumentRef = remote.sourceDocumentRef,
                    estimated = remote.estimated,
                    ownerApproved = remote.ownerApproved,
                    allowPendingSale = remote.allowPendingSale,
                    remoteRemainingQuantityMilli = remote.remainingQuantityMilli,
                    remoteRemainingCostPaise = remote.remainingCostPaise,
                    reconciledAtMillis = System.currentTimeMillis(),
                ),
            )
        }
    }

    private suspend fun postCostReconciliationVoucher(grn: LocalGrnEntity, lineNumber: Int, deltaPaise: Long) {
        val amount = kotlin.math.abs(deltaPaise)
        require(amount in 1..MAX_SAFE_INTEGER)
        val dao = db.dao()
        val settings = dao.localShopSnapshot(grn.scope)?.settingsJson
            ?: throw IllegalStateException("Company financial-year settings are unavailable for GRN cost reconciliation")
        val financialYearStart = runCatching { JSONObject(settings).getString("financial_year_start") }.getOrNull()
            ?: throw IllegalStateException("Company financial-year start is unavailable for GRN cost reconciliation")
        val invoiceSeries = runCatching { JSONObject(settings).getString("offline_invoice_series") }.getOrNull()
            ?: throw IllegalStateException("Company invoice series is unavailable for GRN cost reconciliation")
        val financialYear = LocalInvoiceNumberPolicy.financialYear(LocalDate.parse(grn.businessDate), financialYearStart)
        check(dao.localVoucherCounter(grn.scope, financialYear, invoiceSeries)?.isLocked == false) {
            "Financial year is locked; Worker cost reconciliation needs accountant review"
        }
        val accountTypes = dao.localLedgerAccounts(grn.scope).associate { it.accountCode to it.type }
        require(accountTypes[INVENTORY_ACCOUNT] == "asset" && accountTypes[CREDITORS_ACCOUNT] == "liability") {
            "Inventory and Sundry Creditors accounts are required for cost reconciliation"
        }
        val clientRef = reconciliationClientRef(grn.scope, grn.clientRef, lineNumber)
        check(dao.localLedgerVoucher(grn.scope, clientRef) == null) {
            "GRN cost reconciliation voucher exists without its immutable line evidence"
        }
        val lines = if (deltaPaise > 0L) {
            listOf(LocalJournalLine(INVENTORY_ACCOUNT, amount, 0L), LocalJournalLine(CREDITORS_ACCOUNT, 0L, amount))
        } else {
            listOf(LocalJournalLine(CREDITORS_ACCOUNT, amount, 0L), LocalJournalLine(INVENTORY_ACCOUNT, 0L, amount))
        }
        LocalLedgerRepository(db).postWithinTransaction(
            LocalJournalVoucherDraft(
                scope = grn.scope,
                clientRef = clientRef,
                type = "grn_cost_reconciliation",
                reference = "${grn.documentNumber}/$lineNumber",
                narration = "Worker cost reconciliation for ${grn.documentNumber} line $lineNumber",
                date = grn.businessDate,
                postedAtMillis = System.currentTimeMillis(),
                actorUserId = grn.actorUserId,
            ),
            LocalLedgerPostingPolicy.validate(lines).lines,
        )
    }

    private fun reconciliationClientRef(scope: String, grnClientRef: String, lineNumber: Int): String {
        val bytes = MessageDigest.getInstance("SHA-256")
            .digest("$scope|$grnClientRef|$lineNumber".toByteArray(Charsets.UTF_8))
        return "grn-cost-${bytes.joinToString("") { "%02x".format(it) }}"
    }

    suspend fun post(draft: LocalGrnPostingDraft): LocalGrnPostResult = db.withTransaction {
        validateDraft(draft)
        val dao = db.dao()
        check(dao.localBootstrapState(draft.scope)?.ready == true) {
            "Complete company bootstrap is required before local GRN posting"
        }
        val supplier = dao.companyParty(draft.scope, draft.supplierId)
            ?: throw IllegalArgumentException("Supplier is missing from the saved company party list")
        require(supplier.partyType == "supplier") { "GRN supplier must be a saved supplier" }

        val existing = dao.localGrn(draft.scope, draft.clientRef)
        val prepared = draft.lines.mapIndexed { index, line ->
            require((line.purchaseOrderId == null) == (line.purchaseOrderLineNumber == null)) {
                "Purchase order id and line number must be supplied together"
            }
            val order = line.purchaseOrderId?.let { dao.localPurchaseOrder(draft.scope, it) }
            if (line.purchaseOrderId != null) {
                require(order != null && order.status == "open" && order.documentKind == "order" && order.supplierId == draft.supplierId) {
                    "GRN lines must reference open purchase orders for this supplier"
                }
            }
            val orderLine = if (line.purchaseOrderId != null) {
                dao.localPurchaseOrderLines(draft.scope, line.purchaseOrderId)
                    .singleOrNull { it.lineNumber == line.purchaseOrderLineNumber }
                    ?: throw IllegalArgumentException("Purchase order line is missing from the saved source")
            } else null
            val productId = orderLine?.productId ?: line.productId
                ?: throw IllegalArgumentException("A stock item is required without a purchase-order line")
            if (orderLine == null) {
                require(dao.localAvailablePoLineCount(draft.scope, draft.supplierId, productId) == 0) {
                    "An available purchase-order line must be selected before receiving this item"
                }
            }
            val product = dao.product(productId)
                ?: throw IllegalStateException("Received item is missing from the local company catalogue")
            val cachedUnits = setOf(product.unit, product.primaryUnitLabel, product.secondaryUnitLabel)
                .filter(String::isNotBlank)
            require(product.kind == "good" && product.stockMilli != null &&
                (orderLine == null || cachedUnits.any { it.equals(orderLine.unit, ignoreCase = true) })
            ) {
                "GRN item must match a stocked product and, when present, its purchase-order unit"
            }
            val alreadyReceived = if (line.purchaseOrderId != null && line.purchaseOrderLineNumber != null) {
                dao.localGrnReceivedQuantity(draft.scope, line.purchaseOrderId, line.purchaseOrderLineNumber)
            } else 0L
            val withinOrder = orderLine != null && Math.addExact(alreadyReceived, line.quantityMilli) <= orderLine.quantityMilli
            if (existing == null) {
                require(orderLine == null || withinOrder || line.allowOverReceipt) {
                    "Receipt exceeds the cached purchase-order quantity and needs owner approval"
                }
            }
            require(!line.allowPendingCostSale || line.costPendingApproved) {
                "Pending-cost sale override requires owner approval"
            }
            require(line.deliveryUnitCostPaise == null || !line.deliveryDocumentRef.isNullOrBlank()) {
                "Delivery document reference is required with delivery unit cost"
            }
            val lastInvoice = if (line.lastInvoicePriceApproved) {
                lastApprovedInvoiceCost(dao, draft.scope, draft.supplierId, productId)
                    ?: throw IllegalStateException("No verified local supplier invoice has a usable cost for this item")
            } else null
            val resolution = LocalGrnCostPolicy.resolve(
                approvedPo = orderLine?.let {
                    LocalGrnCostPolicy.Candidate(it.unitPricePaise, ownerApproved = line.allowOverReceipt)
                },
                poQuantityWithinOrder = orderLine == null || withinOrder,
                ownerApprovedOverReceipt = line.allowOverReceipt,
                deliveryDocument = line.deliveryUnitCostPaise?.let {
                    LocalGrnCostPolicy.Candidate(it, ownerApproved = line.deliveryPriceApproved)
                },
                lastApprovedInvoice = lastInvoice?.let { LocalGrnCostPolicy.Candidate(it.first, ownerApproved = true) },
                ownerApprovedPending = line.costPendingApproved,
            )
            require(!line.deliveryPriceApproved || resolution.source == LocalGrnCostPolicy.Source.DELIVERY_DOCUMENT) {
                "Delivery-document approval was not used as the resolved GRN cost source"
            }
            require(!line.lastInvoicePriceApproved || resolution.source == LocalGrnCostPolicy.Source.LAST_APPROVED_INVOICE) {
                "Last-invoice approval was not used as the resolved GRN cost source"
            }
            require(!line.costPendingApproved || resolution.costPending) {
                "Cost-pending approval is valid only when no ready cost source applies"
            }
            require(!line.allowPendingCostSale || resolution.costPending) {
                "Pending-cost sale permission is valid only for a cost-pending GRN line"
            }
            require(resolution.source == LocalGrnCostPolicy.Source.DELIVERY_DOCUMENT || line.deliveryUnitCostPaise == null || orderLine != null && (withinOrder || line.allowOverReceipt)) {
                "Delivery-document price is eligible only when no approved purchase-order price applies"
            }
            val requiresReason = (resolution.source == LocalGrnCostPolicy.Source.DELIVERY_DOCUMENT && line.deliveryPriceApproved) ||
                (resolution.source == LocalGrnCostPolicy.Source.LAST_APPROVED_INVOICE && line.lastInvoicePriceApproved) ||
                (resolution.costPending && line.costPendingApproved) || line.allowOverReceipt
            require(!requiresReason || !line.ownerApprovalReason.isNullOrBlank()) {
                "Owner approval reason is required for this GRN source"
            }
            val totalCost = LocalGrnCostPolicy.totalCostPaise(resolution.unitCostPaise, line.quantityMilli)
            PreparedLine(
                lineNumber = index + 1,
                source = line,
                productId = productId,
                quantityMilli = line.quantityMilli,
                unitCostPaise = resolution.unitCostPaise,
                totalCostPaise = totalCost,
                costSource = resolution.source.name.lowercase(),
                estimated = resolution.estimated,
                costPending = resolution.costPending,
                sourceDocumentRef = when (resolution.source) {
                    LocalGrnCostPolicy.Source.APPROVED_PO -> line.purchaseOrderId
                    LocalGrnCostPolicy.Source.DELIVERY_DOCUMENT -> line.deliveryDocumentRef
                    LocalGrnCostPolicy.Source.LAST_APPROVED_INVOICE -> lastInvoice?.second
                    else -> null
                },
                ownerApproved = requiresReason,
                overReceiptApproved = line.allowOverReceipt,
                allowPendingCostSale = line.allowPendingCostSale,
                purchaseOrderUnitCostPaise = orderLine?.unitPricePaise,
            )
        }
        val totalCost = prepared.fold(0L) { total, line -> Math.addExact(total, line.totalCostPaise) }
        require(totalCost <= MAX_SAFE_INTEGER) { "GRN total exceeds the supported paise range" }
        val sourceJson = sourceJson(draft, supplier.name, prepared)

        if (existing != null) {
            val storedLines = dao.localGrnLines(draft.scope, draft.clientRef)
            val sameLines = storedLines.size == prepared.size && storedLines.zip(prepared).all { (stored, expected) ->
                stored.lineNumber == expected.lineNumber && stored.productId == expected.productId &&
                    stored.quantityMilli == expected.quantityMilli && stored.unitCostPaise == expected.unitCostPaise &&
                    stored.totalCostPaise == expected.totalCostPaise && stored.costSource == expected.costSource &&
                    stored.costPending == expected.costPending && stored.purchaseOrderId == expected.source.purchaseOrderId &&
                    stored.purchaseOrderLineNumber == expected.source.purchaseOrderLineNumber &&
                    stored.sourceDocumentRef == expected.sourceDocumentRef && stored.ownerApproved == expected.ownerApproved &&
                    stored.ownerApprovalReason == expected.source.ownerApprovalReason &&
                    stored.overReceiptApproved == expected.overReceiptApproved &&
                    stored.allowPendingSale == expected.allowPendingCostSale
            }
            if (existing.supplierId != draft.supplierId || existing.businessDate != draft.businessDate ||
                existing.actorUserId != draft.actorUserId || existing.sourceJson != sourceJson ||
                existing.totalCostPaise != totalCost || !sameLines
            ) throw LocalGrnIdentityConflict(draft.clientRef)
            verifyAccrual(draft, existing.documentNumber, totalCost)
            return@withTransaction LocalGrnPostResult.ALREADY_POSTED
        }
        check(dao.localLedgerVoucher(draft.scope, draft.clientRef) == null) {
            "GRN client reference already has a ledger voucher without its immutable GRN source"
        }

        val settings = dao.localShopSnapshot(draft.scope)?.settingsJson
            ?: throw IllegalStateException("Company financial-year settings are unavailable offline")
        val financialYearStart = runCatching { JSONObject(settings).getString("financial_year_start") }.getOrNull()
            ?: throw IllegalStateException("Company financial-year start is unavailable offline")
        val invoiceSeries = runCatching { JSONObject(settings).getString("offline_invoice_series") }.getOrNull()
            ?: throw IllegalStateException("Company invoice series is unavailable offline")
        val financialYear = LocalInvoiceNumberPolicy.financialYear(LocalDate.parse(draft.businessDate), financialYearStart)
        val financialYearCounter = dao.localVoucherCounter(draft.scope, financialYear, invoiceSeries)
            ?: throw IllegalStateException("Financial-year lock state is unavailable offline")
        check(!financialYearCounter.isLocked) { "Financial year is locked" }
        val prefix = "GRN/$financialYear/"
        val existingNumberCount = dao.localGrnCountForNumberPrefix(draft.scope, prefix)
        check(existingNumberCount < MAX_SAFE_INTEGER) { "GRN numbering is outside the safe integer range" }
        val counter = dao.localVoucherCounter(draft.scope, financialYear, GRN_SERIES)
            ?: LocalVoucherCounterEntity(draft.scope, financialYear, GRN_SERIES, existingNumberCount + 1L).also {
                dao.insertLocalVoucherCounter(it)
            }
        check(!counter.isLocked && !financialYearCounter.isLocked) { "Financial year is locked" }
        check(counter.nextNumber == existingNumberCount + 1L) { "GRN numbering has a gap or stale counter; refresh is required" }
        check(counter.nextNumber < MAX_SAFE_INTEGER) { "GRN sequence is outside the safe integer range" }
        val documentNumber = LocalInvoiceNumberPolicy.format(GRN_SERIES, financialYear, counter.nextNumber)
        check(
            dao.advanceLocalVoucherCounter(
                scope = draft.scope,
                financialYear = financialYear,
                series = GRN_SERIES,
                expectedNumber = counter.nextNumber,
                nextNumber = counter.nextNumber + 1,
            ) == 1,
        ) { "GRN counter changed during local posting" }

        val accountCodes = dao.localLedgerAccounts(draft.scope).associate { it.accountCode to it.type }
        require(accountCodes[INVENTORY_ACCOUNT] == "asset" && accountCodes[CREDITORS_ACCOUNT] == "liability") {
            "Inventory and Sundry Creditors accounts are required before receiving goods"
        }
        val firstLotId = dao.nextLocalFifoLotId(draft.scope)
        require(firstLotId > 0L && firstLotId <= MAX_SAFE_INTEGER - prepared.size) {
            "FIFO lot identity is outside the supported range"
        }
        val receivedAt = FIFO_TIMESTAMP.format(Instant.ofEpochMilli(draft.createdAtMillis))
        val fifoLots = prepared.mapIndexed { index, line ->
            LocalFifoLotEntity(
                scope = draft.scope,
                lotId = firstLotId + index,
                productId = line.productId,
                locationId = null,
                qtyRemainingMilli = line.quantityMilli,
                costRemainingPaise = line.totalCostPaise,
                receivedAt = receivedAt,
                costPending = line.costPending,
            )
        }
        prepared.forEach { line ->
            check(dao.incrementStockIfAvailable(line.productId, line.quantityMilli) == 1) {
                "Cached stock projection changed while posting GRN"
            }
        }
        fifoLots.forEach { dao.insertLocalFifoLot(it) }
        dao.insertLocalGrn(
            LocalGrnEntity(
                scope = draft.scope,
                clientRef = draft.clientRef,
                supplierId = draft.supplierId,
                businessDate = draft.businessDate,
                documentNumber = documentNumber,
                sourceJson = sourceJson,
                totalCostPaise = totalCost,
                actorUserId = draft.actorUserId,
                createdAtMillis = draft.createdAtMillis,
            ),
        )
        dao.insertLocalGrnLines(
            prepared.mapIndexed { index, line ->
                LocalGrnLineEntity(
                    scope = draft.scope,
                    grnClientRef = draft.clientRef,
                    lineNumber = line.lineNumber,
                    productId = line.productId,
                    quantityMilli = line.quantityMilli,
                    unitCostPaise = line.unitCostPaise,
                    totalCostPaise = line.totalCostPaise,
                    costSource = line.costSource,
                    costPending = line.costPending,
                    lotId = firstLotId + index,
                    purchaseOrderId = line.source.purchaseOrderId,
                    purchaseOrderLineNumber = line.source.purchaseOrderLineNumber,
                    poUnitPricePaise = line.purchaseOrderUnitCostPaise,
                    sourceDocumentRef = line.sourceDocumentRef,
                    ownerApproved = line.ownerApproved,
                    ownerApprovalReason = line.source.ownerApprovalReason,
                    overReceiptApproved = line.overReceiptApproved,
                    overReceiptApproverUserId = line.source.takeIf { it.allowOverReceipt }?.let { draft.actorUserId },
                    allowPendingSale = line.allowPendingCostSale,
                )
            },
        )
        dao.insertLocalGrnSyncOutbox(LocalGrnSyncOutboxEntity(draft.scope, draft.clientRef))
        if (totalCost > 0L) {
            val lines = LocalLedgerPostingPolicy.validate(
                listOf(
                    LocalJournalLine(INVENTORY_ACCOUNT, totalCost, 0L),
                    LocalJournalLine(CREDITORS_ACCOUNT, 0L, totalCost),
                ),
            ).lines
            LocalLedgerRepository(db).postWithinTransaction(
                LocalJournalVoucherDraft(
                    scope = draft.scope,
                    clientRef = draft.clientRef,
                    type = "grn_accrual",
                    reference = documentNumber,
                    narration = "Goods received $documentNumber",
                    date = draft.businessDate,
                    postedAtMillis = draft.createdAtMillis,
                    actorUserId = draft.actorUserId,
                ),
                lines,
            )
        }
        dao.clearReportSnapshots(draft.scope)
        LocalGrnPostResult.POSTED
    }

    private suspend fun verifyAccrual(draft: LocalGrnPostingDraft, documentNumber: String, totalCostPaise: Long) {
        val voucher = db.dao().localLedgerVoucher(draft.scope, draft.clientRef)
        if (totalCostPaise == 0L) {
            check(voucher == null) { "Zero-cost GRN unexpectedly has a ledger voucher" }
            return
        }
        val expected = LocalLedgerPostingPolicy.validate(
            listOf(
                LocalJournalLine(INVENTORY_ACCOUNT, totalCostPaise, 0L),
                LocalJournalLine(CREDITORS_ACCOUNT, 0L, totalCostPaise),
            ),
        ).lines
        val stored = voucher ?: throw IllegalStateException("Posted GRN is missing its accrual voucher")
        val storedLines = db.dao().localLedgerLines(draft.scope, draft.clientRef).map {
            LocalJournalLine(it.accountCode, it.debitPaise, it.creditPaise)
        }
        check(stored.type == "grn_accrual" && stored.reference == documentNumber && stored.date == draft.businessDate &&
            stored.totalPaise == totalCostPaise && storedLines == expected
        ) { "Posted GRN accrual does not match its immutable source" }
    }

    private fun sourceJson(draft: LocalGrnPostingDraft, supplierName: String, lines: List<PreparedLine>): String =
        JSONObject()
        .put("source_type", "goods_receipt")
            .put("supplier_id", draft.supplierId)
            .put("supplier_name", supplierName)
            .put("business_date", draft.businessDate)
            .put("lines", JSONArray().apply {
                lines.forEach { line ->
                    put(
                        JSONObject()
                            .put("order_id", line.source.purchaseOrderId)
                            .put("order_line_number", line.source.purchaseOrderLineNumber ?: JSONObject.NULL)
                            .put("product_id", line.productId)
                            .put("quantity_milli", line.quantityMilli)
                            .put("unit_cost_paise", line.unitCostPaise)
                            .put("total_cost_paise", line.totalCostPaise)
                            .put("cost_source", line.costSource)
                            .put("estimated", line.estimated)
                            .put("source_document_ref", line.sourceDocumentRef ?: JSONObject.NULL)
                            .put("cost_pending", line.costPending)
                            .put("delivery_unit_cost_paise", line.source.deliveryUnitCostPaise ?: JSONObject.NULL)
                            .put("delivery_price_approved", line.source.deliveryPriceApproved)
                            .put("last_invoice_price_approved", line.source.lastInvoicePriceApproved)
                            .put("cost_pending_approved", line.source.costPendingApproved)
                            .put("allow_pending_cost_sale", line.allowPendingCostSale)
                            .put("allow_over_receipt", line.overReceiptApproved)
                            .put("owner_approval_reason", line.source.ownerApprovalReason ?: JSONObject.NULL),
                    )
                }
            })
            .toString()

    private fun validateDraft(draft: LocalGrnPostingDraft) {
        require(draft.scope.isNotBlank() && draft.clientRef.isNotBlank()) { "GRN company scope and client reference are required" }
        require(draft.supplierId > 0 && draft.actorUserId > 0) { "A saved supplier and signed-in actor are required" }
        require(runCatching { LocalDate.parse(draft.businessDate) }.isSuccess) { "GRN date must be a real ISO calendar date" }
        require(draft.createdAtMillis > 0L) { "GRN timestamp must be positive" }
        require(draft.lines.isNotEmpty() && draft.lines.size <= MAX_LINES) { "GRN must have between 1 and $MAX_LINES lines" }
        require(draft.lines.all { line ->
            line.quantityMilli in 1..MAX_QUANTITY_MILLI &&
                ((line.purchaseOrderId == null) == (line.purchaseOrderLineNumber == null)) &&
                (line.purchaseOrderId == null || (line.purchaseOrderId.isNotBlank() && line.purchaseOrderLineNumber!! > 0)) &&
                (line.purchaseOrderId != null || !line.productId.isNullOrBlank()) &&
                (line.deliveryUnitCostPaise == null || (line.deliveryUnitCostPaise in 0..MAX_SAFE_INTEGER &&
                    !line.deliveryDocumentRef.isNullOrBlank())) &&
                (!line.allowPendingCostSale || line.costPendingApproved) &&
                (!line.deliveryPriceApproved && !line.lastInvoicePriceApproved && !line.costPendingApproved && !line.allowOverReceipt ||
                    !line.ownerApprovalReason.isNullOrBlank())
        }) { "GRN line source, quantity, or approval evidence is invalid" }
        val orderRefs = draft.lines.filter { it.purchaseOrderId != null }
            .map { it.purchaseOrderId to it.purchaseOrderLineNumber }
        require(orderRefs.distinct().size == orderRefs.size) {
            "Each purchase-order line may appear only once in a GRN"
        }
        require(draft.lines.filter { it.purchaseOrderId == null }.map { it.productId }.distinct().size ==
            draft.lines.count { it.purchaseOrderId == null }
        ) { "A non-PO product may appear only once in a GRN" }
    }

    private suspend fun lastApprovedInvoiceCost(
        dao: com.example.pos.data.PosDao,
        scope: String,
        supplierId: Int,
        productId: String,
    ): Pair<Long, String>? {
        for (invoice in dao.verifiedLocalPurchaseInvoices(scope, supplierId)) {
            val match = dao.localPurchaseGrnMatches(scope, invoice.clientRef)
                .filter { it.productId == productId }
                .maxByOrNull { it.remotePurchaseLineId }
                ?: continue
            if (match.matchedQuantityMilli <= 0L) continue
            val numerator = java.math.BigInteger.valueOf(match.invoiceCostPaise).multiply(java.math.BigInteger.valueOf(1_000L))
            val denominator = java.math.BigInteger.valueOf(match.matchedQuantityMilli)
            val unitCost = (numerator + denominator / java.math.BigInteger.valueOf(2L)).divide(denominator)
            if (unitCost > java.math.BigInteger.valueOf(MAX_SAFE_INTEGER)) continue
            val sourceRef = invoice.supplierInvoiceNo?.takeIf(String::isNotBlank) ?: "purchase:${invoice.remotePurchaseId}"
            return unitCost.toLong() to sourceRef
        }
        return null
    }

    private data class PreparedLine(
        val lineNumber: Int,
        val source: LocalGrnLineDraft,
        val productId: String,
        val quantityMilli: Long,
        val unitCostPaise: Long,
        val totalCostPaise: Long,
        val costSource: String,
        val estimated: Boolean,
        val costPending: Boolean,
        val sourceDocumentRef: String?,
        val ownerApproved: Boolean,
        val overReceiptApproved: Boolean,
        val allowPendingCostSale: Boolean,
        val purchaseOrderUnitCostPaise: Long?,
    )

    private companion object {
        const val GRN_SERIES = "GRN"
        const val INVENTORY_ACCOUNT = "1200"
        const val CREDITORS_ACCOUNT = "2000"
        const val MAX_SAFE_INTEGER = 9_007_199_254_740_991L
        const val MAX_QUANTITY_MILLI = 100_000_000L
        const val MAX_LINES = 200
        val FIFO_TIMESTAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneOffset.UTC)
    }
}
