package com.example.pos.ledger

import androidx.room.withTransaction
import com.example.pos.data.LocalPurchaseGrnMatchEntity
import com.example.pos.data.LocalPurchaseInvoiceEntity
import com.example.pos.data.PosDb
import java.security.MessageDigest
import java.time.LocalDate
import org.json.JSONArray
import org.json.JSONObject

data class LocalPurchaseInvoiceLineDraft(
    val productId: String,
    val quantityMilli: Long,
    val taxablePaise: Long,
    val remoteGrnLineId: Long,
    val grnClientRef: String,
    val grnLineNumber: Int,
    val invoicePriceApproved: Boolean,
    val invoicePriceApprovalReason: String?,
)

data class LocalPurchaseInvoiceDraft(
    val scope: String,
    val clientRef: String,
    val supplierId: Int,
    val supplierName: String,
    val supplierGstin: String?,
    val businessDate: String,
    val supplierInvoiceNo: String?,
    val supplierState: String,
    val paymentMode: String,
    val taxablePaise: Long,
    val actorUserId: Int,
    val createdAtMillis: Long,
    val lines: List<LocalPurchaseInvoiceLineDraft>,
)

data class LocalPurchaseInvoiceMatchDraft(
    val remotePurchaseLineId: Long,
    val remoteGrnLineId: Long,
    val matchedStartQuantityMilli: Long,
    val grnClientRef: String,
    val grnLineNumber: Int,
    val productId: String,
    val invoiceTaxablePaise: Long,
    val invoiceCgstPaise: Long,
    val invoiceSgstPaise: Long,
    val invoiceIgstPaise: Long,
    val quantityMilli: Long,
    val matchedOnHandQuantityMilli: Long,
    val provisionalCostPaise: Long,
    val invoiceCostPaise: Long,
    val inventoryVariancePaise: Long,
    val cogsVariancePaise: Long,
)

data class LocalPurchaseInvoiceReceipt(
    val remotePurchaseId: Long,
    val supplierId: Int,
    val supplierName: String,
    val businessDate: String,
    val supplierInvoiceNo: String?,
    val taxablePaise: Long,
    val totalPaise: Long,
    val matches: List<LocalPurchaseInvoiceMatchDraft>,
    val voucherLines: List<LocalJournalLine>,
)

enum class LocalPurchaseInvoicePostResult { POSTED, ALREADY_POSTED }
enum class LocalPurchaseInvoicePrepareResult { PREPARED, ALREADY_POSTED }

class LocalPurchaseInvoiceIdentityConflict(clientRef: String) :
    IllegalStateException("Purchase invoice client reference was reused with different content: $clientRef")

class LocalPurchaseInvoiceRejected(clientRef: String) :
    IllegalStateException("Purchase invoice was rejected by Worker and cannot reuse client reference: $clientRef")

/** Mirrors the Worker-approved G2 voucher and on-hand variance before offline sales may resume. */
class LocalPurchaseInvoicePostingRepository(private val db: PosDb) {
    suspend fun pendingDrafts(scope: String): List<LocalPurchaseInvoiceDraft> = db.dao()
        .pendingLocalPurchaseInvoices(scope)
        .map { stored ->
            val json = JSONObject(stored.sourceJson)
            val sourceLines = json.getJSONArray("lines")
            val lines = List(sourceLines.length()) { index ->
                val row = sourceLines.getJSONObject(index)
                LocalPurchaseInvoiceLineDraft(
                    productId = row.getString("product_id"),
                    quantityMilli = row.getLong("quantity_milli"),
                    taxablePaise = row.getLong("taxable_paise"),
                    remoteGrnLineId = row.getLong("remote_grn_line_id"),
                    grnClientRef = row.getString("grn_client_ref"),
                    grnLineNumber = row.getInt("grn_line_number"),
                    invoicePriceApproved = row.getBoolean("invoice_price_approved"),
                    invoicePriceApprovalReason = if (row.isNull("invoice_price_approval_reason")) null
                        else row.getString("invoice_price_approval_reason"),
                )
            }
            val draft = LocalPurchaseInvoiceDraft(
                scope = stored.scope,
                clientRef = stored.clientRef,
                supplierId = stored.supplierId,
                supplierName = json.getString("supplier_name"),
                supplierGstin = if (json.isNull("supplier_gstin")) null else json.getString("supplier_gstin"),
                businessDate = stored.businessDate,
                supplierInvoiceNo = stored.supplierInvoiceNo,
                supplierState = json.getString("supplier_state"),
                paymentMode = json.getString("payment_mode"),
                taxablePaise = stored.taxablePaise,
                actorUserId = stored.actorUserId,
                createdAtMillis = stored.createdAtMillis,
                lines = lines,
            )
            validateDraft(draft)
            check(sourceJson(draft) == stored.sourceJson) { "Pending purchase invoice source is not canonical" }
            draft
        }

