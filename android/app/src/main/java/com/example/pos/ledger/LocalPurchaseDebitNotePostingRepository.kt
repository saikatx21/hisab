package com.example.pos.ledger

import androidx.room.withTransaction
import com.example.pos.data.LocalPurchaseDebitNoteEntity
import com.example.pos.data.LocalPurchaseDebitNoteLineEntity
import com.example.pos.data.LocalPurchaseGrnMatchEntity
import com.example.pos.data.LocalPurchaseInvoiceEntity
import com.example.pos.data.PosDb
import java.security.MessageDigest
import java.time.LocalDate
import org.json.JSONArray
import org.json.JSONObject

data class LocalPurchaseDebitNoteLineDraft(
    val remotePurchaseLineId: Long,
    val quantity: Int,
)

data class LocalPurchaseDebitNoteDraft(
    val scope: String,
    val clientRef: String,
    val remotePurchaseId: Long,
    val purchaseClientRef: String,
    val businessDate: String,
    val reason: String,
    val actorUserId: Int,
    val createdAtMillis: Long,
    val lines: List<LocalPurchaseDebitNoteLineDraft>,
)

data class LocalPurchaseDebitNoteAllocation(
    val localLotId: Long,
    val remoteLotId: Long,
    val quantityMilli: Long,
    val costPaise: Long,
)

data class LocalPurchaseDebitNoteReturnedLine(
    val remoteLineId: Long,
    val remotePurchaseLineId: Long,
    val purchaseMatch: LocalPurchaseGrnMatchEntity,
    val quantityMilli: Long,
    val taxablePaise: Long,
    val cgstPaise: Long,
    val sgstPaise: Long,
    val igstPaise: Long,
    val stockCostPaise: Long,
    val allocations: List<LocalPurchaseDebitNoteAllocation>,
)

data class LocalPurchaseDebitNoteReceipt(
    val clientRef: String,
    val debitNoteNumber: String,
    val remotePurchaseId: Long,
    val purchaseClientRef: String?,
    val businessDate: String,
    val reason: String,
    val taxablePaise: Long,
    val cgstPaise: Long,
    val sgstPaise: Long,
    val igstPaise: Long,
    val stockCostPaise: Long,
    val totalPaise: Long,
    val lines: List<LocalPurchaseDebitNoteReturnedLine>,
    val voucherLines: List<LocalJournalLine>,
)

enum class LocalPurchaseDebitNotePrepareResult { PREPARED, ALREADY_POSTED }
enum class LocalPurchaseDebitNotePostResult { POSTED, ALREADY_POSTED }

class LocalPurchaseDebitNoteIdentityConflict(clientRef: String) :
    IllegalStateException("Purchase debit-note client reference was reused for different content: $clientRef")

class LocalPurchaseDebitNoteRejected(clientRef: String) :
    IllegalStateException("Purchase debit note was rejected by Worker and cannot reuse client reference: $clientRef")

/** Applies the exact Worker return allocations and ledger only after the local source is proven equivalent. */
class LocalPurchaseDebitNotePostingRepository(private val db: PosDb) {
    suspend fun pendingDrafts(scope: String): List<LocalPurchaseDebitNoteDraft> = db.dao()
        .pendingLocalPurchaseDebitNotes(scope)
        .map { note ->
            val json = JSONObject(note.sourceJson)
            val rows = json.getJSONArray("lines")
            val draft = LocalPurchaseDebitNoteDraft(
                scope = note.scope,
                clientRef = note.clientRef,
                remotePurchaseId = note.remotePurchaseId,
                purchaseClientRef = note.purchaseClientRef,
                businessDate = note.businessDate,
                reason = note.reason,
                actorUserId = note.actorUserId,
                createdAtMillis = note.createdAtMillis,
                lines = List(rows.length()) { index ->
                    val row = rows.getJSONObject(index)
                    LocalPurchaseDebitNoteLineDraft(row.getLong("purchase_line_id"), row.getInt("quantity"))
                },
            )
            validateDraft(draft)
            check(sourceJson(draft) == note.sourceJson) { "Pending purchase debit-note source is not canonical" }
            draft
        }

