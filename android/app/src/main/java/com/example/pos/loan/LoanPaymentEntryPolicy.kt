package com.example.pos.loan

import com.example.pos.party.PartyTransactionPolicy

/** Input checks for the Android wrapper; loan interest and principal stay server-calculated. */
object LoanPaymentEntryPolicy {
    private const val MAX_SAFE_PAISE = 9_007_199_254_740_991L

    enum class Error { AMOUNT, DATE, MODE, CHEQUE_REQUIRED, CHEQUE_NOT_ALLOWED }

    fun requestFingerprint(
        amountPaise: Long,
        txnDate: String,
        mode: String,
        chequeNumber: String?,
        chequeDate: String?,
        bankName: String?,
    ): String = listOf(
        amountPaise.toString(), txnDate, mode, chequeNumber, chequeDate, bankName,
    ).joinToString(separator = "") { value -> "${value?.length ?: -1}:${value};" }

    fun validate(
        amountPaise: Long?,
        txnDate: String,
        mode: String,
        hasCheque: Boolean,
    ): Error? {
        if (amountPaise == null || amountPaise !in 1..MAX_SAFE_PAISE) return Error.AMOUNT
        if (!PartyTransactionPolicy.isValidIsoDate(txnDate)) return Error.DATE
        if (mode !in setOf("cash", "bank", "cheque")) return Error.MODE
        if (mode == "cheque" && !hasCheque) return Error.CHEQUE_REQUIRED
        if (mode != "cheque" && hasCheque) return Error.CHEQUE_NOT_ALLOWED
        return null
    }
}
