package com.example.pos.ui.shell

import org.json.JSONObject

/** Adds device-local manual journal movements to the latest Worker cash and bank totals. */
internal object DashboardCashBankBalancePolicy {
    data class JournalLine(val accountCode: String, val debitPaise: Long, val creditPaise: Long)

    fun overlay(serverBalance: JSONObject, localJournalLines: List<JournalLine>): JSONObject? = runCatching {
        val assets = serverBalance.optJSONObject("assets") ?: return null
        val resultAssets = JSONObject(assets.toString())
        for ((code, key) in listOf("1000" to "cash_paise", "1010" to "bank_paise")) {
            val delta = localJournalLines.asSequence().filter { it.accountCode == code }
                .fold(0L) { total, line -> Math.addExact(total, Math.subtractExact(line.debitPaise, line.creditPaise)) }
            resultAssets.put(key, Math.addExact(assets.optLong(key), delta))
        }
        JSONObject(serverBalance.toString()).put("assets", resultAssets)
    }.getOrNull()
}
