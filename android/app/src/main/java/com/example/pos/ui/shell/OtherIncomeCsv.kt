package com.example.pos.ui.shell

import com.example.pos.net.PosApi
import com.example.pos.ledger.VoucherReferenceDisplayPolicy
import java.math.BigDecimal

internal object OtherIncomeCsv {
    fun render(transactions: List<PosApi.OtherIncomeTransaction>): String = buildString {
        appendLine(listOf("Date", "Mode", "Narration", "Transaction Number", "Amount (INR)").joinToString(",", transform = ::cell))
        transactions.forEach { transaction ->
            appendLine(listOf(
                transaction.date,
                transaction.mode,
                transaction.narration,
                VoucherReferenceDisplayPolicy.reference(transaction.clientRef).orEmpty(),
                BigDecimal.valueOf(transaction.amountPaise, 2).toPlainString(),
            ).joinToString(",", transform = ::cell))
        }
    }

    private fun cell(value: String): String {
        val safeValue = if (value.trimStart().firstOrNull() in setOf('=', '+', '-', '@')) "'$value" else value
        return "\"${safeValue.replace("\"", "\"\"")}\""
    }
}