    suspend fun prepare(draft: LocalPurchaseInvoiceDraft): LocalPurchaseInvoicePrepareResult = db.withTransaction {
        validateDraft(draft)
        val dao = db.dao()
        check(dao.localBootstrapState(draft.scope)?.ready == true) {
            "Complete company bootstrap is required before purchase invoice mirroring"
        }
        val supplier = dao.companyParty(draft.scope, draft.supplierId)
            ?: throw IllegalArgumentException("Supplier is missing from the saved company party list")
        require(supplier.partyType == "supplier" && supplier.name == draft.supplierName && supplier.gstin == draft.supplierGstin) {
            "Purchase invoice supplier does not match the saved company party"
        }
        check(dao.unsyncedLocalSaleCount(draft.scope) == 0) {
            "Local sales must sync before the supplier invoice can be matched"
        }
        val sourceJson = sourceJson(draft)
        val existing = dao.localPurchaseInvoice(draft.scope, draft.clientRef)
        if (existing != null) {
            if (!sameIdentity(existing, draft, sourceJson)) throw LocalPurchaseInvoiceIdentityConflict(draft.clientRef)
            return@withTransaction when (existing.state) {
                "pending" -> LocalPurchaseInvoicePrepareResult.PREPARED
                "verified" -> LocalPurchaseInvoicePrepareResult.ALREADY_POSTED
                else -> throw LocalPurchaseInvoiceRejected(draft.clientRef)
            }
        }
        check(dao.pendingLocalPurchaseInvoiceMirrorCount(draft.scope) == 0) {
            "Resolve the pending supplier invoice mirror before preparing another invoice"
        }
        check(dao.pendingLocalPurchaseDebitNoteCount(draft.scope) == 0) {
            "Resolve the pending supplier return mirror before preparing another invoice"
        }

        draft.lines.forEach { line ->
            val grn = dao.localGrnLine(draft.scope, line.grnClientRef, line.grnLineNumber)
                ?: throw IllegalStateException("Matched local GRN line is missing")
            val outbox = dao.localGrnSyncOutbox(draft.scope, line.grnClientRef)
            val mapping = dao.localGrnRemoteLotMapping(draft.scope, line.grnClientRef, line.grnLineNumber)
            val reconciledCost = dao.localGrnCostReconciliation(draft.scope, line.grnClientRef, line.grnLineNumber)
            require(outbox?.state == "verified" && mapping != null && mapping.productId == line.productId &&
                reconciledCost != null && reconciledCost.remoteRemainingQuantityMilli == grn.quantityMilli &&
                reconciledCost.remoteRemainingCostPaise == reconciledCost.remoteTotalCostPaise &&
                grn.productId == line.productId && !grn.costPending
            ) { "Purchase invoice requires a Worker-verified, locally mapped GRN line" }
            val provisionalCost = LocalGrnCostPolicy.totalCostPaise(reconciledCost.remoteUnitCostPaise, line.quantityMilli)
            val abovePoCost = line.taxablePaise > provisionalCost
            val grnHeader = dao.localGrn(draft.scope, line.grnClientRef)
                ?: throw IllegalStateException("Matched local GRN header is missing")
            require(line.invoicePriceApproved == abovePoCost &&
                (!abovePoCost || (draft.actorUserId != grnHeader.actorUserId && !line.invoicePriceApprovalReason.isNullOrBlank()))
            ) { "Invoice price above PO cost requires a distinct owner and a saved reason" }
            val alreadyMatched = dao.localGrnInvoicedQuantity(draft.scope, line.grnClientRef, line.grnLineNumber)
            require(Math.addExact(alreadyMatched, line.quantityMilli) <= grn.quantityMilli) {
                "Purchase invoice quantity exceeds the locally saved GRN receipt"
            }
        }
        dao.insertLocalPurchaseInvoice(
            LocalPurchaseInvoiceEntity(
                scope = draft.scope,
                clientRef = draft.clientRef,
                supplierId = draft.supplierId,
                businessDate = draft.businessDate,
                supplierInvoiceNo = draft.supplierInvoiceNo,
                taxablePaise = draft.taxablePaise,
                sourceJson = sourceJson,
                actorUserId = draft.actorUserId,
                createdAtMillis = draft.createdAtMillis,
            ),
        )
        LocalPurchaseInvoicePrepareResult.PREPARED
    }

