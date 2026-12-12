package com.example.pos.ui.shell

import java.math.BigDecimal

/** Rejects malformed Dashboard reports before display or Room snapshot replacement. */
internal object DashboardReportPayloadPolicy {
    private const val MAX_SAFE_JSON_INTEGER = 9_007_199_254_740_991L

    data class ArrayRule(
        val stringFields: Set<String> = emptySet(),
        val integerFields: Set<String> = emptySet(),
        val booleanFields: Set<String> = emptySet(),
    )

    data class Contract(
        val integerFields: Set<String> = emptySet(),
        val booleanFields: Set<String> = emptySet(),
        val arrays: Map<String, ArrayRule> = emptyMap(),
    )

    private val trend = Contract(
        integerFields = setOf("total_paise", "document_count"),
        arrays = mapOf(
            "days" to ArrayRule(
                stringFields = setOf("date"),
                integerFields = setOf("total_paise", "document_count"),
            ),
        ),
    )

    fun isValid(path: String, payload: Map<String, Any?>): Boolean {
        val contract = contractFor(path) ?: return false
        if (contract.integerFields.any { !isExactSafeInteger(valueAt(payload, it)) }) return false
        if (contract.booleanFields.any { valueAt(payload, it) !is Boolean }) return false
        for ((arrayPath, rule) in contract.arrays) {
            val rows = valueAt(payload, arrayPath) as? List<*> ?: return false
            for (value in rows) {
                val row = value as? Map<*, *> ?: return false
                if (rule.stringFields.any { (row[it] as? String).isNullOrBlank() }) return false
                if (rule.integerFields.any { !isExactSafeInteger(row[it]) }) return false
                if (rule.booleanFields.any { row[it] !is Boolean }) return false
            }
        }
        return true
    }

    private fun contractFor(path: String): Contract? = when (path.substringBefore('?')) {
        "/reports/sales-trend" -> trend
        "/reports/balance-sheet" -> Contract(
            integerFields = setOf(
                "assets.sundry_debtors_paise", "assets.cash_paise", "assets.bank_paise",
                "liabilities.sundry_creditors_paise",
            ),
        )
        "/reports/profit-loss" -> Contract(
            integerFields = setOf("net_profit_paise", "total_other_expenses_paise"),
        )
        "/reports/purchase-register" -> Contract(
            integerFields = setOf("totals.total_paise"),
            arrays = mapOf("purchases" to ArrayRule()),
        )
        "/reports/expense-summary" -> Contract(
            integerFields = setOf("total_expense_paise", "other_income_paise"),
            arrays = mapOf(
                "categories" to ArrayRule(
                    stringFields = setOf("name"),
                    integerFields = setOf("total_paise", "transaction_count"),
                ),
            ),
        )
        "/reports/loan-summary" -> Contract(
            integerFields = setOf("total_outstanding_paise"),
            arrays = mapOf(
                "loans" to ArrayRule(
                    stringFields = setOf("lender_name"),
                    integerFields = setOf("outstanding_principal_paise"),
                    booleanFields = setOf("is_active"),
                ),
            ),
        )
        "/reports/bank-register" -> Contract(
            integerFields = setOf("total_net_movement_paise"),
            arrays = mapOf(
                "accounts" to ArrayRule(
                    stringFields = setOf("account_name"),
                    integerFields = setOf("net_movement_paise", "transaction_count"),
                    booleanFields = setOf("is_active"),
                ),
            ),
        )
        "/reports/stock" -> if (path.contains("filter=low_stock")) {
            Contract(arrays = mapOf("items" to ArrayRule()))
        } else {
            Contract(
                integerFields = setOf("totals.value_paise"),
                arrays = mapOf("items" to ArrayRule()),
            )
        }
        "/reports/order-transactions" -> Contract(
            booleanFields = setOf("has_more"),
            arrays = mapOf(
                "orders" to ArrayRule(
                    stringFields = setOf("order_type", "status", "party_name", "order_date"),
                    integerFields = setOf("subtotal_paise"),
                ),
            ),
        )
        "/reports/party-invoice-balances" -> Contract(
            integerFields = setOf("all_time_open_invoices.total_outstanding_paise"),
            booleanFields = setOf("all_time_open_invoices.has_more"),
            arrays = mapOf(
                "all_time_open_invoices.invoices" to ArrayRule(
                    stringFields = setOf("party_name", "invoice_date"),
                    integerFields = setOf("outstanding_paise"),
                ),
            ),
        )
        else -> null
    }

    private fun valueAt(root: Map<String, Any?>, path: String): Any? {
        var current: Any? = root
        for (part in path.split('.')) {
            current = (current as? Map<*, *>)?.get(part) ?: return null
        }
        return current
    }

    private fun isExactSafeInteger(value: Any?): Boolean {
        val number = value as? Number ?: return false
        return runCatching {
            BigDecimal(number.toString()).longValueExact()
                .let { it in -MAX_SAFE_JSON_INTEGER..MAX_SAFE_JSON_INTEGER }
        }.getOrDefault(false)
    }
}
