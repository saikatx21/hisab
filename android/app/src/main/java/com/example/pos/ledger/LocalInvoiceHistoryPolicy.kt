package com.example.pos.ledger

/** Displays paise in recent invoice rows without converting financial values to floating point. */
object LocalInvoiceHistoryPolicy {
    fun formatAmount(totalPaise: Long): String {
        require(totalPaise >= 0L) { "Invoice total cannot be negative" }
        val digits = (totalPaise / 100L).toString()
        val groupedRupees = if (digits.length <= 3) {
            digits
        } else {
            val groups = mutableListOf(digits.takeLast(3))
            var prefix = digits.dropLast(3)
            while (prefix.isNotEmpty()) {
                groups += prefix.takeLast(2)
                prefix = prefix.dropLast(2)
            }
            groups.asReversed().joinToString(",")
        }
        val paise = (totalPaise % 100L).toString().padStart(2, '0')
        return "₹$groupedRupees.$paise"
    }
}
