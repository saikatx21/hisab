package com.example.pos.ledger

import androidx.room.withTransaction
import com.example.pos.data.LocalSaleDocumentEntity
import com.example.pos.data.LocalSaleFifoAllocationEntity
import com.example.pos.data.LocalSaleVerificationOutboxEntity
import com.example.pos.data.PosDb
import java.time.LocalDate

data class LocalSalePostingLine(
    val productId: String,
    val kind: String,
    val quantityMilli: Long,
    val locationId: String? = null,
)

data class LocalSalePostingDraft(
    val scope: String,
    val deviceId: String,
    val clientRef: String,
    val businessDate: String,
    val financialYear: String,
    val invoiceSeries: String,
    val createdAtMillis: Long,
    val totalPaise: Long,
    val paymentMode: String,
    val settlements: List<Pair<String, Long>>? = null,
    val partyId: String? = null,
    val goodsTaxablePaise: Long,
    val serviceTaxablePaise: Long,
    val cgstPaise: Long,
    val sgstPaise: Long,
    val igstPaise: Long,
    val roundOffPaise: Long,
    val sourceJson: String,
    val calculationJson: String,
    val lines: List<LocalSalePostingLine>,
)

enum class LocalSalePostResult { POSTED, ALREADY_POSTED }

class LocalSaleIdentityConflict(clientRef: String) :
    IllegalStateException("Sale client reference was already used with different content: $clientRef")

