package com.example.pos.ledger

import org.json.JSONArray

data class PartyTaxState(val partyId: Int, val stateCode: String?)

/** Serializes the company-scoped party place-of-supply inputs needed by offline sales. */
object LocalPartyTaxStatePolicy {
    const val MAX_PARTIES = 32_000
    const val MAX_SNAPSHOT_CHARS = 1_000_000

    fun encode(rows: List<PartyTaxState>): String {
        require(rows.size <= MAX_PARTIES) { "Party tax-state snapshot exceeds the supported row limit" }
        require(rows.map { it.partyId }.distinct().size == rows.size) { "Party tax-state snapshot has duplicate ids" }
        require(rows.all { it.partyId > 0 }) { "Party tax-state snapshot has an invalid party id" }
        val canonical = rows.map { row ->
            val state = row.stateCode?.let(::normalizeStateCode)
            require(row.stateCode == null || state != null) { "Party tax-state snapshot has an invalid GST state code" }
            row.partyId to state
        }
        val payload = canonical.joinToString(separator = ",", prefix = "[", postfix = "]") { (id, state) ->
            "{\"id\":$id,\"state_code\":${state?.let { "\"$it\"" } ?: "null"}}"
        }
        require(payload.length <= MAX_SNAPSHOT_CHARS) { "Party tax-state snapshot exceeds the supported size limit" }
        return payload
    }

    fun decode(snapshot: String): List<PartyTaxState> {
        require(snapshot.length <= MAX_SNAPSHOT_CHARS) { "Party tax-state snapshot exceeds the supported size limit" }
        val array = JSONArray(snapshot)
        require(array.length() <= MAX_PARTIES) { "Party tax-state snapshot exceeds the supported row limit" }
        val rows = List(array.length()) { index ->
            val row = array.getJSONObject(index)
            PartyTaxState(
                partyId = row.getInt("id"),
                stateCode = if (row.isNull("state_code")) null else row.getString("state_code"),
            )
        }
        encode(rows)
        return rows.map { row -> row.copy(stateCode = row.stateCode?.let(::normalizeStateCode)) }
    }

    fun stateForParty(rows: List<PartyTaxState>, partyId: Int?): String? {
        if (partyId == null) return null
        require(rows.map { it.partyId }.distinct().size == rows.size) { "Party tax-state snapshot has duplicate ids" }
        require(rows.all { it.partyId > 0 }) { "Party tax-state snapshot has an invalid party id" }
        val row = rows.singleOrNull { it.partyId == partyId } ?: return null
        return row.stateCode?.let { code ->
            requireNotNull(normalizeStateCode(code)) { "Party tax-state snapshot has an invalid GST state code" }
        }
    }

    private fun normalizeStateCode(value: String): String? {
        val raw = value.trim().takeIf { it.matches(Regex("0?\\d{1,2}")) } ?: return null
        val code = raw.toIntOrNull() ?: return null
        if (code !in 1..38 && code != 97 && code != 99) return null
        return code.toString().padStart(2, '0')
    }
}