    suspend fun reject(draft: LocalPurchaseInvoiceDraft): Boolean = db.withTransaction {
        val dao = db.dao()
        val existing = dao.localPurchaseInvoice(draft.scope, draft.clientRef) ?: return@withTransaction false
        if (!sameIdentity(existing, draft, sourceJson(draft))) throw LocalPurchaseInvoiceIdentityConflict(draft.clientRef)
        dao.rejectLocalPurchaseInvoice(draft.scope, draft.clientRef) == 1
    }

    suspend fun complete(
        draft: LocalPurchaseInvoiceDraft,
        receipt: LocalPurchaseInvoiceReceipt,
    ): LocalPurchaseInvoicePostResult = db.withTransaction {
        validateDraft(draft)
        val dao = db.dao()
        val source = sourceJson(draft)
        val existing = dao.localPurchaseInvoice(draft.scope, draft.clientRef)
            ?: throw IllegalStateException("Purchase invoice mirror was not prepared before Worker posting")
        if (!sameIdentity(existing, draft, source)) throw LocalPurchaseInvoiceIdentityConflict(draft.clientRef)
        if (existing.state == "verified") {
            verifyExisting(draft, existing, receipt)
            return@withTransaction LocalPurchaseInvoicePostResult.ALREADY_POSTED
        }
        if (existing.state != "pending") throw LocalPurchaseInvoiceRejected(draft.clientRef)
        require(receipt.remotePurchaseId in 1..MAX_SAFE_INTEGER && receipt.supplierId == draft.supplierId &&
            receipt.supplierName == draft.supplierName && receipt.businessDate == draft.businessDate &&
            receipt.supplierInvoiceNo == draft.supplierInvoiceNo && receipt.taxablePaise == draft.taxablePaise &&
            receipt.totalPaise >= receipt.taxablePaise && receipt.matches.size == draft.lines.size
        ) { "Worker purchase receipt does not match the prepared invoice" }

        val requests = draft.lines.associateBy { it.remoteGrnLineId }
        val seenGrnLines = mutableSetOf<String>()
        val persistedMatches = receipt.matches.mapIndexed { index, match ->
            val request = requests[match.remoteGrnLineId]
                ?: throw IllegalStateException("Worker returned an unknown GRN invoice match")
            require(match.grnClientRef == request.grnClientRef && match.grnLineNumber == request.grnLineNumber &&
                match.productId == request.productId && match.quantityMilli == request.quantityMilli
            ) { "Worker GRN match does not match the prepared source line" }
            require(seenGrnLines.add("${match.grnClientRef}/${match.grnLineNumber}")) {
                "Worker repeated a GRN source line in the invoice response"
            }
            val grn = dao.localGrnLine(draft.scope, match.grnClientRef, match.grnLineNumber)
                ?: throw IllegalStateException("Matched local GRN line is missing")
            val outbox = dao.localGrnSyncOutbox(draft.scope, match.grnClientRef)
            val mapping = dao.localGrnRemoteLotMapping(draft.scope, match.grnClientRef, match.grnLineNumber)
            val reconciledCost = dao.localGrnCostReconciliation(draft.scope, match.grnClientRef, match.grnLineNumber)
            require(outbox?.state == "verified" && mapping != null && mapping.productId == match.productId &&
                reconciledCost != null && reconciledCost.remoteRemainingQuantityMilli == grn.quantityMilli &&
                reconciledCost.remoteRemainingCostPaise == reconciledCost.remoteTotalCostPaise &&
                mapping.remoteLotId > 0L && grn.productId == match.productId &&
                grn.costSource in setOf("approved_po", "delivery_document", "last_approved_invoice") &&
                !grn.costPending
            ) { "G2 match source is not the verified approved-PO GRN line" }
            val alreadyMatched = dao.localGrnInvoicedQuantity(draft.scope, match.grnClientRef, match.grnLineNumber)
            require(Math.addExact(alreadyMatched, match.quantityMilli) <= grn.quantityMilli)
            val priorMatches = dao.localGrnInvoiceMatches(draft.scope, match.grnClientRef, match.grnLineNumber)
            val priorProvisionalCost = priorMatches.fold(0L) { total, prior ->
                Math.addExact(total, prior.provisionalCostPaise)
            }
            val expectedCumulativeProvisional = LocalGrnCostPolicy.totalCostPaise(
                reconciledCost.remoteUnitCostPaise,
                Math.addExact(alreadyMatched, match.quantityMilli),
            )
            require(expectedCumulativeProvisional - priorProvisionalCost == match.provisionalCostPaise)
            require(match.matchedOnHandQuantityMilli in 0..match.quantityMilli && match.invoiceCostPaise >= 0L)
            val variance = Math.subtractExact(match.invoiceCostPaise, match.provisionalCostPaise)
            require(Math.addExact(match.inventoryVariancePaise, match.cogsVariancePaise) == variance) {
                "Worker G2 variance does not reconcile to the exact invoice cost"
            }
            val localLot = dao.localFifoLot(draft.scope, grn.lotId)
                ?: throw IllegalStateException("Matched local FIFO lot is missing")
            require(localLot.qtyRemainingMilli == match.matchedOnHandQuantityMilli) {
                "Local and Worker on-hand quantities differ; invoice variance cannot be mirrored safely"
            }
            val priorInventoryVariance = priorMatches
                .fold(0L) { total, prior -> Math.addExact(total, prior.inventoryVariancePaise) }
            val soldCost = dao.localFifoLotSoldCost(draft.scope, grn.lotId)
            val expectedLocalCost = Math.addExact(Math.subtractExact(reconciledCost.remoteTotalCostPaise, soldCost), priorInventoryVariance)
            require(localLot.costRemainingPaise == expectedLocalCost) {
                "Local FIFO value differs from its immutable GRN/sale history"
            }
            check(dao.applyLocalFifoCostVariance(draft.scope, grn.lotId, match.inventoryVariancePaise) == 1) {
                "Local FIFO cost variance would make the lot value invalid"
            }
            LocalPurchaseGrnMatchEntity(
                scope = draft.scope,
                purchaseClientRef = draft.clientRef,
                lineNumber = index + 1,
                remotePurchaseLineId = match.remotePurchaseLineId,
                matchedStartQuantityMilli = match.matchedStartQuantityMilli,
                grnClientRef = match.grnClientRef,
                grnLineNumber = match.grnLineNumber,
                productId = match.productId,
                invoiceTaxablePaise = match.invoiceTaxablePaise,
                invoiceCgstPaise = match.invoiceCgstPaise,
                invoiceSgstPaise = match.invoiceSgstPaise,
                invoiceIgstPaise = match.invoiceIgstPaise,
                matchedQuantityMilli = match.quantityMilli,
                matchedOnHandQuantityMilli = match.matchedOnHandQuantityMilli,
                provisionalCostPaise = match.provisionalCostPaise,
                invoiceCostPaise = match.invoiceCostPaise,
                inventoryVariancePaise = match.inventoryVariancePaise,
                cogsVariancePaise = match.cogsVariancePaise,
            )
        }
        val validatedVoucher = LocalLedgerPostingPolicy.validate(receipt.voucherLines).lines
        dao.insertLocalPurchaseGrnMatches(persistedMatches)
        LocalLedgerRepository(db).postWithinTransaction(
            LocalJournalVoucherDraft(
                scope = draft.scope,
                clientRef = draft.clientRef,
                type = "purchase",
                reference = draft.supplierInvoiceNo?.let { "${draft.supplierName}:$it" },
                narration = "Purchase ${draft.supplierInvoiceNo.orEmpty()}".trim(),
                date = draft.businessDate,
                postedAtMillis = draft.createdAtMillis,
                actorUserId = draft.actorUserId,
            ),
            validatedVoucher,
        )
        check(dao.verifyLocalPurchaseInvoice(draft.scope, draft.clientRef, receipt.remotePurchaseId, receipt.totalPaise) == 1) {
            "Purchase invoice mirror state changed during posting"
        }
        dao.clearReportSnapshots(draft.scope)
        LocalPurchaseInvoicePostResult.POSTED
    }