    suspend fun prepare(draft: LocalPurchaseDebitNoteDraft): LocalPurchaseDebitNotePrepareResult = db.withTransaction {
        validateDraft(draft)
        val dao = db.dao()
        check(dao.localBootstrapState(draft.scope)?.ready == true) { "Complete company bootstrap is required before purchase return" }
        check(dao.localPurchaseInvoice(draft.scope, draft.purchaseClientRef)?.let {
            it.state == "verified" && it.remotePurchaseId == draft.remotePurchaseId
        } == true) { "Purchase return requires its verified local supplier invoice" }
        check(dao.pendingLocalPurchaseInvoiceMirrorCount(draft.scope) == 0) {
            "Resolve the pending supplier invoice mirror before returning goods"
        }
        check(dao.unsyncedLocalSaleCount(draft.scope) == 0) {
            "Local sales must sync before returning supplier goods"
        }
        val sourceJson = sourceJson(draft)
        val existing = dao.localPurchaseDebitNote(draft.scope, draft.clientRef)
        if (existing != null) {
            if (!sameIdentity(existing, draft, sourceJson)) throw LocalPurchaseDebitNoteIdentityConflict(draft.clientRef)
            return@withTransaction when (existing.state) {
                "pending" -> LocalPurchaseDebitNotePrepareResult.PREPARED
                "verified" -> LocalPurchaseDebitNotePrepareResult.ALREADY_POSTED
                else -> throw LocalPurchaseDebitNoteRejected(draft.clientRef)
            }
        }
        check(dao.pendingLocalPurchaseDebitNotes(draft.scope).isEmpty()) {
            "Resolve the pending supplier return before preparing another return"
        }
        val uniqueGrnSources = mutableSetOf<Pair<String, Int>>()
        draft.lines.forEach { line ->
            val match = dao.localPurchaseGrnMatches(draft.scope, draft.purchaseClientRef)
                .singleOrNull { it.remotePurchaseLineId == line.remotePurchaseLineId }
                ?: throw IllegalStateException("Purchase line is not linked to one verified local GRN line")
            require(uniqueGrnSources.add(match.grnClientRef to match.grnLineNumber)) {
                "Return one purchase invoice layer per GRN lot in each debit note"
            }
            require(match.matchedQuantityMilli % 1_000L == 0L && match.matchedStartQuantityMilli % 1_000L == 0L)
            val grnLine = dao.localGrnLine(draft.scope, match.grnClientRef, match.grnLineNumber)
                ?: throw IllegalStateException("Matched local GRN line is missing")
            val outbox = dao.localGrnSyncOutbox(draft.scope, match.grnClientRef)
            val lotMapping = dao.localGrnRemoteLotMapping(draft.scope, match.grnClientRef, match.grnLineNumber)
            val reconciledCost = dao.localGrnCostReconciliation(draft.scope, match.grnClientRef, match.grnLineNumber)
            require(outbox?.state == "verified" && lotMapping != null && lotMapping.productId == match.productId &&
                reconciledCost != null && reconciledCost.remoteRemainingQuantityMilli == grnLine.quantityMilli &&
                reconciledCost.remoteRemainingCostPaise == reconciledCost.remoteTotalCostPaise &&
                Math.addExact(match.matchedStartQuantityMilli, match.matchedQuantityMilli) <= grnLine.quantityMilli
            ) {
                "Purchase return requires a Worker-verified GRN FIFO lot mapping"
            }
            val priorQuantity = dao.localPurchaseReturnedQuantity(draft.scope, line.remotePurchaseLineId)
            val requestedMilli = Math.multiplyExact(line.quantity.toLong(), 1_000L)
            val localLot = dao.localFifoLot(draft.scope, lotMapping.localLotId)
                ?: throw IllegalStateException("Purchase return FIFO lot is missing")
            val priorGrnReturns = dao.localGrnReturnedQuantity(draft.scope, match.grnClientRef, match.grnLineNumber)
            val soldPrefixMilli = grnLine.quantityMilli - localLot.qtyRemainingMilli - priorGrnReturns
            require(soldPrefixMilli in 0..grnLine.quantityMilli) { "Local GRN FIFO history is inconsistent" }
            val segmentEnd = Math.addExact(match.matchedStartQuantityMilli, match.matchedQuantityMilli)
            val soldInSegment = (minOf(segmentEnd, soldPrefixMilli) - maxOf(match.matchedStartQuantityMilli, 0L)).coerceAtLeast(0L)
            val availableSourceMilli = match.matchedQuantityMilli - soldInSegment - priorQuantity
            require(requestedMilli <= availableSourceMilli && requestedMilli <= localLot.qtyRemainingMilli) {
                "Purchase return exceeds this invoice FIFO layer or remaining stock"
            }
        }
        dao.insertLocalPurchaseDebitNote(
            LocalPurchaseDebitNoteEntity(
                scope = draft.scope,
                clientRef = draft.clientRef,
                remotePurchaseId = draft.remotePurchaseId,
                purchaseClientRef = draft.purchaseClientRef,
                businessDate = draft.businessDate,
                reason = draft.reason,
                sourceJson = sourceJson,
                actorUserId = draft.actorUserId,
                createdAtMillis = draft.createdAtMillis,
            ),
        )
        LocalPurchaseDebitNotePrepareResult.PREPARED
    }

