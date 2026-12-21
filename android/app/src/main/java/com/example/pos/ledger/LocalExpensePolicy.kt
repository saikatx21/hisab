package com.example.pos.ledger

import com.example.pos.party.PartyTransactionPolicy
import java.time.LocalDate

data class LocalExpenseDraft(
    val scope: String,
    val clientRef: String,
    val amountPaise: Long,
    val date: String,
    val mode: String,
    val narration: String,
    val actorUserId: Int,
    val categoryId: Long,
    val categoryAccountCode: String,
    val categoryName: String,
    val itemId: String? = null,
    val itemName: String? = null,
    val cheque: PartyTransactionPolicy.ChequeDetails? = null,
    val postedAtMillis: Long,
)

/** Mirrors Worker expenseVoucherLines and validates the saved source snapshots. */
object LocalExpensePolicy {
    private val settlements = mapOf("cash" to "1000", "bank" to "1010", "cheque" to "2040")
    private const val MAX_SAFE_PAISE = 9_007_199_254_740_991L

    fun build(draft: LocalExpenseDraft, availableAccounts: Set<String>): List<LocalJournalLine> {
        require(draft.scope.isNotBlank()) { "Company scope is required" }
        require(draft.clientRef.length in 1..128 && draft.clientRef.trim() == draft.clientRef) {
            "Expense reference must contain 1 to 128 trimmed characters"
        }
        require(draft.amountPaise in 1..MAX_SAFE_PAISE) { "Expense amount must be positive safe integer paise" }
        require(runCatching { LocalDate.parse(draft.date) }.isSuccess) { "Expense date must be a valid ISO date" }
        require(draft.narration.length <= 500) { "Expense narration cannot exceed 500 characters" }
        require(draft.categoryId > 0 && draft.categoryName.isNotBlank() && draft.categoryName.length <= 100) {
            "Expense category is invalid"
        }
        require(draft.categoryAccountCode.isNotBlank() && draft.categoryAccountCode in availableAccounts) {
            "The company chart is missing this expense category account"
        }
        val settlement = settlements[draft.mode] ?: throw IllegalArgumentException("Expense mode must be cash, bank, or cheque")
        require(settlement in availableAccounts) { "The company chart is missing this expense settlement account" }
        require((draft.itemId == null) == (draft.itemName == null)) { "Expense item snapshot is incomplete" }
        draft.itemId?.let {
            require(it.isNotBlank() && it.length <= 128 && it.trim() == it) { "Expense item id is invalid" }
            require(!draft.itemName.isNullOrBlank() && draft.itemName.length <= 255) { "Expense item name is invalid" }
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
                LocalJournalLine(draft.categoryAccountCode, draft.amountPaise, 0L),
                LocalJournalLine(settlement, 0L, draft.amountPaise),
            ),
        ).lines
    }
}