    private suspend fun verifyExisting(
        draft: LocalPurchaseInvoiceDraft,
        invoice: LocalPurchaseInvoiceEntity,
        receipt: LocalPurchaseInvoiceReceipt,
    ) {
        require(invoice.remotePurchaseId == receipt.remotePurchaseId && invoice.totalPaise == receipt.totalPaise)
        val storedMatches = db.dao().localPurchaseGrnMatches(draft.scope, draft.clientRef)
        require(storedMatches.size == receipt.matches.size && storedMatches.zip(receipt.matches).all { (stored, expected) ->
            stored.remotePurchaseLineId == expected.remotePurchaseLineId && stored.grnClientRef == expected.grnClientRef &&
                stored.matchedStartQuantityMilli == expected.matchedStartQuantityMilli &&
            stored.grnLineNumber == expected.grnLineNumber && stored.productId == expected.productId &&
                stored.invoiceTaxablePaise == expected.invoiceTaxablePaise &&
                stored.invoiceCgstPaise == expected.invoiceCgstPaise &&
                stored.invoiceSgstPaise == expected.invoiceSgstPaise && stored.invoiceIgstPaise == expected.invoiceIgstPaise &&
                stored.matchedQuantityMilli == expected.quantityMilli &&
                stored.matchedOnHandQuantityMilli == expected.matchedOnHandQuantityMilli &&
                stored.provisionalCostPaise == expected.provisionalCostPaise &&
                stored.invoiceCostPaise == expected.invoiceCostPaise &&
                stored.inventoryVariancePaise == expected.inventoryVariancePaise && stored.cogsVariancePaise == expected.cogsVariancePaise
        })
        val voucher = db.dao().localLedgerVoucher(draft.scope, draft.clientRef)
            ?: throw IllegalStateException("Verified purchase invoice is missing its local ledger voucher")
        val lines = db.dao().localLedgerLines(draft.scope, draft.clientRef).map {
            LocalJournalLine(it.accountCode, it.debitPaise, it.creditPaise)
        }
        require(voucher.type == "purchase" && voucher.date == draft.businessDate &&
            voucher.totalPaise == receipt.voucherLines.sumOf { it.debitPaise } &&
            lines == LocalLedgerPostingPolicy.validate(receipt.voucherLines).lines
        ) { "Existing local purchase invoice does not match its Worker response" }
    }

