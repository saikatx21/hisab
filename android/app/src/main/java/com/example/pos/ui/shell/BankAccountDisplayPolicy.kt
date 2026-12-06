package com.example.pos.ui.shell

object BankAccountDisplayPolicy {
    fun maskAccountNumber(value: String?): String? {
        val digits = value.orEmpty().filter { it.isDigit() }
        if (digits.isEmpty()) return null
        if (digits.length <= 4) return "••••"
        return "•••• ${digits.takeLast(4)}"
    }
}