    suspend fun reject(draft: LocalPurchaseDebitNoteDraft): Boolean = db.withTransaction {
        val note = db.dao().localPurchaseDebitNote(draft.scope, draft.clientRef) ?: return@withTransaction false
        if (!sameIdentity(note, draft, sourceJson(draft))) throw LocalPurchaseDebitNoteIdentityConflict(draft.clientRef)
        db.dao().rejectLocalPurchaseDebitNote(draft.scope, draft.clientRef) == 1
    }

    suspend fun complete(
        draft: LocalPurchaseDebitNoteDraft,
        receipt: LocalPurchaseDebitNoteReceipt,
    ): LocalPurchaseDebitNotePostResult = db.withTransaction {
        validateDraft(draft)
        val dao = db.dao()
        val note = dao.localPurchaseDebitNote(draft.scope, draft.clientRef)
            ?: throw IllegalStateException("Purchase return mirror was not prepared before Worker posting")
        if (!sameIdentity(note, draft, sourceJson(draft))) throw LocalPurchaseDebitNoteIdentityConflict(draft.clientRef)
        if (note.state == "verified") {
            verifyExisting(draft, note, receipt)
            return@withTransaction LocalPurchaseDebitNotePostResult.ALREADY_POSTED
        }
        if (note.state != "pending") throw LocalPurchaseDebitNoteRejected(draft.clientRef)
        require(receipt.clientRef == draft.clientRef && receipt.purchaseClientRef == draft.purchaseClientRef &&
            receipt.remotePurchaseId == draft.remotePurchaseId && receipt.businessDate == draft.businessDate &&
            receipt.reason == draft.reason && receipt.debitNoteNumber.isNotBlank() && receipt.lines.size == draft.lines.size
        ) { "Worker debit note does not match the prepared supplier return" }

        val requests = draft.lines.associateBy { it.remotePurchaseLineId }
        val returnedLines = receipt.lines.map { returned ->
            val requested = requests[returned.remotePurchaseLineId]
                ?: throw IllegalStateException("Worker returned an unknown purchase line")
            require(returned.quantityMilli == Math.multiplyExact(requested.quantity.toLong(), 1_000L))
            val match = dao.localPurchaseGrnMatches(draft.scope, draft.purchaseClientRef)
                .singleOrNull { it.remotePurchaseLineId == returned.remotePurchaseLineId }
                ?: throw IllegalStateException("Purchase return source is not locally mirrored")
            require(match.productId == returned.purchaseMatch.productId && match.lineNumber == returned.purchaseMatch.lineNumber &&
                match.remotePurchaseLineId == returned.purchaseMatch.remotePurchaseLineId &&
                match.matchedStartQuantityMilli == returned.purchaseMatch.matchedStartQuantityMilli &&
                match.matchedQuantityMilli == returned.purchaseMatch.matchedQuantityMilli &&
                match.invoiceTaxablePaise == returned.purchaseMatch.invoiceTaxablePaise &&
                match.invoiceCgstPaise == returned.purchaseMatch.invoiceCgstPaise &&
                match.invoiceSgstPaise == returned.purchaseMatch.invoiceSgstPaise &&
                match.invoiceIgstPaise == returned.purchaseMatch.invoiceIgstPaise &&
                match.invoiceCostPaise == returned.purchaseMatch.invoiceCostPaise &&
                match.grnClientRef == returned.purchaseMatch.grnClientRef && match.grnLineNumber == returned.purchaseMatch.grnLineNumber
            ) { "Worker purchase return source differs from its local invoice-to-GRN match" }
            require(returned.quantityMilli <= match.matchedQuantityMilli)
            val priorLines = dao.localPurchaseDebitNotes(draft.scope, draft.purchaseClientRef)
            val priorReturned = priorLines.flatMap { dao.localPurchaseDebitNoteLines(draft.scope, it.clientRef) }
                .filter { it.remotePurchaseLineId == returned.remotePurchaseLineId }
            val remainingQty = match.matchedQuantityMilli / 1_000L - priorReturned.sumOf { it.quantityMilli / 1_000L }
            require(remainingQty >= requested.quantity.toLong())
            val remainingTaxable = match.invoiceTaxablePaise - priorReturned.sumOf { it.taxablePaise }
            val remainingCgst = match.invoiceCgstPaise - priorReturned.sumOf { it.cgstPaise }
            val remainingSgst = match.invoiceSgstPaise - priorReturned.sumOf { it.sgstPaise }
            val remainingIgst = match.invoiceIgstPaise - priorReturned.sumOf { it.igstPaise }
            val remainingStockCost = match.invoiceCostPaise - priorReturned.sumOf { it.stockCostPaise }
            val grnLine = dao.localGrnLine(draft.scope, match.grnClientRef, match.grnLineNumber)
                ?: throw IllegalStateException("Matched local GRN line is missing")
            val mapping = dao.localGrnRemoteLotMapping(draft.scope, match.grnClientRef, match.grnLineNumber)
                ?: throw IllegalStateException("Local GRN lot mapping is missing")
            val localLot = dao.localFifoLot(draft.scope, mapping.localLotId)
                ?: throw IllegalStateException("Local FIFO lot is missing")
            val priorGrnReturnQuantity = dao.localGrnReturnedQuantity(draft.scope, match.grnClientRef, match.grnLineNumber)
            val soldPrefixQuantity = grnLine.quantityMilli - localLot.qtyRemainingMilli - priorGrnReturnQuantity
            require(soldPrefixQuantity in 0..grnLine.quantityMilli)
            val segmentEnd = Math.addExact(match.matchedStartQuantityMilli, match.matchedQuantityMilli)
            require(segmentEnd <= grnLine.quantityMilli)
            val soldInSegment = (minOf(segmentEnd, soldPrefixQuantity) - match.matchedStartQuantityMilli).coerceAtLeast(0L)
            val priorLineReturnQuantity = priorReturned.sumOf { it.quantityMilli }
            val returnOffset = Math.addExact(soldInSegment, priorLineReturnQuantity)
            val expectedLineCost = grnCostForRange(
                match.invoiceCostPaise,
                match.matchedQuantityMilli,
                returnOffset,
                returned.quantityMilli,
            )
            val mappedAllocation = returned.allocations.map { allocation ->
                require(mapping.remoteLotId == allocation.remoteLotId && mapping.productId == returned.purchaseMatch.productId)
                require(allocation.quantityMilli <= localLot.qtyRemainingMilli && allocation.costPaise == expectedLineCost)
                allocation.copy(localLotId = mapping.localLotId)
            }
            require(mappedAllocation.sumOf { it.quantityMilli } == returned.quantityMilli)
            val lineCost = mappedAllocation.sumOf { it.costPaise }
            val amounts = LocalPurchaseDebitNotePolicy.lineAmounts(
                LocalPurchaseDebitNoteSourceAmounts(
                    remainingQty = remainingQty,
                    taxableRemainingPaise = remainingTaxable,
                    cgstRemainingPaise = remainingCgst,
                    sgstRemainingPaise = remainingSgst,
                    igstRemainingPaise = remainingIgst,
                    stockCostRemainingPaise = remainingStockCost,
                ),
                quantity = requested.quantity.toLong(),
                fifoCostPaise = lineCost,
            )
            require(amounts.quantity * 1_000L == returned.quantityMilli && amounts.taxablePaise == returned.taxablePaise &&
                amounts.cgstPaise == returned.cgstPaise && amounts.sgstPaise == returned.sgstPaise &&
                amounts.igstPaise == returned.igstPaise && amounts.stockCostPaise == returned.stockCostPaise
            ) { "Worker return amounts differ from the immutable invoice and local FIFO history" }
            returned.copy(allocations = mappedAllocation)
        }
        require(returnedLines.map { it.remotePurchaseLineId }.toSet().size == draft.lines.size)
        require(receipt.taxablePaise == returnedLines.sumOf { it.taxablePaise } &&
            receipt.cgstPaise == returnedLines.sumOf { it.cgstPaise } &&
            receipt.sgstPaise == returnedLines.sumOf { it.sgstPaise } &&
            receipt.igstPaise == returnedLines.sumOf { it.igstPaise } &&
            receipt.stockCostPaise == returnedLines.sumOf { it.stockCostPaise } &&
            receipt.totalPaise == receipt.taxablePaise + receipt.cgstPaise + receipt.sgstPaise + receipt.igstPaise
        ) { "Worker debit-note totals do not equal its source lines" }

        returnedLines.forEach { line ->
            val product = dao.product(line.purchaseMatch.productId)
                ?: throw IllegalStateException("Returned item is missing from the local catalogue")
            require(product.stockMilli != null && dao.decrementStockIfAvailable(product.id, line.quantityMilli) == 1) {
                "Local stock changed before applying supplier return"
            }
            line.allocations.forEach { allocation ->
                val lot = dao.localFifoLot(draft.scope, allocation.localLotId)
                    ?: throw IllegalStateException("Local FIFO lot disappeared during supplier return")
                check(dao.applyLocalPurchaseReturnToLot(
                    draft.scope, allocation.localLotId, lot.qtyRemainingMilli, lot.costRemainingPaise,
                    allocation.quantityMilli, allocation.costPaise,
                ) == 1) { "Local FIFO lot changed before supplier return was committed" }
            }
        }
        val voucher = LocalPurchaseDebitNotePolicy.voucherLines(
            returnedLines.map {
                LocalPurchaseDebitNoteLineAmounts(
                    quantity = it.quantityMilli / 1_000L,
                    taxablePaise = it.taxablePaise,
                    cgstPaise = it.cgstPaise,
                    sgstPaise = it.sgstPaise,
                    igstPaise = it.igstPaise,
                    stockCostPaise = it.stockCostPaise,
                )
            },
            dao.localLedgerAccounts(draft.scope).map { it.accountCode }.toSet(),
        )
        require(voucher == LocalLedgerPostingPolicy.validate(receipt.voucherLines).lines) {
            "Worker debit-note journal does not match its source amounts"
        }
        val lineEntities = returnedLines.mapIndexed { index, line ->
            val match = line.purchaseMatch
            LocalPurchaseDebitNoteLineEntity(
                scope = draft.scope,
                clientRef = draft.clientRef,
                lineNumber = index + 1,
                remoteDebitNoteLineId = line.remoteLineId,
                purchaseClientRef = draft.purchaseClientRef,
                purchaseMatchLineNumber = match.lineNumber,
                remotePurchaseLineId = line.remotePurchaseLineId,
                grnClientRef = match.grnClientRef,
                grnLineNumber = match.grnLineNumber,
                productId = line.purchaseMatch.productId,
                quantityMilli = line.quantityMilli,
                taxablePaise = line.taxablePaise,
                cgstPaise = line.cgstPaise,
                sgstPaise = line.sgstPaise,
                igstPaise = line.igstPaise,
                stockCostPaise = line.stockCostPaise,
                allocationJson = allocationJson(line.allocations),
            )
        }
        dao.insertLocalPurchaseDebitNoteLines(lineEntities)
        LocalLedgerRepository(db).postWithinTransaction(
            LocalJournalVoucherDraft(
                scope = draft.scope,
                clientRef = draft.clientRef,
                type = "debit_note",
                reference = receipt.debitNoteNumber,
                narration = "Supplier debit note ${receipt.debitNoteNumber}",
                date = draft.businessDate,
                postedAtMillis = draft.createdAtMillis,
                actorUserId = draft.actorUserId,
            ),
            voucher,
        )
        check(dao.verifyLocalPurchaseDebitNote(
            draft.scope, draft.clientRef, receipt.debitNoteNumber,
            receipt.taxablePaise, receipt.cgstPaise, receipt.sgstPaise,
            receipt.igstPaise, receipt.stockCostPaise, receipt.totalPaise,
        ) == 1) { "Purchase debit-note state changed during local mirror" }
        dao.clearReportSnapshots(draft.scope)
        LocalPurchaseDebitNotePostResult.POSTED
    }

