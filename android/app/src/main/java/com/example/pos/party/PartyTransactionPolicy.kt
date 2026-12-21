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
    data class OpenDocument(val reference: String, val date: String, val outstandingPaise: Long)
    data class InvoiceAllocation(val documentRef: String, val amountPaise: Long)

    private val ISO_DATE = Regex("^\\d{4}-\\d{2}-\\d{2}$")
    private const val MAX_SAFE_PAISE = 9_007_199_254_740_991L

    fun amountToPaise(value: String): Long? {
        val amount = value.trim().toBigDecimalOrNull() ?: return null
        if (amount <= BigDecimal.ZERO || amount.scale() > 2) return null
        return runCatching {
            amount.movePointRight(2)
                .setScale(0, RoundingMode.UNNECESSARY)
                .toString()
                .toLongOrNull()
                ?.takeIf { it <= MAX_SAFE_PAISE }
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
        amountPaise: Long,
        date: String,
        clientRef: String,
        narration: String,
        cheque: ChequeDetails? = null,
        allocations: List<InvoiceAllocation>? = null,
        discountPaise: Long = 0L,
    ): String {
        require(amountPaise in 1L..MAX_SAFE_PAISE)
        require(discountPaise in 0L until amountPaise)
        val escapedNarration = narration
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "\\n")
            .replace("\r", "\\r")
        val chequeJson = if (mode == Mode.CHEQUE && cheque != null) {
            ",\"cheque\":{\"instrument_number\":\"${cheque.instrumentNumber}\",\"instrument_date\":\"${cheque.instrumentDate}\",\"bank_name\":\"${cheque.bankName.replace("\\", "\\\\").replace("\"", "\\\"")}\"}"
        } else ""
        val allocationsJson = allocations?.joinToString(",", prefix = ",\"allocations\":[", postfix = "]") { allocation ->
            val escapedRef = allocation.documentRef.replace("\\", "\\\\").replace("\"", "\\\"")
            "{\"document_ref\":\"$escapedRef\",\"amount_paise\":${allocation.amountPaise}}"
        } ?: ""
        return "{\"mode\":\"${mode.wire}\",\"amount_paise\":$amountPaise," +
            "\"txn_date\":\"${date.trim()}\",\"client_ref\":\"$clientRef\"," +
            "\"narration\":\"$escapedNarration\"$chequeJson$allocationsJson" +
            (if (discountPaise > 0) ",\"discount_paise\":$discountPaise" else "") + "}"
    }

    fun fifoProposal(amountPaise: Long, documents: List<OpenDocument>): List<InvoiceAllocation> {
        if (amountPaise <= 0L) return emptyList()
        var unapplied = amountPaise
        return documents.asSequence()
            .filter { it.outstandingPaise > 0L }
            .sortedWith(compareBy<OpenDocument> { it.date }.thenBy { it.reference })
            .mapNotNull { document ->
                if (unapplied <= 0L) return@mapNotNull null
                val amount = minOf(unapplied, document.outstandingPaise)
                unapplied -= amount
                InvoiceAllocation(document.reference, amount)
            }
            .toList()
    }

    fun validAllocations(amountPaise: Long, documents: List<OpenDocument>, allocations: List<InvoiceAllocation>): Boolean {
        if (amountPaise <= 0L || allocations.any { it.amountPaise <= 0L || it.documentRef.isBlank() }) return false
        if (allocations.map { it.documentRef }.distinct().size != allocations.size) return false
        val byRef = documents.associateBy { it.reference }
        var total = 0L
        for (allocation in allocations) {
            val document = byRef[allocation.documentRef] ?: return false
            if (allocation.amountPaise > document.outstandingPaise) return false
            if (allocation.amountPaise > amountPaise - total) return false
            total += allocation.amountPaise
        }
        return true
    }

    fun validFullSettlement(amountPaise: Long, documents: List<OpenDocument>, allocations: List<InvoiceAllocation>): Boolean =
        validAllocations(amountPaise, documents, allocations) &&
            allocations.sumOf { it.amountPaise } == amountPaise &&
            allocations.all { allocation ->
                documents.firstOrNull { it.reference == allocation.documentRef }?.outstandingPaise == allocation.amountPaise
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

    fun formatPaise(amount: Long): String = IndianNumberPolicy.currencyFromPaise(amount)
}
