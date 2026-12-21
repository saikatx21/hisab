package com.example.pos.ui.shell

import com.example.pos.net.PosApi
import org.json.JSONArray
import org.json.JSONObject

/** Codec and freshness policy for a company-scoped Other Income first-page snapshot. */
internal object OtherIncomeHistorySnapshotPolicy {
    private const val MAX_OFFLINE_AGE_MILLIS = 24L * 60 * 60 * 1000

    fun cacheKey(from: String?, to: String?): String =
        "/other-income?from=${from.orEmpty()}&to=${to.orEmpty()}"

    /** Any successful server response, including an empty page, is authoritative. */
    fun select(
        remote: List<PosApi.OtherIncomeTransaction>?,
        cachedPayload: String?,
        cachedAtMillis: Long?,
        nowMillis: Long,
    ): List<PosApi.OtherIncomeTransaction>? {
        if (remote != null) return remote
        val capturedAt = cachedAtMillis ?: return null
        if (capturedAt <= 0 || nowMillis < capturedAt || nowMillis - capturedAt > MAX_OFFLINE_AGE_MILLIS) return null
        return cachedPayload?.let(::decode)
    }

    fun encode(rows: List<PosApi.OtherIncomeTransaction>): String = JSONArray().apply {
        rows.forEach { row ->
            put(JSONObject().apply {
                put("id", row.id)
                put("amount_paise", row.amountPaise)
                put("mode", row.mode)
                put("date", row.date)
                put("narration", row.narration)
                put("client_ref", row.clientRef)
                row.itemName?.let { put("item_name", it) }
                row.categoryName?.let { put("category_name", it) }
            })
        }
    }.toString()

    fun decode(payload: String): List<PosApi.OtherIncomeTransaction>? = runCatching {
        val array = JSONArray(payload)
        buildList {
            for (index in 0 until array.length()) {
                val row = array.getJSONObject(index)
                val id = row.getLong("id")
                val amountPaise = row.getLong("amount_paise")
                val mode = row.getString("mode")
                val date = row.getString("date")
                val narration = row.getString("narration")
                val clientRef = row.getString("client_ref")
                require(id >= 0 && amountPaise > 0 && mode.isNotBlank() && date.isNotBlank() && clientRef.isNotBlank())
                add(PosApi.OtherIncomeTransaction(
                    id = id,
                    amountPaise = amountPaise,
                    mode = mode,
                    date = date,
                    narration = narration,
                    clientRef = clientRef,
                    itemName = row.optString("item_name").takeIf(String::isNotBlank),
                    categoryName = row.optString("category_name").takeIf(String::isNotBlank),
                ))
            }
        }
    }.getOrNull()
}
