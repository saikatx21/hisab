package com.example.pos.ui.shell

/** Page geometry shared by the print renderer and its layout tests. */
internal object ReportPdfLayoutPolicy {
    enum class Family { LEDGER, STATEMENT, REGISTER, TAX, INVENTORY, OPERATIONS }

    const val PAGE_WIDTH = 595
    const val PAGE_HEIGHT = 842
    const val MARGIN = 36f
    const val BODY_BOTTOM = 784f
    const val FOOTER_RULE_Y = 798f
    const val FOOTER_BASELINE = 817f
    const val METRIC_LABEL_LINE_HEIGHT = 10f
    const val METRIC_VALUE_LINE_HEIGHT = 14f
    const val FIELD_LINE_HEIGHT = 12f

    fun family(kind: BookReportKind): Family = when (kind) {
        BookReportKind.TRIAL_BALANCE, BookReportKind.PROFIT_LOSS, BookReportKind.BALANCE_SHEET -> Family.STATEMENT
        BookReportKind.SALES_REGISTER, BookReportKind.BILL_WISE_PROFIT,
        BookReportKind.PURCHASE_REGISTER, BookReportKind.ORDER_TRANSACTIONS,
        BookReportKind.ORDER_ITEMS, BookReportKind.PARTY_TRADE_SUMMARY, BookReportKind.PARTY_PROFITABILITY,
        BookReportKind.EXPENSE_TRANSACTIONS,
        BookReportKind.FIXED_ASSET_REGISTER -> Family.REGISTER
        BookReportKind.GSTR1, BookReportKind.GSTR3B -> Family.TAX
        BookReportKind.STOCK_SUMMARY, BookReportKind.STOCK_CATEGORY_SUMMARY,
        BookReportKind.LOW_STOCK -> Family.INVENTORY
        BookReportKind.DAY_BOOK, BookReportKind.ALL_TRANSACTIONS,
        BookReportKind.CASH_BOOK, BookReportKind.LOAN_SUMMARY -> Family.LEDGER
        else -> Family.OPERATIONS
    }

    fun usesTable(kind: BookReportKind): Boolean = kind in setOf(
        BookReportKind.TRIAL_BALANCE,
        BookReportKind.ALL_TRANSACTIONS, BookReportKind.CASH_BOOK, BookReportKind.BANK_REGISTER,
        BookReportKind.EXPENSE_SUMMARY, BookReportKind.EXPENSE_TRANSACTIONS,
        BookReportKind.LOAN_SUMMARY, BookReportKind.FIXED_ASSET_REGISTER,
        BookReportKind.SALES_REGISTER,
        BookReportKind.BILL_WISE_PROFIT,
        BookReportKind.PURCHASE_REGISTER,
        BookReportKind.ORDER_TRANSACTIONS,
        BookReportKind.ORDER_ITEMS,
        BookReportKind.PARTY_TRADE_SUMMARY,
        BookReportKind.PARTY_PROFITABILITY,
        BookReportKind.STOCK_SUMMARY,
        BookReportKind.STOCK_CATEGORY_SUMMARY,
        BookReportKind.LOW_STOCK,
    )

    fun metricColumnWidth(availableWidth: Float, gap: Float): Float =
        ((availableWidth - gap) / 2f).coerceAtLeast(1f)

    fun metricCardHeight(labelLines: Int, valueLines: Int): Float =
        11f + labelLines.coerceAtLeast(1) * METRIC_LABEL_LINE_HEIGHT +
            valueLines.coerceAtLeast(1) * METRIC_VALUE_LINE_HEIGHT

    fun fieldRowHeight(labelLines: Int, valueLines: Int): Float =
        8f + maxOf(labelLines, valueLines, 1) * FIELD_LINE_HEIGHT
}
