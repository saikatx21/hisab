package com.example.pos.ui.shell

/** Resolves CSV/Excel uploads across document providers that omit file extensions. */
internal object ImportFileTypePolicy {
    fun contentType(displayName: String, providerMimeType: String?): String? {
        when (displayName.substringAfterLast('.', "").lowercase()) {
            "csv" -> return "text/csv"
            "xls" -> return "application/vnd.ms-excel"
            "xlsx" -> return "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        }
        return when (providerMimeType?.substringBefore(';')?.trim()?.lowercase()) {
            "text/csv", "application/csv" -> "text/csv"
            "application/vnd.ms-excel" -> "application/vnd.ms-excel"
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" ->
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            else -> null
        }
    }
}
