package com.example.pos.payment

import java.math.BigDecimal
import java.math.RoundingMode

data class PaymentAllocation(
    val paymentMode: String,
    val amountPaise: Int,
)

val SINGLE_PAYMENT_MODES = listOf("cash", "upi", "card", "bank", "credit")

/** Parse operator-entered rupees without using binary floating point. */
fun parseAmountPaise(value: String): Int? = runCatching {
    val paise = BigDecimal(value.trim())
        .movePointRight(2)
        .setScale(0, RoundingMode.UNNECESSARY)
        .longValueExact()
    if (paise <= 0L || paise > Int.MAX_VALUE) null else paise.toInt()
}.getOrNull()

fun validSplitPayments(payments: List<PaymentAllocation>, totalPaise: Int): Boolean {
    if (payments.isEmpty() || totalPaise <= 0) return false
    if (payments.any { it.paymentMode !in SINGLE_PAYMENT_MODES || it.amountPaise <= 0 }) {
        return false
    }
    if (payments.map { it.paymentMode }.toSet().size != payments.size) return false
    return payments.sumOf { it.amountPaise.toLong() } == totalPaise.toLong()
}
