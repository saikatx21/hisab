package com.example.pos.ui.shell

/** Presentation policy for the shared top-level business identity header. */
object ShellCompanyHeaderPolicy {
    const val FALLBACK_NAME = "Hisab"

    /** Keep the saved company spelling; only use the app name when no value exists. */
    fun displayName(savedName: String?): String = savedName
        ?.trim()
        ?.takeIf(String::isNotEmpty)
        ?: FALLBACK_NAME

    fun mark(displayName: String): String = displayName.firstOrNull()?.uppercaseChar()?.toString()
        ?: FALLBACK_NAME.first().toString()

    fun isSameScope(
        expectedCompanyId: String?,
        expectedSessionId: String?,
        currentCompanyId: String?,
        currentSessionId: String?,
    ): Boolean = expectedCompanyId != null &&
        expectedCompanyId == currentCompanyId &&
        expectedSessionId == currentSessionId
}