    private suspend fun verifyExisting(
        draft: LocalPurchaseDebitNoteDraft,
        note: LocalPurchaseDebitNoteEntity,
        receipt: LocalPurchaseDebitNoteReceipt,
    ) {
        require(note.remoteDebitNoteNumber == receipt.debitNoteNumber && note.remotePurchaseId == receipt.remotePurchaseId &&
            note.taxablePaise == receipt.taxablePaise && note.cgstPaise == receipt.cgstPaise &&
            note.sgstPaise == receipt.sgstPaise && note.igstPaise == receipt.igstPaise &&
            note.stockCostPaise == receipt.stockCostPaise && note.totalPaise == receipt.totalPaise
        )
        val saved = db.dao().localPurchaseDebitNoteLines(draft.scope, draft.clientRef)
        require(saved.size == receipt.lines.size && saved.zip(receipt.lines).all { (stored, line) ->
            stored.remoteDebitNoteLineId == line.remoteLineId && stored.remotePurchaseLineId == line.remotePurchaseLineId &&
                stored.productId == line.purchaseMatch.productId && stored.quantityMilli == line.quantityMilli &&
                stored.taxablePaise == line.taxablePaise && stored.cgstPaise == line.cgstPaise &&
                stored.sgstPaise == line.sgstPaise && stored.igstPaise == line.igstPaise &&
                stored.stockCostPaise == line.stockCostPaise && stored.allocationJson == allocationJson(line.allocations)
        })
        val voucher = db.dao().localLedgerVoucher(draft.scope, draft.clientRef)
            ?: throw IllegalStateException("Verified supplier return is missing its ledger voucher")
        require(voucher.type == "debit_note" && voucher.reference == receipt.debitNoteNumber &&
            voucher.totalPaise == receipt.totalPaise
        )
    }