    private fun sameIdentity(
        stored: LocalPurchaseInvoiceEntity,
        draft: LocalPurchaseInvoiceDraft,
        expectedSource: String,
    ): Boolean = stored.scope == draft.scope && stored.clientRef == draft.clientRef &&
        stored.supplierId == draft.supplierId && stored.businessDate == draft.businessDate &&
        stored.supplierInvoiceNo == draft.supplierInvoiceNo && stored.taxablePaise == draft.taxablePaise &&
        stored.actorUserId == draft.actorUserId && stored.sourceJson == expectedSource

    private fun validateDraft(draft: LocalPurchaseInvoiceDraft) {
        require(draft.scope.isNotBlank() && draft.clientRef.isNotBlank() && draft.clientRef.length <= 255)
        require(draft.supplierId > 0 && draft.supplierName.isNotBlank() && draft.actorUserId > 0)
        require(draft.supplierState.isNotBlank() && draft.paymentMode in setOf("cash", "bank", "upi", "card", "credit"))
        require(runCatching { LocalDate.parse(draft.businessDate) }.isSuccess)
        require(draft.createdAtMillis > 0L && draft.taxablePaise > 0L && draft.taxablePaise <= MAX_SAFE_INTEGER)
        require(draft.lines.isNotEmpty() && draft.lines.size <= MAX_LINES)
        require(draft.lines.all {
            it.productId.isNotBlank() && it.quantityMilli in 1..MAX_QUANTITY_MILLI && it.taxablePaise > 0L &&
                it.remoteGrnLineId in 1..MAX_SAFE_INTEGER && it.grnClientRef.isNotBlank() && it.grnLineNumber > 0 &&
                (it.invoicePriceApproved && !it.invoicePriceApprovalReason.isNullOrBlank() ||
                    !it.invoicePriceApproved && it.invoicePriceApprovalReason == null)
        })
        require(draft.lines.map { it.remoteGrnLineId }.toSet().size == draft.lines.size)
        require(draft.lines.fold(0L) { total, line -> Math.addExact(total, line.taxablePaise) } == draft.taxablePaise)
    }

