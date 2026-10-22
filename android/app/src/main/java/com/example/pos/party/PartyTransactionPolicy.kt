package com.example.pos.party

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Locale

/** Pure validation/body construction for party receipts and supplier payments. */
object PartyTransactionPolicy {
    enum class Kind(val wire: String) { RECEIPT("receipt"), PAYMENT("payment") }
    enum class Mode(val wire: String) { CASH("cash"), BANK("bank"), UPI("upi"), CARD("card") }

    private val ISO_DATE = Regex("^\\d{4}-\\d{2}-\\d{2}$")

    fun amountToPaise(value: String): Int? {
        val amount = value.trim().toBigDecimalOrNull() ?: return null
        if (amount <= BigDecimal.ZERO || amount.scale() > 2) return null
        return runCatching {
            amount.movePointRight(2)
                .setScale(0, RoundingMode.UNNECESSARY)
                .toBigIntegerExact()
                .intValueExact()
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

    fun requestBody(
        kind: Kind,
        mode: Mode,
        amountPaise: Int,
        date: String,
        clientRef: String,
        narration: String,
    ): String {
        val escapedNarration = narration
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "\\n")
            .replace("\r", "\\r")
        return "{\"mode\":\"${mode.wire}\",\"amount_paise\":$amountPaise," +
            "\"txn_date\":\"${date.trim()}\",\"client_ref\":\"$clientRef\"," +
            "\"narration\":\"$escapedNarration\"}"
    }

    fun formatPaise(amount: Int): String {
        val sign = if (amount < 0) "-" else ""
        val absolute = amount.toLong().let { if (it < 0) -it else it }
        return "$sign₹${absolute / 100}.${(absolute % 100).toString().padStart(2, '0')}"
    }
}