    private fun sameIdentity(note: LocalPurchaseDebitNoteEntity, draft: LocalPurchaseDebitNoteDraft, sourceJson: String) =
        note.scope == draft.scope && note.clientRef == draft.clientRef && note.remotePurchaseId == draft.remotePurchaseId &&
            note.purchaseClientRef == draft.purchaseClientRef && note.businessDate == draft.businessDate &&
            note.reason == draft.reason && note.actorUserId == draft.actorUserId && note.sourceJson == sourceJson

    private fun validateDraft(draft: LocalPurchaseDebitNoteDraft) {
        require(draft.scope.isNotBlank() && draft.clientRef.isNotBlank() && draft.clientRef.length <= 255)
        require(draft.remotePurchaseId in 1..Int.MAX_VALUE.toLong() && draft.purchaseClientRef.isNotBlank())
        require(runCatching { LocalDate.parse(draft.businessDate) }.isSuccess)
        require(draft.reason in REASONS && draft.actorUserId > 0 && draft.createdAtMillis > 0L)
        require(draft.lines.isNotEmpty() && draft.lines.size <= 200)
        require(draft.lines.all { it.remotePurchaseLineId in 1..MAX_SAFE_INTEGER && it.quantity > 0 })
        require(draft.lines.map { it.remotePurchaseLineId }.toSet().size == draft.lines.size)
    }

