package com.example.pos.ui.shell

object BankAccountDisplayPolicy {
    fun isCurrentScope(
        capturedCompanyId: String?,
        capturedSessionId: String?,
        currentCompanyId: String?,
        currentSessionId: String?,
    ): Boolean = capturedCompanyId == currentCompanyId && capturedSessionId == currentSessionId

    fun maskAccountNumber(value: String?): String? {
        val digits = value.orEmpty().filter { it.isDigit() }
        if (digits.isEmpty()) return null
        if (digits.length <= 4) return "••••"
        return "•••• ${digits.takeLast(4)}"
    }
}
