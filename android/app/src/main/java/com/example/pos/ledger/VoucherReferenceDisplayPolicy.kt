package com.example.pos.ledger

/** Converts internal idempotency references to short display labels. */
internal object VoucherReferenceDisplayPolicy {
    private val internalReference = Regex(
        "^(opening|import|bulk-item-reconcile|cash-opening|bank-opening|cash-count|bank-adj|party-transfer|offline-opening-voucher|journal|purchase-return)(:|-).*$",
        RegexOption.IGNORE_CASE,
    )
    private val uuidReference = Regex("^[0-9a-f]{8}-[0-9a-f-]{27,}$", RegexOption.IGNORE_CASE)
    private val openingItemId = Regex("^(Opening stock|Bulk opening stock)\\s+.+$", RegexOption.IGNORE_CASE)

    fun reference(value: String?): String? = value?.trim()?.takeIf { it.isNotEmpty() && it != "null" }?.let { ref ->
        if (internalReference.matches(ref) || uuidReference.matches(ref)) {
            val digest = java.security.MessageDigest.getInstance("SHA-256")
                .digest(ref.toByteArray(Charsets.UTF_8))
                .take(4)
                .joinToString("") { "%02X".format(it.toInt() and 0xFF) }
            "TXN-$digest"
        } else if (ref.length > 18) {
            ref.take(15) + "…"
        } else ref
    }

    fun narration(value: String?): String? = value?.trim()?.takeIf(String::isNotEmpty)?.let {
        if (openingItemId.matches(it)) "Opening stock" else it
    }
}
