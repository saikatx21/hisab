package com.example.pos.ui.shell

import org.json.JSONObject

/** Adds device-local manual journal movements to the latest Worker cash and bank totals. */
internal object DashboardCashBankBalancePolicy {
    data class JournalLine(val accountCode: String, val debitPaise: Long, val creditPaise: Long)
    data class LedgerLine(
        val voucherType: String,
        val postedAtMillis: Long,
        val accountCode: String,
        val debitPaise: Long,
        val creditPaise: Long,
    )

    fun overlay(serverBalance: JSONObject, localJournalLines: List<JournalLine>): JSONObject? = runCatching {
        applyMovements(serverBalance) { accountCode ->
            localJournalLines.asSequence().filter { it.accountCode == accountCode }
                .map { Math.subtractExact(it.debitPaise, it.creditPaise) }
        }
    }.getOrNull()

    fun overlayCached(
        cachedBalance: JSONObject,
        cachedAtMillis: Long,
        localLines: List<LedgerLine>,
    ): JSONObject? = runCatching {
        require(cachedAtMillis >= 0L)
        applyMovements(cachedBalance) { accountCode ->
            localLines.asSequence()
                .filter { it.accountCode == accountCode && (it.voucherType == "journal" || it.postedAtMillis > cachedAtMillis) }
                .map { Math.subtractExact(it.debitPaise, it.creditPaise) }
        }
    }.getOrNull()

    private inline fun applyMovements(
        serverBalance: JSONObject,
        deltasFor: (String) -> Sequence<Long>,
    ): JSONObject? {
        val assets = serverBalance.optJSONObject("assets") ?: return null
        val resultAssets = JSONObject(assets.toString())
        for ((code, key) in listOf("1000" to "cash_paise", "1010" to "bank_paise")) {
            val delta = deltasFor(code).fold(0L) { total, movement -> Math.addExact(total, movement) }
            resultAssets.put(key, Math.addExact(assets.optLong(key), delta))
        }
        return JSONObject(serverBalance.toString()).put("assets", resultAssets)
    }
}
