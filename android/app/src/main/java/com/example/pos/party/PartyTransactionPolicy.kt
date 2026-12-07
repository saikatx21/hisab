package com.example.pos.party

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Locale
import com.example.pos.ui.IndianNumberPolicy

/** Pure validation/body construction for party receipts and supplier payments. */
object PartyTransactionPolicy {
    enum class Kind(val wire: String) { RECEIPT("receipt"), PAYMENT("payment") }
    enum class Mode(val wire: String) { CASH("cash"), BANK("bank"), UPI("upi"), CARD("card"), CHEQUE("cheque") }

    data class ChequeDetails(val instrumentNumber: String, val instrumentDate: String, val bankName: String)

    private val ISO_DATE = Regex("^\\d{4}-\\d{2}-\\d{2}$")

    fun amountToPaise(value: String): Int? {
        val amount = value.trim().toBigDecimalOrNull() ?: return null
        if (amount <= BigDecimal.ZERO || amount.scale() > 2) return null
        return runCatching {
            amount.movePointRight(2)
                .setScale(0, RoundingMode.UNNECESSARY)
                .toString()
                .toIntOrNull()
        }.getOrNull()
    }

    fun validate(kind: Kind, amount: String, date: String, narration: String): String? {
        if (amountToPaise(amount) == null) return "Enter a positive amount with at most 2 decimals."
        if (!isIsoDate(date.trim())) {
            return "Enter a valid date as YYYY-MM-DD."
        }
        if (narration.length > 500) return "Narration must be at most 500 characters."
        return when (kind) {
            Kind.RECEIPT -> null
            Kind.PAYMENT -> null
        }
    }

    private fun isIsoDate(value: String): Boolean {
        if (!ISO_DATE.matches(value)) return false
        val format = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { isLenient = false }
        val position = ParsePosition(0)
        val parsed = format.parse(value, position)
        return parsed != null && position.index == value.length
    }

    fun isValidIsoDate(value: String): Boolean = isIsoDate(value.trim())

    fun requestBody(
        kind: Kind,
        mode: Mode,
        amountPaise: Int,
        date: String,
        clientRef: String,
        narration: String,
        cheque: ChequeDetails? = null,
    ): String {
        val escapedNarration = narration
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "\\n")
            .replace("\r", "\\r")
        val chequeJson = if (mode == Mode.CHEQUE && cheque != null) {
            ",\"cheque\":{\"instrument_number\":\"${cheque.instrumentNumber}\",\"instrument_date\":\"${cheque.instrumentDate}\",\"bank_name\":\"${cheque.bankName.replace("\\", "\\\\").replace("\"", "\\\"")}\"}"
        } else ""
        return "{\"mode\":\"${mode.wire}\",\"amount_paise\":$amountPaise," +
            "\"txn_date\":\"${date.trim()}\",\"client_ref\":\"$clientRef\"," +
            "\"narration\":\"$escapedNarration\"$chequeJson}"
    }

    fun chequeDetails(number: String, date: String, bank: String): ChequeDetails? {
        val cleanNumber = number.trim()
        val cleanDate = date.trim()
        val cleanBank = bank.trim()
        if (!Regex("^[0-9]{1,20}$").matches(cleanNumber) || !isIsoDate(cleanDate) ||
            cleanBank.isEmpty() || cleanBank.length > 100 || cleanBank.any { it.isISOControl() }
        ) return null
        return ChequeDetails(cleanNumber, cleanDate, cleanBank)
    }

    fun formatPaise(amount: Int): String = IndianNumberPolicy.currencyFromPaise(amount.toLong())
}
