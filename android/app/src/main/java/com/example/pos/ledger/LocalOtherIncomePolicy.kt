package com.example.pos.ledger

import com.example.pos.party.PartyTransactionPolicy
import java.time.LocalDate

data class LocalOtherIncomeDraft(
    val scope: String,
    val clientRef: String,
    val amountPaise: Long,
    val date: String,
    val mode: String,
    val narration: String,
    val actorUserId: Int,
    val itemId: String? = null,
    val itemName: String? = null,
    val categoryName: String? = null,
    val cheque: PartyTransactionPolicy.ChequeDetails? = null,
    val postedAtMillis: Long,
)

/** Mirrors Worker otherIncomeVoucherLines and validates its optional source snapshots. */
object LocalOtherIncomePolicy {
    const val CASH = "1000"
    const val BANK = "1010"
    const val CHEQUES_IN_HAND = "1020"
    const val OTHER_INCOME = "4200"
    private const val MAX_SAFE_PAISE = 9_007_199_254_740_991L

    fun build(draft: LocalOtherIncomeDraft, availableAccounts: Set<String>): List<LocalJournalLine> {
        require(draft.scope.isNotBlank()) { "Company scope is required" }
        require(draft.clientRef.length in 1..128 && draft.clientRef.trim() == draft.clientRef) {
            "Other income reference must contain 1 to 128 trimmed characters"
        }
        require(draft.amountPaise in 1..MAX_SAFE_PAISE) { "Other income amount must be positive safe integer paise" }
        require(runCatching { LocalDate.parse(draft.date) }.isSuccess) { "Other income date must be a valid ISO date" }
        require(draft.narration.length <= 500) { "Other income narration cannot exceed 500 characters" }
        val settlement = when (draft.mode) {
            "cash" -> CASH
            "bank" -> BANK
            "cheque" -> CHEQUES_IN_HAND
            else -> throw IllegalArgumentException("Other income mode must be cash, bank, or cheque")
        }
        require(settlement in availableAccounts && OTHER_INCOME in availableAccounts) {
            "The company chart is missing an Other Income settlement account"
        }
        require((draft.itemId == null) == (draft.itemName == null)) { "Other income item snapshot is incomplete" }
        draft.itemId?.let {
            require(it.isNotBlank() && it.length <= 128 && it.trim() == it) { "Other income item id is invalid" }
            require(!draft.itemName.isNullOrBlank() && draft.itemName.length <= 255) { "Other income item name is invalid" }
        }
        draft.categoryName?.let {
            require(it.length in 1..100 && it.trim() == it) { "Other income category must contain 1 to 100 trimmed characters" }
        }
        val cheque = draft.cheque
        if (draft.mode == "cheque") {
            requireNotNull(cheque) { "Cheque details are required" }
            require(cheque.instrumentNumber.matches(Regex("^\\d{1,20}$"))) { "Cheque number must contain 1 to 20 digits" }
            require(runCatching { LocalDate.parse(cheque.instrumentDate) }.isSuccess) { "Cheque date must be valid" }
            require(cheque.bankName.length <= 100 && cheque.bankName.none { it.code < 32 || it.code == 127 }) {
                "Cheque bank name is invalid"
            }
        } else {
            require(cheque == null) { "Cheque details require cheque mode" }
        }
        return LocalLedgerPostingPolicy.validate(
            listOf(
                LocalJournalLine(settlement, draft.amountPaise, 0L),
                LocalJournalLine(OTHER_INCOME, 0L, draft.amountPaise),
            ),
        ).lines
    }
}
