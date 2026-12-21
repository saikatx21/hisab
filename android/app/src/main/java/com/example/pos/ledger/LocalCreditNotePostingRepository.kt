package com.example.pos.ledger

import androidx.room.withTransaction
import com.example.pos.data.LocalCreditNoteEntity
import com.example.pos.data.LocalLedgerVoucherEntity
import com.example.pos.data.LocalSaleDocumentEntity
import com.example.pos.data.LocalSaleFifoAllocationEntity
import com.example.pos.data.PosDb
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

data class LocalCreditNoteLineRequest(
    val saleLineNumber: Int,
    val quantityMilli: Long,
)

data class LocalCreditNotePostingDraft(
    val scope: String,
    val clientRef: String,
    val originalSaleClientRef: String,
    val businessDate: String,
    val financialYear: String,
    val series: String,
    val postedAtMillis: Long,
    val actorUserId: Int,
    val refundMode: String,
    val narration: String,
    val lines: List<LocalCreditNoteLineRequest>,
    val taxAdjusted: Boolean = false,
    val financialYearStart: String = "04-01",
)

data class LocalCreditNotePostResult(
    val ledgerResult: LocalLedgerPostResult,
    val documentNumber: String,
)

class LocalCreditNoteIdentityConflict(clientRef: String) :
    IllegalStateException("Credit-note client reference was already used with different content: $clientRef")

