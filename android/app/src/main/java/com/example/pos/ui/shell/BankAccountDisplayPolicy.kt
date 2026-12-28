package com.example.pos.ui.shell

object BankAccountDisplayPolicy {
    fun canRecordAdjustment(accountActive: Boolean, isAdmin: Boolean): Boolean = accountActive && isAdmin

    fun isCurrentScope(
        capturedCompanyId: String?,
        capturedSessionId: String?,
        currentCompanyId: String?,
        currentSessionId: String?,
    ): Boolean = capturedCompanyId == currentCompanyId && capturedSessionId == currentSessionId

    fun mayUpdatePaymentLinks(
        signedIn: Boolean,
        isAdmin: Boolean,
        capturedCompanyId: String?,
        capturedSessionId: String?,
        currentCompanyId: String?,
        currentSessionId: String?,
    ): Boolean = signedIn && isAdmin && !capturedCompanyId.isNullOrBlank() && !capturedSessionId.isNullOrBlank() &&
        isCurrentScope(capturedCompanyId, capturedSessionId, currentCompanyId, currentSessionId)

    fun maskAccountNumber(value: String?): String? {
        val digits = value.orEmpty().filter { it.isDigit() }
        if (digits.isEmpty()) return null
        if (digits.length <= 4) return "••••"
        return "•••• ${digits.takeLast(4)}"
    }
}
