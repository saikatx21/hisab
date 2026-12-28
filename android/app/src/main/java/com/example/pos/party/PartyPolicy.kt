package com.example.pos.party

/**
 * Pure logic for creating a party. No Android, no org.json — JVM-testable.
 *
 * Mirrors worker/src/parties.js validateParty for the fields this UI sets:
 *   code (required), name (required), party_type customer|supplier (required),
 *   optional gstin, phone, email, and a one-time opening balance posted by the
 *   Worker as an immutable ledger voucher at party creation.
 */
object PartyPolicy {

    enum class PartyType(val wire: String) { CUSTOMER("customer"), SUPPLIER("supplier") }

    /** Generates a non-guessable internal identifier that is not shown to customers. */
    fun generateCode(type: PartyType): String {
        val prefix = if (type == PartyType.CUSTOMER) "CUST" else "SUPP"
        return "$prefix-${java.util.UUID.randomUUID().toString().replace("-", "").uppercase()}"
    }

    /** Filters only rows already returned by the authorized party-list endpoint. */
    fun matchesListFilter(
        name: String,
        code: String,
        phone: String?,
        partyType: String,
        query: String,
        type: PartyType?,
    ): Boolean {
        if (type != null && partyType != type.wire) return false
        val term = query.trim()
        return term.isEmpty() || name.contains(term, ignoreCase = true) ||
            code.contains(term, ignoreCase = true) || phone?.contains(term, ignoreCase = true) == true
    }

    private val CODE_RE = Regex("^[A-Za-z0-9][A-Za-z0-9_\\-/]{0,39}$")
    private val GSTIN_RE = Regex("^[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]$")

    private fun esc(s: String): String {
        val sb = StringBuilder()
        for (c in s) {
            when (c) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (c < ' ') sb.append("\\u%04x".format(c.code)) else sb.append(c)
            }
        }
        return sb.toString()
    }

    /** Validate before a network call. Returns an error message or null. */
    fun validate(code: String, name: String, gstin: String): String? {
        val c = code.trim()
        if (!CODE_RE.matches(c)) return "code: letters/digits, 1-40 chars (., _, -, / allowed after first)"
        if (name.trim().isEmpty() || name.trim().length > 120) return "name is required (1-120 chars)"
        val g = gstin.trim().uppercase()
        if (g.isNotEmpty() && !GSTIN_RE.matches(g)) return "GSTIN looks malformed"
        return null
    }

    /** Build the JSON body for POST /parties. Assumes validate() passed. */
    fun requestBody(
        code: String,
        name: String,
        type: PartyType,
        gstin: String = "",
        phone: String = "",
        email: String = "",
        openingBalancePaise: Long = 0L,
        openingBalanceAsOn: String? = null,
    ): String {
        val openingDirection = if (type == PartyType.SUPPLIER) "cr" else "dr"
        val validOpeningBalance = PartyOpeningBalancePolicy.isValid(
            openingBalancePaise,
            if (openingBalancePaise == 0L) "none" else openingDirection,
            openingBalanceAsOn,
        ) && ((openingBalancePaise == 0L && openingBalanceAsOn == null) ||
            (openingBalancePaise > 0L && !openingBalanceAsOn.isNullOrBlank()))
        require(validOpeningBalance) { "party opening balance is invalid" }
        val sb = StringBuilder()
        sb.append('{')
        sb.append("\"code\":\"").append(esc(code.trim())).append("\",")
        sb.append("\"name\":\"").append(esc(name.trim())).append("\",")
        sb.append("\"party_type\":\"").append(type.wire).append('"')
        val g = gstin.trim().uppercase()
        if (g.isNotEmpty()) sb.append(",\"gstin\":\"").append(esc(g)).append('"')
        val p = phone.trim()
        if (p.isNotEmpty()) sb.append(",\"phone\":\"").append(esc(p)).append('"')
        val e = email.trim()
        if (e.isNotEmpty()) sb.append(",\"email\":\"").append(esc(e)).append('"')
        if (openingBalancePaise > 0L) {
            sb.append(",\"opening_balance_paise\":").append(openingBalancePaise)
            sb.append(",\"opening_balance_dir\":\"").append(openingDirection).append('"')
            sb.append(",\"opening_balance_as_on\":\"").append(esc(openingBalanceAsOn.orEmpty())).append('"')
        }
        sb.append('}')
        return sb.toString()
    }

    /**
     * Build the editable master-data projection for PATCH /parties/:id.
     * Empty optional values are intentional: the server treats them as null,
     * which lets an owner/admin clear an old GSTIN or phone number.
     * Opening-balance fields are never included because they are immutable once
     * the server has posted the creation-time voucher.
     */
    fun patchRequestBody(
        code: String,
        name: String,
        type: PartyType,
        gstin: String,
        phone: String,
        groupId: Int? = null,
    ): String = buildString {
        append('{')
        append("\"code\":\"").append(esc(code.trim())).append("\",")
        append("\"name\":\"").append(esc(name.trim())).append("\",")
        append("\"party_type\":\"").append(type.wire).append("\",")
        append("\"gstin\":\"").append(esc(gstin.trim().uppercase())).append("\",")
        append("\"phone\":\"").append(esc(phone.trim())).append("\",")
        if (groupId == null) append("\"group_id\":null")
        else append("\"group_id\":").append(groupId)
        append('}')
    }
}