/** Posts a commercial local credit note with immutable source, FIFO restore, and ledger in one Room transaction. */
class LocalCreditNotePostingRepository(private val db: PosDb) {
    suspend fun post(draft: LocalCreditNotePostingDraft): LocalCreditNotePostResult = db.withTransaction {
        validateDraft(draft)
        val dao = db.dao()
        check(dao.localBootstrapState(draft.scope)?.ready == true) {
            "Complete company bootstrap is required before local credit-note posting"
        }
        val sourceJson = sourceJson(draft)
        val existing = dao.localCreditNote(draft.scope, draft.clientRef)
        if (existing != null) {
            val voucher = dao.localLedgerVoucher(draft.scope, draft.clientRef)
            if (existing.sourceJson != sourceJson || voucher?.type != "credit_note") {
                throw LocalCreditNoteIdentityConflict(draft.clientRef)
            }
            return@withTransaction LocalCreditNotePostResult(LocalLedgerPostResult.ALREADY_POSTED, existing.documentNumber)
        }

        val sale = dao.localSaleDocument(draft.scope, draft.originalSaleClientRef)
            ?: throw IllegalArgumentException("Original sale is not available in this company’s local history")
        require(dao.localLedgerVoucher(draft.scope, sale.clientRef)?.type == "sale") {
            "Original local sale is not posted to the ledger"
        }
        require(draft.businessDate >= sale.businessDate) { "Credit-note date cannot precede the original sale" }
        val originalCalculation = JSONObject(sale.calculationJson)
        val originalLines = parseOriginalLines(originalCalculation)
        require(sale.totalPaise in 1..9_007_199_254_740_991L && originalLines.isNotEmpty()) {
            "Original sale snapshot has no returnable value"
        }
        val originalGross = sumSafe(originalLines.map { line ->
            addSafe(line.taxablePaise, addSafe(line.cgstPaise, addSafe(line.sgstPaise, line.igstPaise)))
        })
        require(addSignedSafe(originalGross, safeSignedJsonLong(originalCalculation, "round_off_paise")) == sale.totalPaise) {
            "Original sale snapshot total does not match its saved lines"
        }
        val priorNotes = dao.localCreditNotesForSale(draft.scope, sale.clientRef)
        val previousByLine = priorNotes.flatMap { parseReturnLines(JSONObject(it.calculationJson)) }
            .groupBy(ReturnedLine::saleLineNumber)
        val saleAllocations = dao.localSaleFifoAllocations(draft.scope, sale.clientRef)
        val allLots = dao.allLocalFifoLots(draft.scope).associateBy { it.lotId }

        val requested = draft.lines.associateBy(LocalCreditNoteLineRequest::saleLineNumber)
        val calculatedLines = mutableListOf<CalculatedReturnLine>()
        var goodsTaxable = 0L
        var serviceTaxable = 0L
        var cgst = 0L
        var sgst = 0L
        var igst = 0L
        var cogs = 0L

        draft.lines.forEach { request ->
            val original = originalLines.getOrNull(request.saleLineNumber)
                ?: throw IllegalArgumentException("Requested credit-note sale line does not exist")
            val previous = previousByLine[request.saleLineNumber].orEmpty()
            val returnedQty = sumSafe(previous.map(ReturnedLine::quantityMilli))
            val returnedTaxable = sumSafe(previous.map(ReturnedLine::taxablePaise))
            val returnedCgst = sumSafe(previous.map(ReturnedLine::cgstPaise))
            val returnedSgst = sumSafe(previous.map(ReturnedLine::sgstPaise))
            val returnedIgst = sumSafe(previous.map(ReturnedLine::igstPaise))
            val remainingQty = original.quantityMilli - returnedQty
            require(remainingQty > 0L && request.quantityMilli <= remainingQty) {
                "Requested quantity exceeds the remaining returnable sale quantity"
            }
            val taxable = LocalCreditNoteReturnAmountsPolicy.portion(original.taxablePaise - returnedTaxable, request.quantityMilli, remainingQty)
            val lineCgst = LocalCreditNoteReturnAmountsPolicy.portion(original.cgstPaise - returnedCgst, request.quantityMilli, remainingQty)
            val lineSgst = LocalCreditNoteReturnAmountsPolicy.portion(original.sgstPaise - returnedSgst, request.quantityMilli, remainingQty)
            val lineIgst = LocalCreditNoteReturnAmountsPolicy.portion(original.igstPaise - returnedIgst, request.quantityMilli, remainingQty)
            val allocations = if (original.kind == "good") {
                val originalAllocations = saleAllocations.filter { it.lineNumber == request.saleLineNumber }
                    .map { LocalCreditNoteSaleAllocation(it.allocationNumber, it.lotId, it.qtyMilli, it.costPaise) }
                require(sumSafe(originalAllocations.map(LocalCreditNoteSaleAllocation::qtyMilli)) == original.quantityMilli) {
                    "Original FIFO allocation quantity does not match the saved sale line"
                }
                LocalCreditNoteFifoReturnPolicy.plan(
                    saleAllocations = originalAllocations,
                    previousReturns = previous.flatMap(ReturnedLine::allocations),
                    requestedQtyMilli = request.quantityMilli,
                ).allocations
            } else {
                require(original.kind == "service") { "Unsupported original sale line kind" }
                emptyList()
            }
            val lineCogs = sumSafe(allocations.map(LocalCreditNoteReturnAllocation::costPaise))
            if (original.kind == "good") goodsTaxable = addSafe(goodsTaxable, taxable)
            else serviceTaxable = addSafe(serviceTaxable, taxable)
            cgst = addSafe(cgst, lineCgst)
            sgst = addSafe(sgst, lineSgst)
            igst = addSafe(igst, lineIgst)
            cogs = addSafe(cogs, lineCogs)
            calculatedLines += CalculatedReturnLine(
                request.saleLineNumber, request.quantityMilli, taxable, lineCgst, lineSgst, lineIgst, lineCogs, allocations,
            )
        }

        val finalReturn = originalLines.withIndex().all { (lineNumber, original) ->
            val remaining = original.quantityMilli - sumSafe(previousByLine[lineNumber].orEmpty().map(ReturnedLine::quantityMilli))
            remaining == (requested[lineNumber]?.quantityMilli ?: 0L)
        }
        val previousCredited = sumSafe(priorNotes.map(LocalCreditNoteEntity::totalPaise))
        val previousGross = sumSafe(priorNotes.map { note ->
            parseReturnLines(JSONObject(note.calculationJson)).fold(0L) { total, line ->
                addSafe(total, addSafe(line.taxablePaise, addSafe(line.cgstPaise, addSafe(line.sgstPaise, line.igstPaise))))
            }
        })
        val gross = addSafe(addSafe(goodsTaxable, serviceTaxable), addSafe(addSafe(cgst, sgst), igst))
        val rounded = LocalCreditNoteReturnAmountsPolicy.total(
            originalTotalPaise = sale.totalPaise,
            originalRoundOffPaise = safeSignedJsonLong(originalCalculation, "round_off_paise"),
            previouslyCreditedPaise = previousCredited,
            previouslyReturnedGrossPaise = previousGross,
            currentGrossPaise = gross,
            finalReturn = finalReturn,
        )
        require(rounded.totalPaise > 0L) { "Credit-note refund total must be positive" }
        val accountCodes = dao.localLedgerAccounts(draft.scope).map { it.accountCode }.toSet()
        val journalLines = LocalCreditNotePolicy.voucherLines(
            totalPaise = rounded.totalPaise,
            goodsTaxablePaise = goodsTaxable,
            serviceTaxablePaise = serviceTaxable,
            cgstPaise = cgst,
            sgstPaise = sgst,
            igstPaise = igst,
            roundOffPaise = rounded.roundOffPaise,
            cogsReversedPaise = cogs,
            refundMode = draft.refundMode,
            taxAdjusted = false,
            stockReturnMode = "original_lot",
            availableAccounts = accountCodes,
        )

        val noteNumber = LocalInvoiceNumberPolicy.format(
            draft.series,
            draft.financialYear,
            dao.allocateLocalVoucherNumber(draft.scope, draft.financialYear, draft.series),
        )
        restoreReturnedStock(draft.scope, calculatedLines, originalLines, allLots)
        val result = LocalLedgerRepository(db).postWithinTransaction(
            LocalJournalVoucherDraft(
                scope = draft.scope,
                clientRef = draft.clientRef,
                type = "credit_note",
                reference = noteNumber,
                narration = draft.narration.ifBlank { "Credit note $noteNumber" },
                date = draft.businessDate,
                postedAtMillis = draft.postedAtMillis,
                actorUserId = draft.actorUserId,
            ),
            journalLines,
        )
        dao.insertLocalCreditNote(
            LocalCreditNoteEntity(
                scope = draft.scope,
                clientRef = draft.clientRef,
                originalSaleClientRef = sale.clientRef,
                businessDate = draft.businessDate,
                documentNumber = noteNumber,
                totalPaise = rounded.totalPaise,
                refundMode = draft.refundMode,
                taxAdjusted = false,
                sourceJson = sourceJson,
                calculationJson = calculationJson(rounded, gross, calculatedLines),
                createdAtMillis = draft.postedAtMillis,
                actorUserId = draft.actorUserId,
            ),
        )
        LocalCreditNotePostResult(result, noteNumber)
    }

