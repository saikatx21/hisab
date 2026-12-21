package com.example.pos.party

/** Presentation-only formatting for the server-backed party detail screen. */
object PartyDetailsPolicy {
    fun subtitle(partyType: String, gstin: String?, phone: String?): String = buildList {
        add(if (partyType == PartyPolicy.PartyType.SUPPLIER.wire) "Supplier" else "Customer")
        gstin?.takeIf { it.isNotBlank() }?.let { add("GSTIN: $it") }
        phone?.takeIf { it.isNotBlank() }?.let { add(it) }
    }.joinToString(" · ")

    fun agingSummary(aging: Map<String, Long>): String = listOf(
        "0–30" to "0_30",
        "31–60" to "31_60",
        "61–90" to "61_90",
        "90+" to "90_plus",
    ).joinToString(" · ") { (label, key) ->
        "$label: ${PartyTransactionPolicy.formatPaise(aging[key] ?: 0L)}"
    }
}
