package com.example.pos.ui.shell

/** Prevents account-list snapshots from being rendered after the active company or login changes. */
internal object BankAccountsLoadPolicy {
    fun isCurrentScope(
        capturedCompanyId: String?,
        capturedSessionId: String?,
        currentCompanyId: String?,
        currentSessionId: String?,
    ): Boolean = capturedCompanyId == currentCompanyId && capturedSessionId == currentSessionId
}
