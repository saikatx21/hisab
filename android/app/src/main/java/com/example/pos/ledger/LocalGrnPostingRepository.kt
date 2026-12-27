package com.example.pos.ledger

import androidx.room.withTransaction
import com.example.pos.data.LocalFifoLotEntity
import com.example.pos.data.LocalGrnEntity
import com.example.pos.data.LocalGrnLineEntity
import com.example.pos.data.LocalGrnSyncOutboxEntity
import com.example.pos.data.LocalVoucherCounterEntity
import com.example.pos.data.PosDb
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import org.json.JSONArray
import org.json.JSONObject

data class LocalGrnLineDraft(
    val purchaseOrderId: String,
    val purchaseOrderLineNumber: Int,
    val quantityMilli: Long,
)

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

class LocalGrnIdentityConflict(clientRef: String) :
    IllegalStateException("GRN client reference was already used with different content: $clientRef")

/** Posts receipt quantity, approved-PO FIFO cost, and the GRN accrual atomically. */
class LocalGrnPostingRepository(private val db: PosDb) {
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
            val order = dao.localPurchaseOrder(draft.scope, line.purchaseOrderId)
                ?: throw IllegalStateException("Purchase order is missing from the company-scoped offline cache")
            require(order.status == "open" && order.documentKind == "order" && order.supplierId == draft.supplierId) {
                "GRN lines must reference open purchase orders for this supplier"
            }
            val orderLine = dao.localPurchaseOrderLines(draft.scope, line.purchaseOrderId)
                .singleOrNull { it.lineNumber == line.purchaseOrderLineNumber }
                ?: throw IllegalArgumentException("Purchase order line is missing from the saved source")
            val product = dao.product(orderLine.productId)
                ?: throw IllegalStateException("Received item is missing from the local company catalogue")
            require(product.kind == "good" && product.stockMilli != null && product.unit.equals(orderLine.unit, ignoreCase = true)) {
                "GRN item must match a stocked product and its saved purchase-order unit"
            }
            val alreadyReceived = dao.localGrnReceivedQuantity(draft.scope, line.purchaseOrderId, line.purchaseOrderLineNumber)
            if (existing == null) {
                val receivedAfterThisLine = Math.addExact(alreadyReceived, line.quantityMilli)
                require(receivedAfterThisLine <= orderLine.quantityMilli) {
                    "Receipt exceeds the cached purchase-order quantity; over-receipt approval is not available offline"
                }
            }
            val totalCost = LocalGrnCostPolicy.totalCostPaise(orderLine.unitPricePaise, line.quantityMilli)
            PreparedLine(
                lineNumber = index + 1,
                source = line,
                productId = orderLine.productId,
                quantityMilli = line.quantityMilli,
                unitCostPaise = orderLine.unitPricePaise,
                totalCostPaise = totalCost,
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
                    stored.totalCostPaise == expected.totalCostPaise && stored.costSource == "approved_po" &&
                    !stored.costPending && stored.purchaseOrderId == expected.source.purchaseOrderId &&
                    stored.purchaseOrderLineNumber == expected.source.purchaseOrderLineNumber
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
                costPending = false,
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
                    costSource = "approved_po",
                    costPending = false,
                    lotId = firstLotId + index,
                    purchaseOrderId = line.source.purchaseOrderId,
                    purchaseOrderLineNumber = line.source.purchaseOrderLineNumber,
                    poUnitPricePaise = line.unitCostPaise,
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
            .put("source_type", "approved_purchase_order")
            .put("supplier_id", draft.supplierId)
            .put("supplier_name", supplierName)
            .put("business_date", draft.businessDate)
            .put("lines", JSONArray().apply {
                lines.forEach { line ->
                    put(
                        JSONObject()
                            .put("order_id", line.source.purchaseOrderId)
                            .put("order_line_number", line.source.purchaseOrderLineNumber)
                            .put("product_id", line.productId)
                            .put("quantity_milli", line.quantityMilli)
                            .put("unit_cost_paise", line.unitCostPaise)
                            .put("total_cost_paise", line.totalCostPaise),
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
        require(draft.lines.all {
            it.purchaseOrderId.isNotBlank() && it.purchaseOrderLineNumber > 0 && it.quantityMilli in 1..MAX_QUANTITY_MILLI
        }) { "GRN line source and quantity are invalid" }
        require(draft.lines.map { it.purchaseOrderId to it.purchaseOrderLineNumber }.distinct().size == draft.lines.size) {
            "Each purchase-order line may appear only once in a GRN"
        }
    }

    private data class PreparedLine(
        val lineNumber: Int,
        val source: LocalGrnLineDraft,
        val productId: String,
        val quantityMilli: Long,
        val unitCostPaise: Long,
        val totalCostPaise: Long,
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