    private suspend fun restoreReturnedStock(
        scope: String,
        lines: List<CalculatedReturnLine>,
        originalLines: List<OriginalSaleLine>,
        currentLots: Map<Long, com.example.pos.data.LocalFifoLotEntity>,
    ) {
        val dao = db.dao()
        val lotAdds = lines.flatMap { line -> line.allocations.map { line.saleLineNumber to it } }
            .groupBy { it.second.lotId }
        lotAdds.forEach { (lotId, entries) ->
            val original = currentLots[lotId] ?: throw IllegalStateException("Original FIFO lot is missing")
            require(entries.all { (lineNumber, _) -> original.productId == originalLines[lineNumber].productId }) {
                "Original FIFO allocation no longer matches its sale item"
            }
            val qty = sumSafe(entries.map { it.second.qtyMilli })
            val cost = sumSafe(entries.map { it.second.costPaise })
            val updatedQty = addSafe(original.qtyRemainingMilli, qty)
            val updatedCost = addSafe(original.costRemainingPaise, cost)
            check(dao.updateLocalFifoLotIfUnchanged(
                scope, lotId, original.qtyRemainingMilli, original.costRemainingPaise, updatedQty, updatedCost,
            ) == 1) { "FIFO lot changed while restoring returned stock" }
        }
        lines.filter { originalLines[it.saleLineNumber].kind == "good" }
            .groupBy { originalLines[it.saleLineNumber].productId }.forEach { (productId, productLines) ->
                val quantity = sumSafe(productLines.map(CalculatedReturnLine::quantityMilli))
                check(dao.incrementStockIfAvailable(productId, quantity) == 1) {
                    "Cached item quantity cannot accept the returned stock"
                }
            }
    }