    private fun sourceJson(draft: LocalPurchaseDebitNoteDraft): String = JSONObject()
        .put("source_type", "verified_purchase_invoice_grn_return")
        .put("purchase_id", draft.remotePurchaseId)
        .put("purchase_client_ref", draft.purchaseClientRef)
        .put("business_date", draft.businessDate)
        .put("reason", draft.reason)
        .put("actor_user_id", draft.actorUserId)
        .put("lines", JSONArray().apply {
            draft.lines.forEach { line ->
                put(JSONObject().put("purchase_line_id", line.remotePurchaseLineId).put("quantity", line.quantity))
            }
        })
        .toString()

    private fun allocationJson(allocations: List<LocalPurchaseDebitNoteAllocation>) = JSONArray().apply {
        allocations.forEach { allocation ->
            put(JSONObject()
                .put("local_lot_id", allocation.localLotId)
                .put("remote_lot_id", allocation.remoteLotId)
                .put("quantity_milli", allocation.quantityMilli)
                .put("cost_paise", allocation.costPaise))
        }
    }.toString()

    private fun grnCostForRange(totalCostPaise: Long, segmentQuantityMilli: Long, startOffsetMilli: Long, requestedMilli: Long): Long {
        require(segmentQuantityMilli > 0L && startOffsetMilli >= 0L && requestedMilli > 0L &&
            startOffsetMilli + requestedMilli <= segmentQuantityMilli
        ) { "Purchase return range is outside its immutable GRN invoice layer" }
        val endOffsetMilli = Math.addExact(startOffsetMilli, requestedMilli)
        val startCost = LocalPurchaseDebitNotePolicy.portion(totalCostPaise, startOffsetMilli, segmentQuantityMilli)
        val endCost = LocalPurchaseDebitNotePolicy.portion(totalCostPaise, endOffsetMilli, segmentQuantityMilli)
        return Math.subtractExact(endCost, startCost)
    }

    companion object {
        private const val MAX_SAFE_INTEGER = 9_007_199_254_740_991L
        private val REASONS = setOf("wrong_item", "quality_issue", "excess_supply", "damaged_in_transit")

        fun clientRefFor(draft: LocalPurchaseDebitNoteDraft): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest("${draft.scope}|${sourceJsonStatic(draft)}".toByteArray(Charsets.UTF_8))
            return "debit-note-${digest.joinToString("") { "%02x".format(it) }}"
        }

        private fun sourceJsonStatic(draft: LocalPurchaseDebitNoteDraft): String = JSONObject()
            .put("source_type", "verified_purchase_invoice_grn_return")
            .put("purchase_id", draft.remotePurchaseId)
            .put("purchase_client_ref", draft.purchaseClientRef)
            .put("business_date", draft.businessDate)
            .put("reason", draft.reason)
            .put("actor_user_id", draft.actorUserId)
            .put("lines", JSONArray().apply {
                draft.lines.forEach { line ->
                    put(JSONObject().put("purchase_line_id", line.remotePurchaseLineId).put("quantity", line.quantity))
                }
            })
            .toString()
    }
}
