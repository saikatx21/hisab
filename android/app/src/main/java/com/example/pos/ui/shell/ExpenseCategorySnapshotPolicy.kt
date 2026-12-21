package com.example.pos.ui.shell

import com.example.pos.net.PosApi
import org.json.JSONArray
import org.json.JSONObject

/** Strict codec for the company-scoped Expense category cache stored in Room snapshots. */
object ExpenseCategorySnapshotPolicy {
    const val CACHE_KEY = "local_expense_categories"
    private const val MAX_OFFLINE_AGE_MILLIS = 24L * 60 * 60 * 1000

    /** A successful remote response, including an empty list, is authoritative. */
    fun select(
        remote: List<PosApi.ExpenseCategory>?,
        cachedPayload: String?,
        cachedAtMillis: Long?,
        nowMillis: Long,
    ): List<PosApi.ExpenseCategory>? {
        if (remote != null) return remote
        val capturedAt = cachedAtMillis ?: return null
        if (capturedAt <= 0 || nowMillis < capturedAt || nowMillis - capturedAt > MAX_OFFLINE_AGE_MILLIS) return null
        return cachedPayload?.let(::decode)
    }

    fun allowsLocalPost(
        category: PosApi.ExpenseCategory,
        cachedPayload: String?,
        cachedAtMillis: Long?,
        nowMillis: Long,
    ): Boolean = category.active && select(null, cachedPayload, cachedAtMillis, nowMillis)
        ?.any { it.id == category.id && it.name == category.name && it.accountCode == category.accountCode && it.active } == true

    fun encode(rows: List<PosApi.ExpenseCategory>): String = JSONArray().apply {
        rows.forEach { row ->
            put(JSONObject().apply {
                put("id", row.id)
                put("name", row.name)
                put("account_code", row.accountCode)
                put("is_active", row.active)
            })
        }
    }.toString()

    fun decode(payload: String): List<PosApi.ExpenseCategory>? = runCatching {
        val array = JSONArray(payload)
        buildList {
            for (index in 0 until array.length()) {
                val row = array.getJSONObject(index)
                val id = row.getLong("id")
                val name = row.getString("name").trim()
                val accountCode = row.getString("account_code").trim()
                require(id > 0 && name.isNotEmpty() && accountCode.isNotEmpty())
                require(row.get("is_active") is Boolean)
                add(PosApi.ExpenseCategory(id, name, accountCode, row.getBoolean("is_active")))
            }
        }
    }.getOrNull()
}
