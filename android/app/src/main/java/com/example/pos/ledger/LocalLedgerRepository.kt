package com.example.pos.ledger

import androidx.room.withTransaction
import com.example.pos.data.LocalLedgerLineEntity
import com.example.pos.data.LocalLedgerVoucherEntity
import com.example.pos.data.PosDb

data class LocalJournalVoucherDraft(
    val scope: String,
    val clientRef: String,
    val type: String,
    val reference: String?,
    val narration: String,
    val date: String,
    val postedAtMillis: Long,
)

enum class LocalLedgerPostResult { POSTED, ALREADY_POSTED }

class LocalJournalIdentityConflict(clientRef: String) :
    IllegalStateException("Journal client reference was already used with different content: $clientRef")

/** Persists complete, balanced local vouchers atomically and treats posted rows as immutable. */
class LocalLedgerRepository(private val db: PosDb) {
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
                LocalJournalLine(it.accountCode, it.debitPaise, it.creditPaise)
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
            ),
        )
        return LocalLedgerPostResult.POSTED
    }
}
