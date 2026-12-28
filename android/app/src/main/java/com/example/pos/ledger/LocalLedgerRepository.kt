package com.example.pos.ledger

import androidx.room.withTransaction
import com.example.pos.data.LocalLedgerLineEntity
import com.example.pos.data.LocalOtherIncomeEntity
import com.example.pos.data.LocalExpenseEntity
import com.example.pos.data.LocalSupplierAdvancePaymentEntity
import com.example.pos.data.LocalSupplierAdvanceSettlementEntity
import com.example.pos.data.LocalCustomerReceiptEntity
import com.example.pos.data.LocalCustomerReceiptAllocationEntity
import com.example.pos.data.LocalCustomerReceiptSettlementEntity
import com.example.pos.data.LocalStockAdjustmentEntity
import com.example.pos.data.LocalLedgerVoucherEntity
import com.example.pos.data.PosDb
import com.example.pos.payment.ChequePayloadCipher
import com.example.pos.payment.ChequePayloadProtector
import com.example.pos.party.PartyTransactionPolicy

data class LocalJournalVoucherDraft(
    val scope: String,
    val clientRef: String,
    val type: String,
    val reference: String?,
    val narration: String,
    val date: String,
    val postedAtMillis: Long,
    val actorUserId: Int? = null,
)

enum class LocalLedgerPostResult { POSTED, ALREADY_POSTED }

class LocalJournalIdentityConflict(clientRef: String) :
    IllegalStateException("Journal client reference was already used with different content: $clientRef")

class LocalOtherIncomeIdentityConflict(clientRef: String) :
    IllegalStateException("Other income client reference was already used with different content: $clientRef")

class LocalExpenseIdentityConflict(clientRef: String) :
    IllegalStateException("Expense client reference was already used with different content: $clientRef")

class LocalSupplierAdvanceIdentityConflict(clientRef: String) :
    IllegalStateException("Supplier payment client reference was already used with different content: $clientRef")

class LocalCustomerReceiptIdentityConflict(clientRef: String) :
    IllegalStateException("Customer receipt client reference was already used with different content: $clientRef")

class LocalStockAdjustmentIdentityConflict(clientRef: String) :
    IllegalStateException("Stock adjustment client reference was already used with different content: $clientRef")

enum class LocalStockAdjustmentPrepareResult { READY, ALREADY_POSTED }

data class LocalCustomerReceiptPostResult(
    val ledgerResult: LocalLedgerPostResult,
    val paymentInNo: String,
)

