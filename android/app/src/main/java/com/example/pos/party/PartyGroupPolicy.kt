package com.example.pos.party

/** Pure validation/body construction for party-group administration. */
object PartyGroupPolicy {
    /** A delayed group read may update an editor only while its company and login remain active. */
    fun canApplyEditorGroups(
        editorVisible: Boolean,
        selectedCompany: String?,
        selectedSession: String?,
        currentCompany: String?,
        currentSession: String?,
    ): Boolean = editorVisible && CustomerLookupPolicy.isCurrentScope(
        selectedCompany,
        selectedSession,
        currentCompany,
        currentSession,
    )

    fun validate(name: String, label: String, description: String): String? {
        if (name.trim().isEmpty() || name.trim().length > 100) {
            return "group name is required (1-100 chars)"
        }
        if (label.trim().length > 64) return "label must be at most 64 chars"
        if (description.length > 500) return "description must be at most 500 chars"
        return null
    }

    fun requestBody(name: String, label: String, description: String): String = buildString {
        fun esc(value: String): String = buildString {
            for (c in value) {
                when (c) {
                    '\\' -> append("\\\\")
                    '"' -> append("\\\"")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    else -> if (c < ' ') append("\\u%04x".format(c.code)) else append(c)
                }
            }
        }
        append('{')
        append("\"name\":\"").append(esc(name.trim())).append("\",")
        append("\"label\":\"").append(esc(label.trim())).append("\",")
        append("\"description\":\"").append(esc(description)).append('"')
        append('}')
    }
}
