package com.example.pos.ledger

import com.example.pos.party.PartyTransactionPolicy
import java.time.LocalDate

data class LocalSupplierAdvanceDraft(
    val scope: String,
    val clientRef: String,
    val amountPaise: Long,
    val date: String,
    val mode: String,
    val narration: String,
    val actorUserId: Int,
    val partyId: Int,
    val partyName: String,
    val cheque: PartyTransactionPolicy.ChequeDetails? = null,
    val settlements: List<LocalReceiptSettlement> = emptyList(),
    val postedAtMillis: Long,
    val linkPaymentsToInvoicesEnabled: Boolean? = null,
)

/** Mirrors an unallocated Worker supplier payment: Dr Supplier Advances / Cr settlement. */
object LocalSupplierAdvancePolicy {
    const val SUPPLIER_ADVANCES = "1120"
    private val settlements = mapOf(
        "cash" to "1000", "bank" to "1010", "upi" to "1010", "card" to "1010", "cheque" to "2040",
    )
    private const val MAX_SAFE_PAISE = 9_007_199_254_740_991L

    fun canPostOnAccount(linkPaymentsToInvoicesEnabled: Boolean?): Boolean =
        linkPaymentsToInvoicesEnabled == false

    fun build(draft: LocalSupplierAdvanceDraft, availableAccounts: Set<String>): List<LocalJournalLine> {
        require(canPostOnAccount(draft.linkPaymentsToInvoicesEnabled)) {
            "An unallocated local supplier payment requires invoice linking to be explicitly disabled"
        }
        require(draft.scope.isNotBlank()) { "Company scope is required" }
        require(draft.clientRef.length in 1..128 && draft.clientRef.trim() == draft.clientRef) {
            "Payment reference must contain 1 to 128 trimmed characters"
        }
        require(draft.amountPaise in 1..MAX_SAFE_PAISE) { "Payment amount must be a positive safe integer in paise" }
        require(runCatching { LocalDate.parse(draft.date) }.isSuccess) { "Payment date must be a valid ISO date" }
        require(draft.narration.length <= 500) { "Payment narration cannot exceed 500 characters" }
        require(draft.partyId > 0 && draft.partyName.isNotBlank() && draft.partyName.trim() == draft.partyName && draft.partyName.length <= 255) {
            "Supplier identity is invalid"
        }
        val settlementRows = if (draft.mode == "split") {
            LocalSplitSettlementPolicy.validate(draft.amountPaise, draft.settlements)
            draft.settlements.sortedBy { it.mode }
        } else {
            require(draft.settlements.isEmpty()) { "Split payment modes require split mode" }
            listOf(LocalReceiptSettlement(draft.mode, draft.amountPaise))
        }
        val settlementAccounts = settlementRows.map { row ->
            require(draft.mode != "split" || row.mode != "cheque") { "Split payments cannot contain cheques" }
            row to (settlements[row.mode] ?: throw IllegalArgumentException("Payment mode is invalid"))
        }
        require(SUPPLIER_ADVANCES in availableAccounts && settlementAccounts.all { (_, account) -> account in availableAccounts }) {
            "The company chart is missing a supplier-advance settlement account"
        }
        val cheque = draft.cheque
        if (draft.mode == "split") require(cheque == null) { "Split payments cannot contain cheque details" }
        else if (draft.mode == "cheque") {
            requireNotNull(cheque) { "Cheque details are required" }
            require(cheque.instrumentNumber.matches(Regex("^\\d{1,20}$"))) { "Cheque number must contain 1 to 20 digits" }
            require(runCatching { LocalDate.parse(cheque.instrumentDate) }.isSuccess) { "Cheque date must be valid" }
            require(cheque.bankName.length <= 100 && cheque.bankName.none { it.code < 32 || it.code == 127 }) {
                "Cheque bank name is invalid"
            }
        } else require(cheque == null) { "Cheque details require cheque mode" }
        return LocalLedgerPostingPolicy.validate(
            listOf(LocalJournalLine(SUPPLIER_ADVANCES, draft.amountPaise, 0L)) + settlementAccounts.map { (row, account) ->
                LocalJournalLine(account, 0L, row.amountPaise)
            },
        ).lines
    }
}