/** Commits sale source, FIFO consumption, ledger voucher, and verifier outbox as one Room transaction. */
class LocalSalePostingRepository(private val db: PosDb) {
    suspend fun post(draft: LocalSalePostingDraft): LocalSalePostResult = db.withTransaction {
        validateDraft(draft)
        val dao = db.dao()
        val existing = dao.localSaleDocument(draft.scope, draft.clientRef)
        if (existing != null) {
            val identical = LocalSaleRetryIdentityPolicy.isSameSale(
                existing = LocalSaleRetryIdentity(
                    scope = existing.scope,
                    clientRef = existing.clientRef,
                    deviceId = existing.deviceId,
                    businessDate = existing.businessDate,
                    totalPaise = existing.totalPaise,
                    paymentMode = existing.paymentMode,
                    partyId = existing.partyId,
                    sourceJson = existing.sourceJson,
                    calculationJson = existing.calculationJson,
                ),
                retry = LocalSaleRetryIdentity(
                    scope = draft.scope,
                    clientRef = draft.clientRef,
                    deviceId = draft.deviceId,
                    businessDate = draft.businessDate,
                    totalPaise = draft.totalPaise,
                    paymentMode = draft.paymentMode,
                    partyId = draft.partyId,
                    sourceJson = draft.sourceJson,
                    calculationJson = draft.calculationJson,
                ),
            )
            if (!identical || dao.localLedgerVoucher(draft.scope, draft.clientRef) == null) {
                throw LocalSaleIdentityConflict(draft.clientRef)
            }
            return@withTransaction LocalSalePostResult.ALREADY_POSTED
        }

        check(dao.localBootstrapState(draft.scope)?.ready == true) {
            "Complete company bootstrap is required before local posting"
        }
        check(dao.pendingLocalPurchaseInvoiceMirrorCount(draft.scope) == 0) {
            "A supplier invoice is waiting for its local ledger/FIFO mirror"
        }
        check(dao.pendingLocalPurchaseDebitNoteCount(draft.scope) == 0) {
            "A supplier return is waiting for its local stock/ledger mirror"
        }
        require(DEVICE_ID.matches(draft.deviceId)) { "An enrolled device identity is required for local posting" }

        val allLots = dao.allLocalFifoLots(draft.scope)
        val allowedPendingSaleLotIds = dao.localGrnPendingSaleOverrideLotIds(draft.scope).toSet()
        val fifoPlans = draft.lines.mapIndexed { lineNumber, line ->
            val product = dao.product(line.productId)
                ?: throw IllegalStateException("Sale item is missing from the local company catalogue")
            require(product.kind == line.kind) { "Sale item kind does not match the cached company catalogue" }
            lineNumber to LocalFifoConsumePolicy.plan(
                scope = draft.scope,
                productId = line.productId,
                kind = line.kind,
                requestedMilli = line.quantityMilli,
                lots = allLots,
                locationId = line.locationId,
                allowedPendingSaleLotIds = allowedPendingSaleLotIds,
            )
        }
        val cogsPaise = fifoPlans.fold(0L) { total, (_, plan) -> Math.addExact(total, plan.cogsPaise) }
        val saleLines = LocalSaleVoucherPolicy.build(
            totalPaise = draft.totalPaise,
            goodsTaxablePaise = draft.goodsTaxablePaise,
            serviceTaxablePaise = draft.serviceTaxablePaise,
            cgstPaise = draft.cgstPaise,
            sgstPaise = draft.sgstPaise,
            igstPaise = draft.igstPaise,
            roundOffPaise = draft.roundOffPaise,
            cogsPaise = cogsPaise,
            paymentMode = draft.paymentMode,
            settlements = draft.settlements,
        )

        val number = dao.allocateLocalVoucherNumber(
            scope = draft.scope,
            financialYear = draft.financialYear,
            series = draft.invoiceSeries,
        )
        val deviceSequence = Math.addExact(dao.lastLocalSaleDeviceSequence(draft.scope, draft.deviceId) ?: 0L, 1L)
        val invoiceNumber = LocalInvoiceNumberPolicy.format(draft.invoiceSeries, draft.financialYear, number)
        draft.lines.filter { it.kind == "good" }.forEach { line ->
            check(
                dao.decrementStockIfAvailable(line.productId, line.quantityMilli) == 1,
            ) { "Cached stock projection changed while posting sale" }
        }
        fifoPlans.forEach { (_, plan) ->
            plan.allocations.forEach { allocation ->
                val original = allLots.single { it.lotId == allocation.lotId }
                val updated = plan.remainingLots.single { it.lotId == allocation.lotId }
                check(
                    dao.updateLocalFifoLotIfUnchanged(
                        scope = draft.scope,
                        lotId = allocation.lotId,
                        expectedQtyMilli = original.qtyRemainingMilli,
                        expectedCostPaise = original.costRemainingPaise,
                        qtyRemainingMilli = updated.qtyRemainingMilli,
                        costRemainingPaise = updated.costRemainingPaise,
                    ) == 1,
                ) { "FIFO lot changed while posting sale" }
            }
        }

        dao.insertLocalSaleDocument(
            LocalSaleDocumentEntity(
                scope = draft.scope,
                clientRef = draft.clientRef,
                businessDate = draft.businessDate,
                documentNumber = invoiceNumber,
                totalPaise = draft.totalPaise,
                paymentMode = draft.paymentMode,
                partyId = draft.partyId,
                sourceJson = draft.sourceJson,
                calculationJson = draft.calculationJson,
                createdAtMillis = draft.createdAtMillis,
                deviceId = draft.deviceId,
                deviceSequence = deviceSequence,
            ),
        )
        val fifoAllocations = fifoPlans.flatMap { (lineNumber, plan) ->
            plan.allocations.mapIndexed { allocationNumber, allocation ->
                LocalSaleFifoAllocationEntity(
                    scope = draft.scope,
                    clientRef = draft.clientRef,
                    lineNumber = lineNumber,
                    allocationNumber = allocationNumber,
                    lotId = allocation.lotId,
                    qtyMilli = allocation.qtyMilli,
                    costPaise = allocation.costPaise,
                )
            }
        }
        if (fifoAllocations.isNotEmpty()) dao.insertLocalSaleFifoAllocations(fifoAllocations)

        LocalLedgerRepository(db).postWithinTransaction(
            draft = LocalJournalVoucherDraft(
                scope = draft.scope,
                clientRef = draft.clientRef,
                type = "sale",
                reference = invoiceNumber,
                narration = "Sale $invoiceNumber",
                date = draft.businessDate,
                postedAtMillis = draft.createdAtMillis,
            ),
            lines = saleLines,
        )
        dao.insertLocalSaleOutbox(
            LocalSaleVerificationOutboxEntity(
                scope = draft.scope,
                clientRef = draft.clientRef,
                businessDate = draft.businessDate,
                createdAtMillis = draft.createdAtMillis,
            ),
        )
        LocalSalePostResult.POSTED
    }

    private fun validateDraft(draft: LocalSalePostingDraft) {
        require(draft.scope.isNotBlank() && draft.clientRef.isNotBlank()) { "Sale company scope and client reference are required" }
        require(runCatching { LocalDate.parse(draft.businessDate) }.isSuccess) {
            "Sale business date must be a real ISO calendar date"
        }
        require(draft.financialYear.isNotBlank() && draft.invoiceSeries.isNotBlank()) { "Sale invoice series and financial year are required" }
        require(draft.createdAtMillis > 0L) { "Sale timestamp must be positive" }
        require(draft.sourceJson.toByteArray(Charsets.UTF_8).size in 2..1_048_576) { "Sale source snapshot is empty or too large" }
        require(draft.calculationJson.toByteArray(Charsets.UTF_8).size in 2..1_048_576) { "Sale calculation snapshot is empty or too large" }
        require(draft.lines.isNotEmpty() && draft.lines.map { it.productId }.distinct().size == draft.lines.size) {
            "Sale needs unique product lines"
        }
        require(draft.lines.all { it.productId.isNotBlank() && it.quantityMilli > 0L }) { "Sale product and quantity are required" }
    }

    private companion object {
        val DEVICE_ID = Regex("^[0-9a-f]{64}$")
    }
}
