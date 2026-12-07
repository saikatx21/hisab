package com.example.pos.payment

import java.math.BigDecimal
import java.math.RoundingMode

data class PaymentAllocation(
    val paymentMode: String,
    val amountPaise: Int,
)

data class SplitPaymentEvaluation(
    val payments: List<PaymentAllocation>,
    val invalidMode: String?,
    val allocatedPaise: Long,
    val remainingPaise: Long,
) {
    val isExact: Boolean get() = invalidMode == null && remainingPaise == 0L
}

val SINGLE_PAYMENT_MODES = listOf("cash", "upi", "card", "bank", "credit", "cheque")

/** Parse operator-entered rupees without using binary floating point. */
fun parseAmountPaise(value: String): Int? = runCatching {
    val paise = BigDecimal(value.trim())
        .movePointRight(2)
        .setScale(0, RoundingMode.UNNECESSARY)
        .longValueExact()
    if (paise <= 0L || paise > Int.MAX_VALUE) null else paise.toInt()
}.getOrNull()

/** Evaluate the editor fields without mutating the confirmed payment draft. */
fun evaluateSplitPaymentAmounts(
    entries: List<Pair<String, String>>,
    totalPaise: Int,
): SplitPaymentEvaluation {
    val payments = mutableListOf<PaymentAllocation>()
    var invalidMode: String? = null
    for ((mode, raw) in entries) {
        if (raw.trim().isBlank()) continue
        val amount = parseAmountPaise(raw)
        if (amount == null) {
            invalidMode = mode
            break
        }
        payments += PaymentAllocation(mode, amount)
    }
    val allocated = payments.sumOf { it.amountPaise.toLong() }
    return SplitPaymentEvaluation(
        payments = payments,
        invalidMode = invalidMode,
        allocatedPaise = allocated,
        remainingPaise = totalPaise.toLong() - allocated,
    )
}

fun validSplitPayments(payments: List<PaymentAllocation>, totalPaise: Int): Boolean {
    if (payments.isEmpty() || totalPaise <= 0) return false
    if (payments.any { it.paymentMode !in SINGLE_PAYMENT_MODES || it.amountPaise <= 0 }) {
        return false
    }
    if (payments.map { it.paymentMode }.toSet().size != payments.size) return false
    return payments.sumOf { it.amountPaise.toLong() } == totalPaise.toLong()
}
