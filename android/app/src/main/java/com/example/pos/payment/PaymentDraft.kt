package com.example.pos.payment

data class PaymentDraftSnapshot(
    val selectedMode: String,
    val paymentModes: List<String>,
    val amountsPaise: List<Int>,
)

data class PaymentDraft(
    val selectedMode: String,
    val payments: List<PaymentAllocation>,
)

/** Capture independent primitive values for the Activity's saved state. */
fun paymentDraftSnapshot(
    selectedMode: String,
    payments: List<PaymentAllocation>,
): PaymentDraftSnapshot {
    val allocations = if (selectedMode == "split") payments else emptyList()
    return PaymentDraftSnapshot(
        selectedMode,
        allocations.map { it.paymentMode },
        allocations.map { it.amountPaise },
    )
}

/** A corrupt split stays selected but needs confirmation against the restored cart. */
fun restorePaymentDraft(
    selectedMode: String?,
    paymentModes: List<String>?,
    amountsPaise: List<Int>?,
    totalPaise: Int,
): PaymentDraft {
    val mode = selectedMode?.takeIf { it == "split" || it in SINGLE_PAYMENT_MODES } ?: "cash"
    if (mode != "split" || paymentModes == null || amountsPaise == null ||
        paymentModes.size != amountsPaise.size
    ) {
        return PaymentDraft(mode, emptyList())
    }

    val payments = paymentModes.zip(amountsPaise) { paymentMode, amountPaise ->
        PaymentAllocation(paymentMode, amountPaise)
    }
    return PaymentDraft(
        mode,
        payments.takeIf { validSplitPayments(it, totalPaise) } ?: emptyList(),
    )
}
