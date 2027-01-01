package com.example.pos.ui.shell

import org.json.JSONArray
import org.json.JSONObject

/** Adds device-local manual journal movements to Worker dashboard reports. */
internal object DashboardCashBankBalancePolicy {
    private data class ProfitMovement(val name: String, val type: String, val amountPaise: Long)

    data class JournalLine(val accountCode: String, val debitPaise: Long, val creditPaise: Long)
    data class LedgerLine(
        val voucherType: String,
        val postedAtMillis: Long,
        val accountCode: String,
        val debitPaise: Long,
        val creditPaise: Long,
        val accountType: String = "",
        val accountName: String = "",
        val voucherDate: String = "",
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

    /** Add device-local manual journal income and expense lines to the fresh Worker profit report. */
    fun overlayProfit(
        serverProfit: JSONObject,
        fromDate: String,
        throughDate: String,
        localLines: List<LedgerLine>,
    ): JSONObject? = runCatching {
        require(fromDate <= throughDate)
        val movements = localLines.asSequence()
            .filter {
                it.voucherType == "journal" && it.voucherDate in fromDate..throughDate &&
                    it.accountType in setOf("income", "expense")
            }
            .map { line ->
                val amount = if (line.accountType == "income") {
                    Math.subtractExact(line.creditPaise, line.debitPaise)
                } else {
                    Math.subtractExact(line.debitPaise, line.creditPaise)
                }
                line.accountCode to (line.accountName to (line.accountType to amount))
            }
            .toList()
        val byCode = linkedMapOf<String, ProfitMovement>()
        movements.forEach { (code, details) ->
            val previous = byCode[code]
            byCode[code] = ProfitMovement(
                details.first,
                details.second.first,
                Math.addExact(previous?.amountPaise ?: 0L, details.second.second),
            )
        }
        val revenue = serverProfit.optJSONObject("revenue") ?: return null
        fun delta(code: String, type: String): Long = byCode[code]
            ?.takeIf { it.type == type }?.amountPaise ?: 0L
        val goods = Math.addExact(revenue.optLong("goods_paise"), delta("4000", "income"))
        val services = Math.addExact(revenue.optLong("services_paise"), delta("4100", "income"))
        val otherRevenueDelta = byCode.asSequence()
            .filter { (_, movement) -> movement.type == "income" }
            .filterNot { (code, _) -> code == "4000" || code == "4100" }
            .fold(0L) { total, row -> Math.addExact(total, row.value.amountPaise) }
        val otherRevenue = Math.addExact(revenue.optLong("other_paise"), otherRevenueDelta)
        val totalRevenue = Math.addExact(Math.addExact(goods, services), otherRevenue)
        val cogs = Math.addExact(serverProfit.optLong("cost_of_goods_sold_paise"), delta("5000", "expense"))

        val expenseRows = linkedMapOf<String, Pair<String, Long>>()
        val serverExpenses = serverProfit.optJSONArray("expenses") ?: return null
        for (index in 0 until serverExpenses.length()) {
            val row = serverExpenses.optJSONObject(index) ?: return null
            val code = row.optString("code")
            if (code.isBlank()) return null
            expenseRows[code] = row.optString("name") to row.optLong("amount_paise")
        }
        byCode.forEach { (code, details) ->
            if (details.type == "expense" && code != "5000") {
                val current = expenseRows[code]
                expenseRows[code] = (current?.first?.takeIf(String::isNotBlank) ?: details.name) to
                    Math.addExact(current?.second ?: 0L, details.amountPaise)
            }
        }
        val outputExpenses = JSONArray()
        var totalOtherExpenses = 0L
        expenseRows.forEach { (code, row) ->
            if (row.second != 0L) {
                outputExpenses.put(JSONObject().put("code", code).put("name", row.first)
                    .put("amount_paise", row.second))
                totalOtherExpenses = Math.addExact(totalOtherExpenses, row.second)
            }
        }
        JSONObject(serverProfit.toString())
            .put("revenue", JSONObject(revenue.toString())
                .put("goods_paise", goods)
                .put("services_paise", services)
                .put("other_paise", otherRevenue)
                .put("total_paise", totalRevenue))
            .put("cost_of_goods_sold_paise", cogs)
            .put("gross_profit_paise", Math.subtractExact(totalRevenue, cogs))
            .put("expenses", outputExpenses)
            .put("total_other_expenses_paise", totalOtherExpenses)
            .put("net_profit_paise", Math.subtractExact(Math.subtractExact(totalRevenue, cogs), totalOtherExpenses))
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