    private fun validateDraft(draft: LocalCreditNotePostingDraft) {
        require(draft.scope.isNotBlank() && draft.clientRef.isNotBlank() && draft.originalSaleClientRef.isNotBlank())
        require(draft.clientRef.length <= 128 && draft.originalSaleClientRef.length <= 128)
        require(runCatching { LocalDate.parse(draft.businessDate) }.isSuccess) { "Credit-note date must be a valid ISO date" }
        require(draft.financialYear.matches(Regex("\\d{2}-\\d{2}")))
        require(
            LocalInvoiceNumberPolicy.financialYear(LocalDate.parse(draft.businessDate), draft.financialYearStart) == draft.financialYear,
        ) { "Credit-note financial year does not match its business date" }
        require(draft.series.matches(Regex("[A-Za-z0-9/-]{1,5}")) && draft.series.length + 11 <= 16)
        require(draft.postedAtMillis > 0L && draft.actorUserId > 0)
        require(!draft.taxAdjusted) { "GST-adjusted credit notes require the Worker compliance-evidence flow" }
        require(draft.refundMode in setOf("cash", "bank", "card", "upi", "credit")) {
            "Local credit-note refund mode is unsupported"
        }
        require(draft.narration.length <= 500 && draft.lines.isNotEmpty() && draft.lines.size <= 200)
        require(draft.lines.all { it.saleLineNumber >= 0 && it.quantityMilli > 0L })
        require(draft.lines.map(LocalCreditNoteLineRequest::saleLineNumber).distinct().size == draft.lines.size) {
            "A sale line can appear only once in a credit note"
        }
    }

    private fun sourceJson(draft: LocalCreditNotePostingDraft): String = JSONObject()
        .put("original_sale_client_ref", draft.originalSaleClientRef)
        .put("business_date", draft.businessDate)
        .put("financial_year", draft.financialYear)
        .put("financial_year_start", draft.financialYearStart)
        .put("series", draft.series)
        .put("actor_user_id", draft.actorUserId)
        .put("refund_mode", draft.refundMode)
        .put("tax_adjusted", false)
        .put("narration", draft.narration)
        .put("lines", JSONArray().also { rows ->
            draft.lines.sortedBy(LocalCreditNoteLineRequest::saleLineNumber).forEach { line ->
                rows.put(JSONObject().put("sale_line_number", line.saleLineNumber).put("quantity_milli", line.quantityMilli))
            }
        }).toString()

    private fun calculationJson(
        rounded: LocalCreditNoteRoundedTotal,
        grossPaise: Long,
        lines: List<CalculatedReturnLine>,
    ): String = JSONObject()
        .put("total_paise", rounded.totalPaise)
        .put("round_off_paise", rounded.roundOffPaise)
        .put("gross_paise", grossPaise)
        .put("lines", JSONArray().also { rows ->
            lines.forEach { line ->
                rows.put(JSONObject()
                    .put("sale_line_number", line.saleLineNumber)
                    .put("quantity_milli", line.quantityMilli)
                    .put("taxable_paise", line.taxablePaise)
                    .put("cgst_paise", line.cgstPaise)
                    .put("sgst_paise", line.sgstPaise)
                    .put("igst_paise", line.igstPaise)
                    .put("cogs_paise", line.cogsPaise)
                    .put("allocations", JSONArray().also { allocations ->
                        line.allocations.forEach { allocation ->
                            allocations.put(JSONObject()
                                .put("allocation_number", allocation.allocationNumber)
                                .put("lot_id", allocation.lotId)
                                .put("quantity_milli", allocation.qtyMilli)
                                .put("cost_paise", allocation.costPaise))
                        }
                    }))
            }
        }).toString()