/** Persists complete, balanced local vouchers atomically and treats posted rows as immutable. */
class LocalLedgerRepository(
    private val db: PosDb,
    private val chequePayloadProtector: ChequePayloadProtector = ChequePayloadCipher,
) {
    /** Persist the retry identity before posting so a process death can resume the same request. */
    suspend fun prepareLocalStockAdjustment(draft: LocalStockAdjustmentDraft): LocalStockAdjustmentPrepareResult = db.withTransaction {
        val dao = db.dao()
        LocalStockAdjustmentPolicy.validateLocal(
            scope = draft.scope,
            clientRef = draft.clientRef,
            productId = draft.productId,
            direction = draft.direction,
            quantityMilli = draft.quantityMilli,
            reason = draft.reason,
            costPaise = draft.inputCostPaise,
        )?.let { throw IllegalArgumentException(it) }
        require(runCatching { java.time.LocalDate.parse(draft.date) }.isSuccess) {
            "Adjustment date must be a valid ISO date"
        }
        require(draft.narration.length <= 500) { "Adjustment narration cannot exceed 500 characters" }
        require(draft.actorUserId > 0 && draft.postedAtMillis > 0) { "A signed-in actor and posting time are required" }
        check(dao.localBootstrapState(draft.scope)?.ready == true) {
            "Complete company bootstrap is required before local posting"
        }
        val product = dao.product(draft.productId)
            ?: throw IllegalStateException("Adjustment item is missing from the local company catalogue")
        require(product.kind == "good" && product.stockMilli != null) { "Stock adjustment requires a stocked item" }
        val existing = dao.localStockAdjustment(draft.scope, draft.clientRef)
        if (existing != null) {
            if (!sameStockAdjustmentSource(existing, draft)) throw LocalStockAdjustmentIdentityConflict(draft.clientRef)
            return@withTransaction if (existing.status == "posted") {
                LocalStockAdjustmentPrepareResult.ALREADY_POSTED
            } else {
                LocalStockAdjustmentPrepareResult.READY
            }
        }
        dao.insertLocalStockAdjustment(
            LocalStockAdjustmentEntity(
                scope = draft.scope,
                clientRef = draft.clientRef,
                productId = draft.productId,
                reason = draft.reason,
                quantityMilli = draft.quantityMilli,
                date = draft.date,
                narration = draft.narration,
                status = "pending",
                direction = draft.direction.wire,
                inputCostPaise = draft.inputCostPaise,
                createdAtMillis = draft.postedAtMillis,
                actorUserId = draft.actorUserId,
            ),
        )
        LocalStockAdjustmentPrepareResult.READY
    }

    /** Atomically consumes company FIFO lots, posts the balanced voucher, and closes the source. */
    suspend fun postLocalStockAdjustment(draft: LocalStockAdjustmentDraft): LocalLedgerPostResult = db.withTransaction {
        val dao = db.dao()
        val source = dao.localStockAdjustment(draft.scope, draft.clientRef)
            ?: throw LocalStockAdjustmentIdentityConflict(draft.clientRef)
        if (!sameStockAdjustmentSource(source, draft)) throw LocalStockAdjustmentIdentityConflict(draft.clientRef)
        if (source.status == "posted") {
            val voucher = dao.localLedgerVoucher(draft.scope, draft.clientRef)
                ?: throw IllegalStateException("Posted stock adjustment is missing its ledger voucher")
            val inbound = source.direction == com.example.pos.stock.StockAdjustPolicy.Direction.IN.wire
            val cost = (if (inbound) source.inputCostPaise else source.fifoCostPaise)
                ?: throw IllegalStateException("Posted stock adjustment is missing its cost")
            check(cost in 1..9_007_199_254_740_991L) { "Posted stock adjustment FIFO cost is outside the supported range" }
            val storedLines = dao.localLedgerLines(draft.scope, draft.clientRef).map {
                LocalJournalLine(it.accountCode, it.debitPaise, it.creditPaise)
            }
            val expectedStoredLines = LocalLedgerPostingPolicy.validate(if (inbound) {
                listOf(LocalJournalLine("1200", cost, 0L), LocalJournalLine("3100", 0L, cost))
            } else {
                listOf(LocalJournalLine("5100", cost, 0L), LocalJournalLine("1200", 0L, cost))
            }).lines
            check(voucher.type == "stock_adjustment" && voucher.totalPaise == cost && storedLines == expectedStoredLines) {
                "Posted stock adjustment ledger does not match its source"
            }
            return@withTransaction LocalLedgerPostResult.ALREADY_POSTED
        }
        check(source.status == "pending" && source.fifoCostPaise == null && source.direction == draft.direction.wire &&
            source.inputCostPaise == draft.inputCostPaise) {
            "Stock adjustment source has an invalid status"
        }
        check(dao.localLedgerVoucher(draft.scope, draft.clientRef) == null) {
            "Pending stock adjustment already has a ledger voucher"
        }
        check(dao.localBootstrapState(draft.scope)?.ready == true) {
            "Complete company bootstrap is required before local posting"
        }
        val product = dao.product(draft.productId)
            ?: throw IllegalStateException("Adjustment item is missing from the local company catalogue")
        require(product.kind == "good" && product.stockMilli != null) { "Stock adjustment requires a stocked item" }
        val lots = dao.allLocalFifoLots(draft.scope)
        val plan = LocalStockAdjustmentPolicy.plan(
            draft,
            lots,
            dao.localLedgerAccounts(draft.scope).map { it.accountCode }.toSet(),
        )
        if (draft.direction == com.example.pos.stock.StockAdjustPolicy.Direction.IN) {
            check(dao.incrementStockIfAvailable(draft.productId, draft.quantityMilli) == 1) {
                "Cached stock projection changed while posting adjustment"
            }
            dao.insertLocalFifoLot(requireNotNull(plan.inboundLot))
        } else {
            check(dao.decrementStockIfAvailable(draft.productId, draft.quantityMilli) == 1) {
                "Cached stock projection changed while posting adjustment"
            }
            plan.remainingLots.forEach { updated ->
                val original = lots.single { it.lotId == updated.lotId }
                if (original.qtyRemainingMilli == updated.qtyRemainingMilli &&
                    original.costRemainingPaise == updated.costRemainingPaise
                ) return@forEach
                check(
                    dao.updateLocalFifoLotIfUnchanged(
                        scope = draft.scope,
                        lotId = updated.lotId,
                        expectedQtyMilli = original.qtyRemainingMilli,
                        expectedCostPaise = original.costRemainingPaise,
                        qtyRemainingMilli = updated.qtyRemainingMilli,
                        costRemainingPaise = updated.costRemainingPaise,
                    ) == 1,
                ) { "FIFO lot changed while posting adjustment" }
            }
        }
        val result = postWithinTransaction(
            LocalJournalVoucherDraft(
                scope = draft.scope,
                clientRef = draft.clientRef,
                type = "stock_adjustment",
                reference = null,
                narration = draft.narration.ifBlank { "Stock ${draft.direction.wire} ${draft.productId} (${draft.reason})" },
                date = draft.date,
                postedAtMillis = draft.postedAtMillis,
                actorUserId = draft.actorUserId,
            ),
            plan.lines,
        )
        check(dao.markLocalStockAdjustmentPosted(draft.scope, draft.clientRef, draft.direction.wire, plan.costPaise) == 1) {
            "Stock adjustment source changed while posting"
        }
        result
    }

    private fun sameStockAdjustmentSource(source: LocalStockAdjustmentEntity, draft: LocalStockAdjustmentDraft): Boolean =
        source.scope == draft.scope && source.clientRef == draft.clientRef &&
            source.productId == draft.productId && source.reason == draft.reason &&
            source.quantityMilli == draft.quantityMilli && source.date == draft.date &&
            source.narration == draft.narration && source.actorUserId == draft.actorUserId &&
            source.direction == draft.direction.wire && source.inputCostPaise == draft.inputCostPaise

    /** Posts a customer receipt, allocates it against cached invoices, and numbers it atomically. */
    suspend fun postCustomerReceipt(draft: LocalCustomerReceiptDraft): LocalCustomerReceiptPostResult = db.withTransaction {
        val dao = db.dao()
        val party = dao.companyParty(draft.scope, draft.partyId)
            ?: throw IllegalArgumentException("Customer is not in the saved company party list")
        require(party.partyType == "customer" && party.name == draft.partyName) {
            "Saved customer identity does not match this receipt"
        }
        val existing = dao.localCustomerReceipt(draft.scope, draft.clientRef)
        if (existing != null) {
            val sameChequeNumber = if (draft.cheque == null) existing.encryptedChequeNumber == null else {
                existing.encryptedChequeNumber?.let { encrypted ->
                    runCatching { chequePayloadProtector.decrypt(encrypted) == draft.cheque.instrumentNumber }.getOrDefault(false)
                } == true
            }
            val sameSource = existing.partyId == draft.partyId && existing.partyName == draft.partyName &&
                existing.amountPaise == draft.amountPaise && existing.mode == draft.mode &&
                existing.date == draft.date && existing.narration == draft.narration && sameChequeNumber &&
                existing.chequeDate == draft.cheque?.instrumentDate && existing.chequeBankName == draft.cheque?.bankName
            if (!sameSource) throw LocalCustomerReceiptIdentityConflict(draft.clientRef)
            val savedAllocations = dao.localCustomerReceiptAllocations(draft.scope, draft.clientRef)
                .map { PartyTransactionPolicy.InvoiceAllocation(it.documentRef, it.amountPaise) }
            if (savedAllocations != draft.allocations.sortedBy { it.documentRef }) {
                throw LocalCustomerReceiptIdentityConflict(draft.clientRef)
            }
            val savedSettlements = dao.localCustomerReceiptSettlements(draft.scope, draft.clientRef)
                .map { LocalReceiptSettlement(it.mode, it.amountPaise) }
            if (savedSettlements != draft.settlements.sortedBy { it.mode }) {
                throw LocalCustomerReceiptIdentityConflict(draft.clientRef)
            }
            return@withTransaction LocalCustomerReceiptPostResult(LocalLedgerPostResult.ALREADY_POSTED, existing.paymentInNo)
        }
        val accountCodes = dao.localLedgerAccounts(draft.scope).map { it.accountCode }.toSet()
        val lines = LocalCustomerReceiptPolicy.build(draft, accountCodes)
        val openInvoices = dao.localCustomerOpenInvoices(draft.scope, draft.partyId.toString(), draft.date).map {
            PartyTransactionPolicy.OpenDocument(it.reference, it.date, it.outstandingPaise)
        }
        require(PartyTransactionPolicy.validAllocations(draft.amountPaise, openInvoices, draft.allocations)) {
            "Receipt allocations must reference this customer's open local credit invoices and stay within their balances"
        }
        val financialYear = LocalCustomerReceiptPolicy.financialYear(draft)
        val counter = dao.localVoucherCounter(draft.scope, financialYear, draft.paymentInSeries)
            ?: throw IllegalStateException("Payment-In numbering is not available offline; refresh company setup first")
        check(!counter.isLocked) { "Financial year is locked" }
        val paymentInNo = LocalPaymentInNumberPolicy.format(draft.paymentInSeries, financialYear, counter.nextNumber)
        check(counter.nextNumber < 9_007_199_254_740_991L) { "Payment-In sequence is outside the safe integer range" }
        check(dao.advanceLocalVoucherCounter(
            scope = draft.scope,
            financialYear = financialYear,
            series = draft.paymentInSeries,
            expectedNumber = counter.nextNumber,
            nextNumber = counter.nextNumber + 1,
        ) == 1) { "Payment-In counter changed during local posting" }
        val ledgerResult = try {
            postWithinTransaction(
                LocalJournalVoucherDraft(
                    scope = draft.scope,
                    clientRef = draft.clientRef,
                    type = "party_receipt",
                    reference = paymentInNo,
                    narration = draft.narration.ifBlank { "Customer advance ${draft.partyId}" },
                    date = draft.date,
                    postedAtMillis = draft.postedAtMillis,
                    actorUserId = draft.actorUserId,
                ),
                lines,
            )
        } catch (error: LocalJournalIdentityConflict) {
            throw LocalCustomerReceiptIdentityConflict(draft.clientRef).also { it.initCause(error) }
        }
        val chequeNumber = draft.cheque?.instrumentNumber
        dao.insertLocalCustomerReceipt(
            LocalCustomerReceiptEntity(
                scope = draft.scope,
                clientRef = draft.clientRef,
                partyId = draft.partyId,
                partyName = draft.partyName,
                amountPaise = draft.amountPaise,
                mode = draft.mode,
                paymentInNo = paymentInNo,
                date = draft.date,
                narration = draft.narration,
                encryptedChequeNumber = chequeNumber?.let(chequePayloadProtector::encrypt),
                chequeLast4 = chequeNumber?.takeLast(4),
                chequeDate = draft.cheque?.instrumentDate,
                chequeBankName = draft.cheque?.bankName,
                postedAtMillis = draft.postedAtMillis,
                actorUserId = draft.actorUserId,
            ),
        )
        if (draft.allocations.isNotEmpty()) {
            dao.insertLocalCustomerReceiptAllocations(
                draft.allocations.map {
                    LocalCustomerReceiptAllocationEntity(
                        scope = draft.scope,
                        receiptClientRef = draft.clientRef,
                        documentRef = it.documentRef,
                        amountPaise = it.amountPaise,
                    )
                },
            )
        }
        if (draft.settlements.isNotEmpty()) {
            dao.insertLocalCustomerReceiptSettlements(
                draft.settlements.map {
                    LocalCustomerReceiptSettlementEntity(
                        scope = draft.scope,
                        receiptClientRef = draft.clientRef,
                        mode = it.mode,
                        amountPaise = it.amountPaise,
                    )
                },
            )
        }
        LocalCustomerReceiptPostResult(ledgerResult, paymentInNo)
    }

    /** Atomically persists an unallocated supplier payment and its advance voucher. */
    suspend fun postSupplierAdvancePayment(draft: LocalSupplierAdvanceDraft): LocalLedgerPostResult = db.withTransaction {
        val dao = db.dao()
        val party = dao.companyParty(draft.scope, draft.partyId)
            ?: throw IllegalArgumentException("Supplier is not in the saved company party list")
        require(party.partyType == "supplier" && party.name == draft.partyName) {
            "Saved supplier identity does not match this payment"
        }
        val existing = dao.localSupplierAdvancePayment(draft.scope, draft.clientRef)
        if (existing != null) {
            val sameChequeNumber = if (draft.cheque == null) existing.encryptedChequeNumber == null else {
                existing.encryptedChequeNumber?.let { encrypted ->
                    runCatching { chequePayloadProtector.decrypt(encrypted) == draft.cheque.instrumentNumber }.getOrDefault(false)
                } == true
            }
            val sameSource = existing.partyId == draft.partyId && existing.partyName == draft.partyName &&
                existing.amountPaise == draft.amountPaise && existing.mode == draft.mode &&
                existing.date == draft.date && existing.narration == draft.narration && sameChequeNumber &&
                existing.chequeDate == draft.cheque?.instrumentDate && existing.chequeBankName == draft.cheque?.bankName
            if (!sameSource) throw LocalSupplierAdvanceIdentityConflict(draft.clientRef)
            val savedSettlements = dao.localSupplierAdvanceSettlements(draft.scope, draft.clientRef)
                .map { LocalReceiptSettlement(it.mode, it.amountPaise) }
            if (savedSettlements != draft.settlements.sortedBy { it.mode }) {
                throw LocalSupplierAdvanceIdentityConflict(draft.clientRef)
            }
        }
        val accountCodes = dao.localLedgerAccounts(draft.scope).map { it.accountCode }.toSet()
        val postingDraft = if (existing == null) draft else draft.copy(linkPaymentsToInvoicesEnabled = false)
        val lines = LocalSupplierAdvancePolicy.build(postingDraft, accountCodes)
        val ledgerResult = try {
            postWithinTransaction(
                LocalJournalVoucherDraft(
                    scope = draft.scope,
                    clientRef = draft.clientRef,
                    type = "party_payment",
                    reference = null,
                    narration = draft.narration.ifBlank { "Party payment ${draft.partyId}" },
                    date = draft.date,
                    postedAtMillis = draft.postedAtMillis,
                    actorUserId = draft.actorUserId,
                ),
                lines,
            )
        } catch (error: LocalJournalIdentityConflict) {
            throw LocalSupplierAdvanceIdentityConflict(draft.clientRef).also { it.initCause(error) }
        }
        if (existing == null) {
            val chequeNumber = draft.cheque?.instrumentNumber
            dao.insertLocalSupplierAdvancePayment(
                LocalSupplierAdvancePaymentEntity(
                    scope = draft.scope,
                    clientRef = draft.clientRef,
                    partyId = draft.partyId,
                    partyName = draft.partyName,
                    amountPaise = draft.amountPaise,
                    mode = draft.mode,
                    date = draft.date,
                    narration = draft.narration,
                    encryptedChequeNumber = chequeNumber?.let(chequePayloadProtector::encrypt),
                    chequeLast4 = chequeNumber?.takeLast(4),
                    chequeDate = draft.cheque?.instrumentDate,
                    chequeBankName = draft.cheque?.bankName,
                    postedAtMillis = draft.postedAtMillis,
                    actorUserId = draft.actorUserId,
                ),
            )
            if (draft.settlements.isNotEmpty()) {
                dao.insertLocalSupplierAdvanceSettlements(
                    draft.settlements.map {
                        LocalSupplierAdvanceSettlementEntity(
                            scope = draft.scope,
                            paymentClientRef = draft.clientRef,
                            mode = it.mode,
                            amountPaise = it.amountPaise,
                        )
                    },
                )
            }
        }
        ledgerResult
    }

    /** Atomically persists the Expense source snapshot and Dr category / Cr settlement voucher. */
    suspend fun postExpense(draft: LocalExpenseDraft): LocalLedgerPostResult = db.withTransaction {
        val dao = db.dao()
        val lines = LocalExpensePolicy.build(draft, dao.localLedgerAccounts(draft.scope).map { it.accountCode }.toSet())
        val existing = dao.localExpenseDocument(draft.scope, draft.clientRef)
        if (existing != null) {
            val sameChequeNumber = if (draft.cheque == null) existing.encryptedChequeNumber == null else {
                existing.encryptedChequeNumber?.let { encrypted ->
                    runCatching { chequePayloadProtector.decrypt(encrypted) == draft.cheque.instrumentNumber }.getOrDefault(false)
                } == true
            }
            val sameSource = existing.categoryId == draft.categoryId &&
                existing.categoryAccountCode == draft.categoryAccountCode && existing.categoryName == draft.categoryName &&
                existing.amountPaise == draft.amountPaise && existing.mode == draft.mode && existing.date == draft.date &&
                existing.narration == draft.narration && existing.itemId == draft.itemId && existing.itemName == draft.itemName &&
                sameChequeNumber && existing.chequeDate == draft.cheque?.instrumentDate &&
                existing.chequeBankName == draft.cheque?.bankName
            if (!sameSource) throw LocalExpenseIdentityConflict(draft.clientRef)
        }
        val ledgerResult = try {
            postWithinTransaction(
                LocalJournalVoucherDraft(
                    scope = draft.scope,
                    clientRef = draft.clientRef,
                    type = "expense",
                    reference = null,
                    narration = draft.narration.ifBlank { "Expense ${draft.categoryAccountCode}" },
                    date = draft.date,
                    postedAtMillis = draft.postedAtMillis,
                    actorUserId = draft.actorUserId,
                ),
                lines,
            )
        } catch (error: LocalJournalIdentityConflict) {
            throw LocalExpenseIdentityConflict(draft.clientRef).also { it.initCause(error) }
        }
        if (existing == null) {
            val chequeNumber = draft.cheque?.instrumentNumber
            dao.insertLocalExpense(
                LocalExpenseEntity(
                    scope = draft.scope,
                    clientRef = draft.clientRef,
                    categoryId = draft.categoryId,
                    categoryAccountCode = draft.categoryAccountCode,
                    categoryName = draft.categoryName,
                    amountPaise = draft.amountPaise,
                    mode = draft.mode,
                    date = draft.date,
                    narration = draft.narration,
                    itemId = draft.itemId,
                    itemName = draft.itemName,
                    encryptedChequeNumber = chequeNumber?.let(chequePayloadProtector::encrypt),
                    chequeLast4 = chequeNumber?.takeLast(4),
                    chequeDate = draft.cheque?.instrumentDate,
                    chequeBankName = draft.cheque?.bankName,
                    postedAtMillis = draft.postedAtMillis,
                    actorUserId = draft.actorUserId,
                ),
            )
        }
        ledgerResult
    }

    /** Atomically persists the complete Other Income source snapshot and balanced ledger voucher. */
    suspend fun postOtherIncome(draft: LocalOtherIncomeDraft): LocalLedgerPostResult = db.withTransaction {
        val dao = db.dao()
        val allowedAccounts = dao.localLedgerAccounts(draft.scope).map { it.accountCode }.toSet()
        val lines = LocalOtherIncomePolicy.build(draft, allowedAccounts)
        val existingSource = dao.localOtherIncomeDocument(draft.scope, draft.clientRef)
        if (existingSource != null) {
            val sameChequeNumber = if (draft.cheque == null) existingSource.encryptedChequeNumber == null else {
                existingSource.encryptedChequeNumber?.let { encrypted ->
                    runCatching { chequePayloadProtector.decrypt(encrypted) == draft.cheque.instrumentNumber }.getOrDefault(false)
                } == true
            }
            val sameSource = existingSource.amountPaise == draft.amountPaise &&
                existingSource.mode == draft.mode && existingSource.date == draft.date &&
                existingSource.narration == draft.narration && existingSource.itemId == draft.itemId &&
                existingSource.itemName == draft.itemName && existingSource.categoryName == draft.categoryName &&
                sameChequeNumber && existingSource.chequeDate == draft.cheque?.instrumentDate &&
                existingSource.chequeBankName == draft.cheque?.bankName
            if (!sameSource) throw LocalOtherIncomeIdentityConflict(draft.clientRef)
        }
        val ledgerDraft = LocalJournalVoucherDraft(
            scope = draft.scope,
            clientRef = draft.clientRef,
            type = "other_income",
            reference = null,
            narration = draft.narration.ifBlank { "Other income" },
            date = draft.date,
            postedAtMillis = draft.postedAtMillis,
            actorUserId = draft.actorUserId,
        )
        val ledgerResult = try {
            postWithinTransaction(ledgerDraft, lines)
        } catch (error: LocalJournalIdentityConflict) {
            throw LocalOtherIncomeIdentityConflict(draft.clientRef).also { it.initCause(error) }
        }
        if (existingSource == null) {
            val chequeNumber = draft.cheque?.instrumentNumber
            dao.insertLocalOtherIncome(
                LocalOtherIncomeEntity(
                    scope = draft.scope,
                    clientRef = draft.clientRef,
                    amountPaise = draft.amountPaise,
                    mode = draft.mode,
                    date = draft.date,
                    narration = draft.narration,
                    itemId = draft.itemId,
                    itemName = draft.itemName,
                    categoryName = draft.categoryName,
                    encryptedChequeNumber = chequeNumber?.let(chequePayloadProtector::encrypt),
                    chequeLast4 = chequeNumber?.takeLast(4),
                    chequeDate = draft.cheque?.instrumentDate,
                    chequeBankName = draft.cheque?.bankName,
                    postedAtMillis = draft.postedAtMillis,
                    actorUserId = draft.actorUserId,
                ),
            )
        }
        ledgerResult
    }

    suspend fun post(
        draft: LocalJournalVoucherDraft,
        lines: List<LocalJournalLine>,
    ): LocalLedgerPostResult {
        if (draft.scope.isBlank() || draft.clientRef.isBlank() || draft.type.isBlank() || draft.date.isBlank()) {
            throw InvalidLocalJournalEntry("Company scope, client reference, voucher type, and date are required")
        }
        val validated = LocalLedgerPostingPolicy.validate(lines)
        return db.withTransaction { postWithinTransaction(draft, validated.lines) }
    }

    /** Atomically allocate the pre-synced local JV sequence and post the immutable journal. */
    suspend fun postNumberedJournal(
        draft: LocalJournalVoucherDraft,
        lines: List<LocalJournalLine>,
        financialYear: String,
    ): LocalLedgerPostResult = db.withTransaction {
        require(draft.type == "journal" && financialYear.matches(Regex("\\d{2}-\\d{2}"))) {
            "A manual journal requires a valid financial year"
        }
        val dao = db.dao()
        val validated = LocalManualJournalPolicy.validate(
            draft.clientRef,
            draft.date,
            draft.narration,
            lines,
            dao.localLedgerAccounts(draft.scope).map { it.accountCode }.toSet(),
            dao.companyParties(draft.scope).associate { it.id to it.partyType },
        )
        val existing = dao.localLedgerVoucher(draft.scope, draft.clientRef)
        if (existing != null) {
            val oldLines = dao.localLedgerLines(draft.scope, draft.clientRef).map {
                LocalJournalLine(it.accountCode, it.debitPaise, it.creditPaise, it.partyId)
            }
            val sameJournal = existing.type == "journal" &&
                existing.narration == draft.narration && existing.date == draft.date &&
                existing.totalPaise == validated.totalPaise && oldLines == validated.lines &&
                existing.reference?.startsWith("JV/$financialYear/") == true
            if (!sameJournal) throw LocalJournalIdentityConflict(draft.clientRef)
            return@withTransaction LocalLedgerPostResult.ALREADY_POSTED
        }
        val number = db.dao().allocateLocalVoucherNumber(draft.scope, financialYear, "JV")
        postWithinTransaction(
            draft.copy(
                reference = LocalManualJournalPolicy.formatNumber(financialYear, number),
            ),
            validated.lines,
        )
    }

    /** Used by compound postings that must commit their source, stock and ledger together. */
    internal suspend fun postWithinTransaction(
        draft: LocalJournalVoucherDraft,
        lines: List<LocalJournalLine>,
    ): LocalLedgerPostResult {
        if (draft.scope.isBlank() || draft.clientRef.isBlank() || draft.type.isBlank() || draft.date.isBlank()) {
            throw InvalidLocalJournalEntry("Company scope, client reference, voucher type, and date are required")
        }
        val validated = LocalLedgerPostingPolicy.validate(lines)
        val dao = db.dao()
        val existing = dao.localLedgerVoucher(draft.scope, draft.clientRef)
        if (existing != null) {
            val existingLines = dao.localLedgerLines(draft.scope, draft.clientRef).map {
                LocalJournalLine(it.accountCode, it.debitPaise, it.creditPaise, it.partyId)
            }
            val sameHeader = existing.type == draft.type &&
                existing.reference == draft.reference &&
                existing.narration == draft.narration &&
                existing.date == draft.date &&
                existing.totalPaise == validated.totalPaise
            if (!sameHeader || existingLines != validated.lines) {
                throw LocalJournalIdentityConflict(draft.clientRef)
            }
            return LocalLedgerPostResult.ALREADY_POSTED
        }

        // The line->voucher FK is deferred. Inserting lines first lets the
        // voucher trigger verify the complete line count and balanced totals.
        dao.insertLocalLedgerLines(
            validated.lines.mapIndexed { index, line ->
                LocalLedgerLineEntity(
                    scope = draft.scope,
                    clientRef = draft.clientRef,
                    lineNumber = index,
                    accountCode = line.accountCode,
                    debitPaise = line.debitPaise,
                    creditPaise = line.creditPaise,
                    partyId = line.partyId,
                )
            },
        )
        dao.insertLocalLedgerVoucher(
            LocalLedgerVoucherEntity(
                scope = draft.scope,
                clientRef = draft.clientRef,
                type = draft.type,
                reference = draft.reference,
                narration = draft.narration,
                date = draft.date,
                totalPaise = validated.totalPaise,
                lineCount = validated.lines.size,
                postedAtMillis = draft.postedAtMillis,
                actorUserId = draft.actorUserId,
            ),
        )
        return LocalLedgerPostResult.POSTED
    }
}
