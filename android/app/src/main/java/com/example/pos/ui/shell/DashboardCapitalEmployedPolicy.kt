package com.example.pos.ui.shell

import java.math.BigDecimal
import org.json.JSONObject

data class CapitalEmployedAccount(val code: String, val name: String, val closingPaise: Long)

data class CapitalEmployedBreakdown(
    val assets: List<CapitalEmployedAccount>,
    val liabilities: List<CapitalEmployedAccount>,
) {
    val assetsPaise: Long get() = assets.fold(0L) { total, account -> Math.addExact(total, account.closingPaise) }
    val liabilitiesPaise: Long get() = liabilities.fold(0L) { total, account -> Math.addExact(total, account.closingPaise) }
    val capitalEmployedPaise: Long get() = Math.subtractExact(assetsPaise, liabilitiesPaise)
}

object DashboardCapitalEmployedPolicy {
    fun fromBalanceSheet(payload: JSONObject): CapitalEmployedBreakdown? {
        return runCatching {
            CapitalEmployedBreakdown(
                assets = readAccounts(requireNotNull(payload.optJSONObject("assets"))),
                liabilities = readAccounts(requireNotNull(payload.optJSONObject("liabilities"))),
            )
        }.getOrNull()
    }

    private fun readAccounts(section: JSONObject): List<CapitalEmployedAccount> {
        val rows = requireNotNull(section.optJSONArray("accounts"))
        return (0 until rows.length()).map { index ->
            val row = requireNotNull(rows.optJSONObject(index))
            val code = row.optString("code").trim()
            val name = row.optString("name").trim()
            val closingPaise = exactPaise(row.opt("closing_paise"))
            require(code.isNotEmpty() && name.isNotEmpty() && closingPaise != null)
            CapitalEmployedAccount(code, name, requireNotNull(closingPaise))
        }
    }

    private fun exactPaise(value: Any?): Long? {
        val number = value as? Number ?: return null
        return runCatching { BigDecimal(number.toString()).longValueExact() }
            .getOrNull()
            ?.takeIf { it in -MAX_SAFE_JSON_INTEGER..MAX_SAFE_JSON_INTEGER }
    }

    private const val MAX_SAFE_JSON_INTEGER = 9_007_199_254_740_991L
}
