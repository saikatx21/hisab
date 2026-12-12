package com.example.pos.ui.shell

/** Rejects incomplete Home balance payloads instead of silently displaying partial or zeroed totals. */
internal object HomePartyBalancePayloadPolicy {
    private const val MAX_SAFE_JSON_INTEGER = 9_007_199_254_740_991L

    data class Row(val partyId: Int?, val outstandingPaise: Long?)

    fun exactInteger(value: Any?): Long? {
        val number = value as? Number ?: return null
        return runCatching {
            java.math.BigDecimal(number.toString()).longValueExact()
                .takeIf { it in -MAX_SAFE_JSON_INTEGER..MAX_SAFE_JSON_INTEGER }
        }.getOrNull()
    }

    fun toBalances(rows: List<Row>?): Map<Int, Long>? {
        rows ?: return null
        val balances = linkedMapOf<Int, Long>()
        for (row in rows) {
            val partyId = row.partyId?.takeIf { it > 0 } ?: return null
            val outstandingPaise = row.outstandingPaise ?: return null
            if (balances.put(partyId, outstandingPaise) != null) return null
        }
        return balances
    }
}