    private fun sourceJson(draft: LocalPurchaseInvoiceDraft): String = sourceJsonFor(draft)

    companion object {
        private const val MAX_SAFE_INTEGER = 9_007_199_254_740_991L
        private const val MAX_QUANTITY_MILLI = 100_000_000L
        private const val MAX_LINES = 200

        fun clientRefFor(draft: LocalPurchaseInvoiceDraft): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest("${draft.scope}|${sourceJsonFor(draft)}".toByteArray(Charsets.UTF_8))
            return "purchase-${digest.joinToString("") { "%02x".format(it) }}"
        }

        private fun sourceJsonFor(draft: LocalPurchaseInvoiceDraft): String = JSONObject()
            .put("source_type", "worker_purchase_invoice_grn_match")
            .put("supplier_id", draft.supplierId)
            .put("supplier_name", draft.supplierName)
            .put("supplier_gstin", draft.supplierGstin ?: JSONObject.NULL)
            .put("business_date", draft.businessDate)
            .put("supplier_invoice_no", draft.supplierInvoiceNo ?: JSONObject.NULL)
            .put("supplier_state", draft.supplierState)
            .put("payment_mode", draft.paymentMode)
            .put("taxable_paise", draft.taxablePaise)
            .put("actor_user_id", draft.actorUserId)
            .put("lines", JSONArray().apply {
                draft.lines.forEach { line ->
                    put(JSONObject()
                        .put("product_id", line.productId)
                        .put("quantity_milli", line.quantityMilli)
                        .put("taxable_paise", line.taxablePaise)
                        .put("remote_grn_line_id", line.remoteGrnLineId)
                        .put("grn_client_ref", line.grnClientRef)
                        .put("grn_line_number", line.grnLineNumber)
                        .put("invoice_price_approved", line.invoicePriceApproved)
                        .put("invoice_price_approval_reason", line.invoicePriceApprovalReason ?: JSONObject.NULL))
                }
            })
            .toString()
    }
}