    private fun parseOriginalLines(calculation: JSONObject): List<OriginalSaleLine> {
        val rows = calculation.getJSONArray("lines")
        return List(rows.length()) { index ->
            val row = rows.getJSONObject(index)
            OriginalSaleLine(
                productId = row.getString("product_id"),
                kind = row.getString("kind"),
                quantityMilli = safeJsonLong(row, "quantity_milli"),
                taxablePaise = safeJsonLong(row, "taxable_paise", allowZero = true),
                cgstPaise = safeJsonLong(row, "cgst_paise", allowZero = true),
                sgstPaise = safeJsonLong(row, "sgst_paise", allowZero = true),
                igstPaise = safeJsonLong(row, "igst_paise", allowZero = true),
            )
        }
    }

    private fun parseReturnLines(calculation: JSONObject): List<ReturnedLine> {
        val rows = calculation.getJSONArray("lines")
        return List(rows.length()) { index ->
            val row = rows.getJSONObject(index)
            val allocations = row.getJSONArray("allocations")
            ReturnedLine(
                saleLineNumber = row.getInt("sale_line_number"),
                quantityMilli = safeJsonLong(row, "quantity_milli"),
                taxablePaise = safeJsonLong(row, "taxable_paise", allowZero = true),
                cgstPaise = safeJsonLong(row, "cgst_paise", allowZero = true),
                sgstPaise = safeJsonLong(row, "sgst_paise", allowZero = true),
                igstPaise = safeJsonLong(row, "igst_paise", allowZero = true),
                allocations = List(allocations.length()) { allocationIndex ->
                    val allocation = allocations.getJSONObject(allocationIndex)
                    LocalCreditNoteReturnAllocation(
                        allocationNumber = allocation.getInt("allocation_number"),
                        lotId = safeJsonLong(allocation, "lot_id"),
                        qtyMilli = safeJsonLong(allocation, "quantity_milli"),
                        costPaise = safeJsonLong(allocation, "cost_paise", allowZero = true),
                    )
                },
            )
        }
    }

    private fun safeJsonLong(json: JSONObject, key: String, allowZero: Boolean = false): Long {
        val raw = json.get(key)
        require(raw is Number) { "Saved credit-note number is invalid" }
        val value = raw.toLong()
        val lowerBoundValid = if (allowZero) value >= 0L else value > 0L
        require(raw.toDouble() == value.toDouble() && value <= 9_007_199_254_740_991L && lowerBoundValid) {
            "Saved credit-note number is outside the safe range"
        }
        return value
    }

    private fun safeSignedJsonLong(json: JSONObject, key: String): Long {
        val raw = json.get(key)
        require(raw is Number) { "Saved credit-note number is invalid" }
        val value = raw.toLong()
        require(raw.toDouble() == value.toDouble() && value in -9_007_199_254_740_991L..9_007_199_254_740_991L) {
            "Saved credit-note number is outside the safe range"
        }
        return value
    }

    private fun sumSafe(values: List<Long>): Long = values.fold(0L, ::addSafe)

    private fun addSafe(left: Long, right: Long): Long {
        val total = Math.addExact(left, right)
        require(total in 0..9_007_199_254_740_991L) { "Credit-note amount exceeds safe integer range" }
        return total
    }

    private fun addSignedSafe(left: Long, right: Long): Long {
        val total = Math.addExact(left, right)
        require(total in 0..9_007_199_254_740_991L) { "Credit-note amount exceeds safe integer range" }
        return total
    }

    private data class OriginalSaleLine(
        val productId: String,
        val kind: String,
        val quantityMilli: Long,
        val taxablePaise: Long,
        val cgstPaise: Long,
        val sgstPaise: Long,
        val igstPaise: Long,
    )

    private data class ReturnedLine(
        val saleLineNumber: Int,
        val quantityMilli: Long,
        val taxablePaise: Long,
        val cgstPaise: Long,
        val sgstPaise: Long,
        val igstPaise: Long,
        val allocations: List<LocalCreditNoteReturnAllocation>,
    )

    private data class CalculatedReturnLine(
        val saleLineNumber: Int,
        val quantityMilli: Long,
        val taxablePaise: Long,
        val cgstPaise: Long,
        val sgstPaise: Long,
        val igstPaise: Long,
        val cogsPaise: Long,
        val allocations: List<LocalCreditNoteReturnAllocation>,
    )
}
