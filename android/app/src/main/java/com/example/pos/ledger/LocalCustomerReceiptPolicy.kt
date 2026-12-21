package com.example.pos.ledger

import com.example.pos.party.PartyTransactionPolicy
import java.time.LocalDate

data class LocalCustomerReceiptDraft(
    val scope: String,
    val clientRef: String,
    val amountPaise: Long,
    val date: String,
    val mode: String,
    val narration: String,
    val actorUserId: Int,
    val partyId: Int,
    val partyName: String,
    val paymentInSeries: String,
    val financialYearStart: String,
    val cheque: PartyTransactionPolicy.ChequeDetails? = null,
    val allocations: List<PartyTransactionPolicy.InvoiceAllocation> = emptyList(),
    val postedAtMillis: Long,
)

object LocalPaymentInNumberPolicy {
    fun format(series: String, financialYear: String, number: Long): String {
        require(series.matches(Regex("[A-Za-z0-9/-]{1,5}"))) { "Payment-In series is invalid" }
        require(financialYear.matches(Regex("\\d{2}-\\d{2}"))) { "Financial year must use YY-YY format" }
        require(number in 1..9_007_199_254_740_991L) { "Payment-In sequence is outside the Worker's safe integer range" }
        val rendered = "$series/$financialYear/${number.toString().padStart(4, '0')}"
        require(rendered.length <= 16) { "Payment-In number would exceed 16 characters" }
        return rendered
    }
}

/** Mirrors customer receipt posting: Dr settlement, then Cr debtors and customer advances. */
object LocalCustomerReceiptPolicy {
    const val CUSTOMER_ADVANCES = "2010"
    const val SUNDRY_DEBTORS = "1100"
    private val settlements = mapOf(
        "cash" to "1000", "bank" to "1010", "upi" to "1010", "card" to "1010", "cheque" to "1020",
    )
    private const val MAX_SAFE_PAISE = 9_007_199_254_740_991L

    fun shouldLoadAllocationDocuments(localCustomerWriter: Boolean, linkPaymentsEnabled: Boolean): Boolean =
        !localCustomerWriter && linkPaymentsEnabled

    fun requireOnAccount(allocationsSelected: Boolean, discountPaise: Long) {
        require(!allocationsSelected && discountPaise == 0L) {
            "Local customer receipts are on-account only; invoice allocations and settlement discounts are not enabled"
        }
    }

    fun financialYear(draft: LocalCustomerReceiptDraft): String =
        LocalInvoiceNumberPolicy.financialYear(LocalDate.parse(draft.date), draft.financialYearStart)

    fun build(draft: LocalCustomerReceiptDraft, availableAccounts: Set<String>): List<LocalJournalLine> {
        require(draft.scope.isNotBlank()) { "Company scope is required" }
        require(draft.clientRef.length in 1..128 && draft.clientRef.trim() == draft.clientRef) {
            "Receipt reference must contain 1 to 128 trimmed characters"
        }
        require(draft.amountPaise in 1..MAX_SAFE_PAISE) { "Receipt amount must be a positive safe integer in paise" }
        require(runCatching { LocalDate.parse(draft.date) }.isSuccess) { "Receipt date must be a valid ISO date" }
        require(draft.narration.length <= 500) { "Receipt narration cannot exceed 500 characters" }
        require(draft.actorUserId > 0) { "Receipt actor is invalid" }
        require(draft.partyId > 0 && draft.partyName.isNotBlank() && draft.partyName.trim() == draft.partyName && draft.partyName.length <= 255) {
            "Customer identity is invalid"
        }
        val settlement = settlements[draft.mode] ?: throw IllegalArgumentException("Receipt mode is invalid")
        val allocatedPaise = draft.allocations.fold(0L) { total, allocation ->
            require(allocation.amountPaise > 0L && allocation.documentRef.isNotBlank()) { "Receipt allocation is invalid" }
            require(allocation.amountPaise <= draft.amountPaise - total) { "Receipt allocations exceed the received amount" }
            total + allocation.amountPaise
        }
        val unappliedPaise = draft.amountPaise - allocatedPaise
        require(settlement in availableAccounts) { "The company chart is missing the receipt settlement account" }
        if (allocatedPaise > 0L) require(SUNDRY_DEBTORS in availableAccounts) {
            "The company chart is missing the Sundry Debtors account"
        }
        if (unappliedPaise > 0L) require(CUSTOMER_ADVANCES in availableAccounts) {
            "The company chart is missing the customer-advance account"
        }
        val cheque = draft.cheque
        if (draft.mode == "cheque") {
            requireNotNull(cheque) { "Cheque details are required" }
            require(cheque.instrumentNumber.matches(Regex("^\\d{1,20}$"))) { "Cheque number must contain 1 to 20 digits" }
            require(runCatching { LocalDate.parse(cheque.instrumentDate) }.isSuccess) { "Cheque date must be valid" }
            require(cheque.bankName.length <= 100 && cheque.bankName.none { it.code < 32 || it.code == 127 }) {
                "Cheque bank name is invalid"
            }
        } else require(cheque == null) { "Cheque details require cheque mode" }
        return LocalLedgerPostingPolicy.validate(
            buildList {
                add(LocalJournalLine(settlement, draft.amountPaise, 0L))
                if (allocatedPaise > 0L) add(LocalJournalLine(SUNDRY_DEBTORS, 0L, allocatedPaise))
                if (unappliedPaise > 0L) add(LocalJournalLine(CUSTOMER_ADVANCES, 0L, unappliedPaise))
            },
        ).lines
    }
}
