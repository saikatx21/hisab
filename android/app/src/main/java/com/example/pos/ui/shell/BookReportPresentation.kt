package com.example.pos.ui.shell

import com.example.pos.R
import com.example.pos.ledger.VoucherReferenceDisplayPolicy
import com.example.pos.ui.displayName
import com.example.pos.ui.masterRecordName
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Pure presentation model for the read-only reports endpoints.
 *
 * The server remains the only calculator: this file formats values it already
 * returned (integer paise, rupee strings, GST section names) into rows and
 * labels. No amount is recomputed from a rule that lives here.
 */
enum class BookReportKind(val titleRes: Int) {
    TRIAL_BALANCE(R.string.report_trial_balance),
    DAY_BOOK(R.string.report_day_book),
    ALL_TRANSACTIONS(R.string.report_all_transactions),
    CASH_BOOK(R.string.report_cash_book),
    BANK_REGISTER(R.string.report_bank_register),
    EXPENSE_SUMMARY(R.string.report_expense_summary),
    EXPENSE_TRANSACTIONS(R.string.report_expense_transactions),
    EXPENSE_ITEMS(R.string.report_expense_items),
    OTHER_INCOME_TRANSACTIONS(R.string.report_other_income),
    OTHER_INCOME_ITEMS(R.string.report_other_income_items),
    OTHER_INCOME_CATEGORIES(R.string.report_other_income_categories),
    LOAN_SUMMARY(R.string.report_loan_summary),
    FIXED_ASSET_REGISTER(R.string.report_fixed_asset_register),
    PROFIT_LOSS(R.string.report_profit_loss),
    BALANCE_SHEET(R.string.report_balance_sheet),
    SALES_REGISTER(R.string.report_sales_register),
    BILL_WISE_PROFIT(R.string.report_bill_wise_profit),
    PURCHASE_REGISTER(R.string.report_purchase_register),
    ORDER_TRANSACTIONS(R.string.report_order_transactions),
    ORDER_ITEMS(R.string.report_order_items),
    PARTY_TRADE_SUMMARY(R.string.report_party_trade_summary),
    PARTY_PROFITABILITY(R.string.report_party_profitability),
    ITEM_ACTIVITY(R.string.report_item_wise_pnl),
    ITEM_PARTY_ACTIVITY(R.string.report_item_party_activity),
    ITEM_CATEGORY_ACTIVITY(R.string.report_item_category_activity),
    GSTR1(R.string.report_gstr1),
    GSTR3B(R.string.report_gstr3b),
    GST_RATE_SUMMARY(R.string.report_gst_rate_summary),
    GST_TRANSACTIONS(R.string.report_gst_transactions),
    TDS_RECEIVABLE(R.string.report_tds_receivable),
    TDS_PAYABLE(R.string.report_tds_payable),
    TCS_RECEIVABLE(R.string.report_tcs_receivable),
    SALES_HSN_SUMMARY(R.string.report_sales_hsn_summary),
    STOCK_SUMMARY(R.string.report_stock_summary),
    STOCK_CATEGORY_SUMMARY(R.string.report_stock_by_category),
    STOCK_TRANSFERS(R.string.report_stock_transfers),
    LOW_STOCK(R.string.report_low_stock),
    STOCK_DETAIL(R.string.report_stock_detail);

    fun path(period: ReportPeriod?, preflight: Boolean = false, itemsWithStockOnly: Boolean = false, partyId: Int? = null): String {
        val base = when (this) {
            TRIAL_BALANCE -> "/reports/trial-balance"
            DAY_BOOK -> "/reports/day-book"
            ALL_TRANSACTIONS -> "/reports/day-book"
            CASH_BOOK -> "/reports/cash-book"
            BANK_REGISTER -> "/reports/bank-register"
            EXPENSE_SUMMARY -> "/reports/expense-summary"
            EXPENSE_TRANSACTIONS -> "/reports/expense-transactions"
            EXPENSE_ITEMS -> "/reports/expense-items"
            OTHER_INCOME_TRANSACTIONS -> "/reports/other-income-transactions"
            OTHER_INCOME_ITEMS -> "/reports/other-income-items"
            OTHER_INCOME_CATEGORIES -> "/reports/other-income-categories"
            LOAN_SUMMARY -> "/reports/loan-summary"
            FIXED_ASSET_REGISTER -> "/reports/fixed-asset-register"
            PROFIT_LOSS -> "/reports/profit-loss"
            BALANCE_SHEET -> "/reports/balance-sheet"
            SALES_REGISTER -> "/reports/sales-register"
            BILL_WISE_PROFIT -> "/reports/bill-wise-profit"
            PURCHASE_REGISTER -> "/reports/purchase-register"
            ORDER_TRANSACTIONS -> "/reports/order-transactions"
            ORDER_ITEMS -> "/reports/order-items"
            PARTY_TRADE_SUMMARY -> "/reports/party-trade-summary"
            PARTY_PROFITABILITY -> "/reports/party-profitability"
            ITEM_ACTIVITY -> "/reports/item-activity"
            ITEM_PARTY_ACTIVITY -> "/reports/item-party-activity"
            ITEM_CATEGORY_ACTIVITY -> "/reports/item-activity"
            GSTR1 -> "/reports/gstr1"
            GSTR3B -> "/reports/gstr3b"
            GST_RATE_SUMMARY -> "/reports/gst-rate-summary"
            GST_TRANSACTIONS -> "/reports/gst-transactions"
            TDS_RECEIVABLE -> "/reports/tds-receivable"
            TDS_PAYABLE -> "/reports/tds-payable"
            TCS_RECEIVABLE -> "/reports/tcs-receivable"
            SALES_HSN_SUMMARY -> "/reports/gstr1"
            STOCK_SUMMARY, STOCK_CATEGORY_SUMMARY, LOW_STOCK, STOCK_DETAIL -> "/reports/stock"
            STOCK_TRANSFERS -> "/reports/stock-transfers"
        }
        val periodQuery = when (period) {
            null -> ""
            is ReportPeriod.Range -> "from=${period.from}&to=${period.to}"
            is ReportPeriod.AsOf -> "as_of=${period.date}"
            is ReportPeriod.FilingMonth -> "period=${period.queryValue()}" +
                if (preflight && this == GSTR1) "&preflight=1" else ""
        }
        val query = listOfNotNull(
            periodQuery.takeIf(String::isNotEmpty),
            "filter=low_stock".takeIf { this == LOW_STOCK },
            "filter=in_stock".takeIf { this == STOCK_SUMMARY && itemsWithStockOnly },
            "view=categories".takeIf { this == STOCK_CATEGORY_SUMMARY },
            "limit=500".takeIf { this in setOf(EXPENSE_TRANSACTIONS, EXPENSE_ITEMS, OTHER_INCOME_TRANSACTIONS, OTHER_INCOME_ITEMS, OTHER_INCOME_CATEGORIES, ORDER_TRANSACTIONS, ORDER_ITEMS) },
            "limit=500".takeIf { this == TDS_RECEIVABLE },
            "limit=500".takeIf { this == TDS_PAYABLE },
            "limit=500".takeIf { this == TCS_RECEIVABLE },
            "limit=500".takeIf { this == GST_TRANSACTIONS },
            "party_id=$partyId".takeIf { this == ITEM_PARTY_ACTIVITY && partyId != null && partyId > 0 },
        ).joinToString("&")
        return if (query.isEmpty()) base else "$base?$query"
    }
}

/** A reporting window. Every date is validated as a real calendar date. */
sealed class ReportPeriod {
    abstract fun isValid(): Boolean

    data class Range(val from: String, val to: String) : ReportPeriod() {
        override fun isValid(): Boolean {
            val start = calendarDate(from) ?: return false
            val end = calendarDate(to) ?: return false
            return !end.before(start)
        }
    }

    data class AsOf(val date: String) : ReportPeriod() {
        override fun isValid(): Boolean = calendarDate(date) != null
    }

    data class FilingMonth(val year: Int, val month: Int) : ReportPeriod() {
        override fun isValid(): Boolean = year in 2000..2100 && month in 1..12
        fun queryValue(): String = month.toString().padStart(2, '0') + year
    }

    companion object {
        fun today(today: Date = Date()): Range {
            val value = dateFormat().format(today)
            return Range(value, value)
        }

        fun thisWeek(today: Date = Date()): Range {
            val calendar = calendar(today)
            // Calendar.SUNDAY = 1; convert to "days since Monday" so the week
            // starts on Monday, matching the Indian business week.
            val sinceMonday = (calendar.get(Calendar.DAY_OF_WEEK) + 5) % 7
            calendar.add(Calendar.DAY_OF_MONTH, -sinceMonday)
            return Range(dateFormat().format(calendar.time), dateFormat().format(today))
        }

        fun thisMonth(today: Date = Date()): Range {
            val calendar = calendar(today)
            calendar.set(Calendar.DAY_OF_MONTH, 1)
            return Range(dateFormat().format(calendar.time), dateFormat().format(today))
        }

        /**
         * The Indian financial year quarter containing today: Apr-Jun, Jul-Sep,
         * Oct-Dec or Jan-Mar. Returns the quarter-to-date range.
         */
        fun fyQuarter(today: Date = Date()): Range {
            val calendar = calendar(today)
            val month = calendar.get(Calendar.MONTH) + 1
            val fyStartYear = if (month >= 4) calendar.get(Calendar.YEAR) else calendar.get(Calendar.YEAR) - 1
            val quarterStartMonth = when (month) {
                in 4..6 -> 4
                in 7..9 -> 7
                in 10..12 -> 10
                else -> 1
            }
            val startYear = if (quarterStartMonth == 1) fyStartYear + 1 else fyStartYear
            val start = calendar(calendar.time).apply {
                set(Calendar.YEAR, startYear)
                set(Calendar.MONTH, quarterStartMonth - 1)
                set(Calendar.DAY_OF_MONTH, 1)
            }
            return Range(dateFormat().format(start.time), dateFormat().format(today))
        }

        /** The GST filing month for a calendar date, used by GSTR-1/3B. */
        fun filingMonthOf(date: String): FilingMonth? {
            val parsed = calendarDate(date) ?: return null
            val calendar = calendar(parsed)
            return FilingMonth(calendar.get(Calendar.YEAR), calendar.get(Calendar.MONTH) + 1)
        }

        private fun calendarDate(value: String): Date? {
            val format = dateFormat()
            val parsed = runCatching { format.parse(value) }.getOrNull() ?: return null
            // Round-trip rejects lenient rollovers such as 2026-02-29 -> Mar 1.
            return parsed.takeIf { format.format(it) == value }
        }

        private fun dateFormat(): SimpleDateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
            isLenient = false
            timeZone = TimeZone.getTimeZone("UTC")
        }

        private fun calendar(date: Date): Calendar =
            Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { time = date }
    }
}

sealed class ReportValue {
    data class Text(val value: String) : ReportValue()
    data class Date(val value: String) : ReportValue()
    data class Label(val value: Int) : ReportValue()
    data class Rupees(val value: BigDecimal) : ReportValue()
    data class Status(val label: Int, val tone: StatusTone) : ReportValue()

    companion object {
        fun ofPaise(paise: Long): Rupees =
            Rupees(BigDecimal.valueOf(paise, 2).setScale(2, RoundingMode.HALF_UP))

        fun ofRupees(value: BigDecimal): Rupees =
            Rupees(value.setScale(2, RoundingMode.HALF_UP))
    }
}

/** Semantic chip tone; the UI maps these to high-contrast Material colors. */
enum class StatusTone { NEUTRAL, POSITIVE, WARNING, NEGATIVE }

data class ReportField(val label: Int, val value: ReportValue)

data class ReportRow(
    val title: ReportValue,
    val metadata: List<ReportValue> = emptyList(),
    val details: List<ReportRow> = emptyList(),
    val fields: List<ReportField> = emptyList(),
)

data class ReportSection(val title: Int, val rows: List<ReportRow>)

data class ReportValidationIssue(val message: String, val references: List<String>)

data class BookReportPresentation(
    val kind: BookReportKind,
    val period: ReportPeriod?,
    val notice: Int?,
    val metrics: List<ReportField>,
    val sections: List<ReportSection>,
    val validationIssues: List<ReportValidationIssue>,
    val isEmpty: Boolean,
    val hasMore: Boolean = false,
) {
    companion object {
        /**
         * Returns null when a required numeric field is missing or malformed —
         * including a fractional paise value. Rendering "0" for a broken amount
         * would be a wrong number on screen.
         */
        fun fromResponse(kind: BookReportKind, payload: Map<String, Any?>): BookReportPresentation? =
            when (kind) {
                BookReportKind.TRIAL_BALANCE -> trialBalance(kind, payload)
                BookReportKind.DAY_BOOK, BookReportKind.ALL_TRANSACTIONS -> dayBook(kind, payload)
                BookReportKind.CASH_BOOK -> cashBook(kind, payload)
                BookReportKind.BANK_REGISTER -> bankRegister(kind, payload)
                BookReportKind.EXPENSE_SUMMARY -> expenseSummary(kind, payload)
                BookReportKind.EXPENSE_TRANSACTIONS -> expenseTransactions(kind, payload)
                BookReportKind.EXPENSE_ITEMS -> expenseItems(kind, payload)
                BookReportKind.OTHER_INCOME_TRANSACTIONS -> otherIncomeTransactions(kind, payload)
                BookReportKind.OTHER_INCOME_ITEMS -> otherIncomeItems(kind, payload)
                BookReportKind.OTHER_INCOME_CATEGORIES -> otherIncomeCategories(kind, payload)
                BookReportKind.LOAN_SUMMARY -> loanSummary(kind, payload)
                BookReportKind.FIXED_ASSET_REGISTER -> fixedAssetRegister(kind, payload)
                BookReportKind.PROFIT_LOSS -> profitAndLoss(kind, payload)
                BookReportKind.BALANCE_SHEET -> balanceSheet(kind, payload)
                BookReportKind.SALES_REGISTER -> salesRegister(kind, payload)
                BookReportKind.BILL_WISE_PROFIT -> billWiseProfit(kind, payload)
                BookReportKind.PURCHASE_REGISTER -> purchaseRegister(kind, payload)
                BookReportKind.ORDER_TRANSACTIONS -> orderTransactions(kind, payload)
                BookReportKind.ORDER_ITEMS -> orderItems(kind, payload)
                BookReportKind.PARTY_TRADE_SUMMARY -> partyTradeSummary(kind, payload)
                BookReportKind.PARTY_PROFITABILITY -> partyProfitability(kind, payload)
                BookReportKind.ITEM_ACTIVITY -> itemActivity(kind, payload)
                BookReportKind.ITEM_PARTY_ACTIVITY -> itemPartyActivity(kind, payload)
                BookReportKind.ITEM_CATEGORY_ACTIVITY -> itemCategoryActivity(kind, payload)
                BookReportKind.GSTR1 -> gstr1(kind, payload)
                BookReportKind.GSTR3B -> gstr3b(kind, payload)
                BookReportKind.GST_RATE_SUMMARY -> gstRateSummary(kind, payload)
                BookReportKind.GST_TRANSACTIONS -> gstTransactions(kind, payload)
                BookReportKind.TDS_RECEIVABLE -> tdsReceivable(kind, payload)
                BookReportKind.TDS_PAYABLE -> tdsPayable(kind, payload)
                BookReportKind.TCS_RECEIVABLE -> tcsReceivable(kind, payload)
                BookReportKind.SALES_HSN_SUMMARY -> salesHsnSummary(kind, payload)
                BookReportKind.STOCK_SUMMARY, BookReportKind.LOW_STOCK,
                BookReportKind.STOCK_DETAIL -> stockSummary(kind, payload)
                BookReportKind.STOCK_CATEGORY_SUMMARY -> stockCategorySummary(kind, payload)
                BookReportKind.STOCK_TRANSFERS -> stockTransfers(kind, payload)
            }
    }
}

private fun stockCategorySummary(kind: BookReportKind, payload: Map<String, Any?>): BookReportPresentation? {
    val categories = payload.rows("categories") ?: return null
    val totals = payload.obj("totals")
    val rows = categories.map { category ->
        val quantity = category.quantity("qty") ?: return null
        val value = category.paise("value_paise") ?: return null
        val count = category.paise("item_count") ?: return null
        ReportRow(
            title = textValue(displayName(category.text("category") ?: "Uncategorized")),
            fields = listOf(
                ReportField(R.string.report_quantity, ReportValue.Text(quantity)),
                ReportField(R.string.report_item_count, ReportValue.Text(count.toString())),
                ReportField(R.string.report_value, ReportValue.ofPaise(value)),
            ),
        )
    }
    return BookReportPresentation(
        kind = kind,
        period = payload.periodRange(),
        notice = null,
        metrics = listOfNotNull(
            totals?.quantity("qty")?.let { ReportField(R.string.report_quantity, ReportValue.Text(it)) },
            totals?.paise("value_paise")?.let { metric(R.string.report_stock_value, ReportValue.ofPaise(it)) },
        ),
        sections = listOf(ReportSection(R.string.report_stock_categories, rows)),
        validationIssues = emptyList(),
        isEmpty = categories.isEmpty(),
    )
}

private fun itemActivity(kind: BookReportKind, payload: Map<String, Any?>): BookReportPresentation? {
    val items = payload.rows("items") ?: return null
    val totals = payload.obj("totals")
    val rows = items.map { item ->
        val title = textValue(masterRecordName(item.text("name") ?: return null))
        val quantityFields = listOf(
            "sale_qty" to R.string.report_item_sale_qty,
            "sales_return_qty" to R.string.report_item_sales_return_qty,
            "net_sales_qty" to R.string.report_item_net_sales_qty,
            "purchase_qty" to R.string.report_item_purchase_qty,
            "purchase_return_qty" to R.string.report_item_purchase_return_qty,
            "net_purchase_qty" to R.string.report_item_net_purchase_qty,
        ).map { (key, label) ->
            ReportField(label, ReportValue.Text(item.quantity(key) ?: return null))
        }
        val moneyFields = listOf(
            "sales_gross_paise" to R.string.report_item_sales_gross,
            "sales_returns_paise" to R.string.report_item_sales_returns,
            "net_sales_paise" to R.string.report_item_net_sales,
            "cogs_paise" to R.string.report_item_cogs,
            "cogs_reversed_paise" to R.string.report_item_cogs_reversed,
            "net_cogs_paise" to R.string.report_item_net_cogs,
            "gross_profit_paise" to R.string.report_item_gross_profit,
            "purchases_gross_paise" to R.string.report_item_purchases_gross,
            "purchase_returns_paise" to R.string.report_item_purchase_returns,
            "net_purchase_paise" to R.string.report_item_net_purchases,
        ).map { (key, label) ->
            ReportField(label, ReportValue.ofPaise(item.paise(key) ?: return null))
        }
        ReportRow(
            title = title,
            metadata = listOfNotNull(item.text("category")?.let(::displayName)?.let(ReportValue::Text)),
            fields = quantityFields + moneyFields,
        )
    }
    return BookReportPresentation(
        kind = kind,
        period = payload.periodRange(),
        notice = null,
        metrics = listOfNotNull(
            totals?.paise("net_sales_paise")?.let { metric(R.string.report_item_net_sales, ReportValue.ofPaise(it)) },
            totals?.paise("gross_profit_paise")?.let { metric(R.string.report_item_gross_profit, ReportValue.ofPaise(it)) },
            totals?.paise("net_purchase_paise")?.let { metric(R.string.report_item_net_purchases, ReportValue.ofPaise(it)) },
        ),
        sections = listOf(ReportSection(R.string.report_item_activity_rows, rows)),
        validationIssues = emptyList(),
        isEmpty = items.isEmpty(),
    )
}

/** Groups the saved item report's additive values by the item's current category. */
private fun itemPartyActivity(kind: BookReportKind, payload: Map<String, Any?>): BookReportPresentation? {
    val items = payload.rows("items") ?: return null
    val rows = items.map { item ->
        val title = textValue(masterRecordName(item.text("item_name") ?: return null))
        val quantities = listOf(
            "sale_qty" to R.string.report_item_sale_qty,
            "sales_return_qty" to R.string.report_item_sales_return_qty,
            "net_sales_qty" to R.string.report_item_net_sales_qty,
            "purchase_qty" to R.string.report_item_purchase_qty,
            "purchase_return_qty" to R.string.report_item_purchase_return_qty,
            "net_purchase_qty" to R.string.report_item_net_purchase_qty,
        ).map { (key, label) -> ReportField(label, ReportValue.Text(item.quantity(key) ?: return null)) }
        val amounts = listOf(
            "sales_paise" to R.string.report_item_sales_gross,
            "sales_returns_paise" to R.string.report_item_sales_returns,
            "net_sales_paise" to R.string.report_item_net_sales,
            "purchases_paise" to R.string.report_item_purchases_gross,
            "purchase_returns_paise" to R.string.report_item_purchase_returns,
            "net_purchase_paise" to R.string.report_item_net_purchases,
        ).map { (key, label) -> ReportField(label, ReportValue.ofPaise(item.paise(key) ?: return null)) }
        ReportRow(
            title = title,
            metadata = listOf(ReportValue.Text(masterRecordName(item.text("party_name") ?: "Unattributed"))),
            fields = quantities + amounts,
        )
    }
    return BookReportPresentation(
        kind = kind,
        period = payload.periodRange(),
        notice = null,
        metrics = emptyList(),
        sections = listOf(ReportSection(R.string.report_item_party_activity, rows)),
        validationIssues = emptyList(),
        isEmpty = items.isEmpty(),
    )
}

private fun itemCategoryActivity(
    kind: BookReportKind,
    payload: Map<String, Any?>,
): BookReportPresentation? {
    val items = payload.rows("items") ?: return null
    val totals = payload.obj("totals")
    val categories = items.groupBy { it.text("category")?.trim()?.takeIf(String::isNotEmpty) ?: "general" }
        .entries.sortedWith(compareBy({ it.key.lowercase(Locale.ROOT) }, { it.key }))
    val quantityFields = listOf(
        "sale_qty" to R.string.report_item_sale_qty,
        "sales_return_qty" to R.string.report_item_sales_return_qty,
        "net_sales_qty" to R.string.report_item_net_sales_qty,
        "purchase_qty" to R.string.report_item_purchase_qty,
        "purchase_return_qty" to R.string.report_item_purchase_return_qty,
        "net_purchase_qty" to R.string.report_item_net_purchase_qty,
    )
    val moneyFields = listOf(
        "sales_gross_paise" to R.string.report_item_sales_gross,
        "sales_returns_paise" to R.string.report_item_sales_returns,
        "net_sales_paise" to R.string.report_item_net_sales,
        "cogs_paise" to R.string.report_item_cogs,
        "cogs_reversed_paise" to R.string.report_item_cogs_reversed,
        "net_cogs_paise" to R.string.report_item_net_cogs,
        "gross_profit_paise" to R.string.report_item_gross_profit,
        "purchases_gross_paise" to R.string.report_item_purchases_gross,
        "purchase_returns_paise" to R.string.report_item_purchase_returns,
        "net_purchase_paise" to R.string.report_item_net_purchases,
    )
    val rows = categories.map { (category, categoryItems) ->
        val fields = quantityFields.map { (key, label) ->
            val sum = categoryItems.fold(BigDecimal.ZERO) { total, item ->
                total + (item.text(key)?.toBigDecimalOrNull() ?: BigDecimal.ZERO)
            }
            ReportField(label, ReportValue.Text(sum.stripTrailingZeros().toPlainString()))
        } + moneyFields.map { (key, label) ->
            val sum = categoryItems.sumOf { it.paise(key) ?: 0L }
            ReportField(label, ReportValue.ofPaise(sum))
        }
        ReportRow(title = textValue(displayName(category)), metadata = emptyList(), fields = fields)
    }
    return BookReportPresentation(
        kind = kind,
        period = payload.periodRange(),
        notice = R.string.report_item_category_activity_notice,
        metrics = listOfNotNull(
            totals?.paise("net_sales_paise")?.let { metric(R.string.report_item_net_sales, ReportValue.ofPaise(it)) },
            totals?.paise("gross_profit_paise")?.let { metric(R.string.report_item_gross_profit, ReportValue.ofPaise(it)) },
            totals?.paise("net_purchase_paise")?.let { metric(R.string.report_item_net_purchases, ReportValue.ofPaise(it)) },
        ),
        sections = listOf(ReportSection(R.string.report_item_category_activity_rows, rows)),
        validationIssues = emptyList(),
        isEmpty = items.isEmpty(),
    )
}

private fun stockTransfers(kind: BookReportKind, payload: Map<String, Any?>): BookReportPresentation? {
    val transfers = payload.rows("transfers") ?: return null
    val rows = transfers.map { transfer ->
        val value = transfer.paise("cost_paise") ?: return null
        ReportRow(
            title = textValue(transfer.text("product_name")?.let(::displayName) ?: transfer.text("product_id").orEmpty()),
            metadata = listOfNotNull(
                dateValue(transfer.text("txn_date")),
                VoucherReferenceDisplayPolicy.reference(transfer.text("client_ref"))?.let(ReportValue::Text),
            ),
            fields = listOf(
                ReportField(R.string.report_quantity, ReportValue.Text(transfer.quantity("qty") ?: return null)),
                ReportField(R.string.report_stock_transfer_value, ReportValue.ofPaise(value)),
                ReportField(R.string.report_stock_transfer_from, textValue(transfer.text("from_location")?.let(::displayName))),
                ReportField(R.string.report_stock_transfer_to, textValue(transfer.text("to_location")?.let(::displayName))),
                ReportField(R.string.report_stock_transfer_note, textValue(transfer.text("narration"))),
            ),
        )
    }
    val totals = payload.obj("totals")
    return BookReportPresentation(
        kind = kind,
        period = payload.periodRange(),
        notice = null,
        metrics = listOfNotNull(
            totals?.quantity("qty")?.let { ReportField(R.string.report_quantity, ReportValue.Text(it)) },
            totals?.paise("cost_paise")?.let { metric(R.string.report_stock_transfer_value, ReportValue.ofPaise(it)) },
        ),
        sections = listOf(ReportSection(R.string.report_stock_transfer_rows, rows)),
        validationIssues = emptyList(),
        isEmpty = transfers.isEmpty(),
    )
}

// ---------------------------------------------------------------------------
// Payload helpers. JSON nulls arrive as null; every accessor is total.
// ---------------------------------------------------------------------------

private fun Map<String, Any?>.obj(key: String): Map<String, Any?>? =
    (this[key] as? Map<*, *>)?.entries?.associate { it.key.toString() to it.value }

private fun Map<String, Any?>.rows(key: String): List<Map<String, Any?>>? =
    (this[key] as? List<*>)?.mapNotNull { item ->
        (item as? Map<*, *>)?.entries?.associate { it.key.toString() to it.value }
    }

private fun Map<String, Any?>.text(key: String): String? =
    this[key]?.toString()?.takeIf { it.isNotBlank() && it != "null" }

/** Quantities are decimal counts, never integer money/paise values. */
private fun Map<String, Any?>.quantity(key: String): String? {
    val value = text(key)?.toBigDecimalOrNull()?.stripTrailingZeros() ?: return null
    if (value.scale() > 3) return null
    return value.toPlainString()
}

private fun Map<String, Any?>.bool(key: String): Boolean? = when (val value = this[key]) {
    is Boolean -> value
    is Number -> value.toInt() != 0
    is String -> value == "true" || value == "1"
    else -> null
}

/** Integer paise only: a decimal or non-numeric value is malformed, not zero. */
private fun Map<String, Any?>.paise(key: String): Long? = integralLong(this[key])

private fun integralLong(value: Any?): Long? = when (value) {
    is Int -> value.toLong()
    is Long -> value
    is Short -> value.toLong()
    is Byte -> value.toLong()
    is Float -> value.toDouble().takeIf { it % 1.0 == 0.0 }?.toLong()
    is Double -> value.takeIf { it.isFinite() && it % 1.0 == 0.0 }?.toLong()
    is String -> value.toLongOrNull()
    else -> null
}

/** GST report amounts are already rupee values, not paise. */
private fun rupeeValue(value: Any?): ReportValue.Rupees? {
    val amount = when (value) {
        is Int -> BigDecimal(value)
        is Long -> BigDecimal.valueOf(value)
        is Float -> value.toDouble().takeIf { it.isFinite() }?.let(::BigDecimal)
        is Double -> value.takeIf { it.isFinite() }?.let(::BigDecimal)
        is String -> value.toBigDecimalOrNull()
        else -> null
    } ?: return null
    return ReportValue.ofRupees(amount)
}

private fun Map<String, Any?>.rupees(key: String): ReportValue.Rupees? = rupeeValue(this[key])

private fun Map<String, Any?>.periodRange(): ReportPeriod.Range? {
    val period = obj("period") ?: return null
    val from = period.text("from") ?: return null
    val to = period.text("to") ?: return null
    return ReportPeriod.Range(from, to).takeIf { it.isValid() }
}

private fun Map<String, Any?>.filingMonth(): ReportPeriod.FilingMonth? {
    val fp = text("fp") ?: return null
    if (!Regex("^[0-9]{6}$").matches(fp)) return null
    val month = fp.substring(0, 2).toIntOrNull() ?: return null
    val year = fp.substring(2).toIntOrNull() ?: return null
    return ReportPeriod.FilingMonth(year, month).takeIf { it.isValid() }
}

/**
 * Server timestamps are UTC. Indian books display the IST calendar date, so a
 * 20:00 UTC voucher correctly belongs to the next day in India.
 */
private fun istDate(raw: String?): String? {
    val value = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val dateOnly = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
        isLenient = false
        timeZone = TimeZone.getTimeZone("UTC")
    }
    if (Regex("^[0-9]{4}-[0-9]{2}-[0-9]{2}$").matches(value)) {
        val parsed = runCatching { dateOnly.parse(value) }.getOrNull() ?: return null
        return value.takeIf { dateOnly.format(parsed) == value }
    }
    // The server stores UTC timestamps. Indian books display the IST calendar
    // date, so a 20:00 UTC voucher correctly belongs to the next day in India.
    val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply {
        isLenient = false
        timeZone = TimeZone.getTimeZone("UTC")
    }
    val parsed = runCatching {
        timestamp.parse(value.replace('T', ' ').take(19))
    }.getOrNull() ?: return null
    val ist = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("Asia/Kolkata")
    }
    return ist.format(parsed)
}

private fun dateValue(raw: String?): ReportValue? =
    istDate(raw)?.let { ReportValue.Date(it) }

private fun textValue(raw: Any?): ReportValue =
    ReportValue.Text(raw?.toString().orEmpty())

/** Server-reported document/sync state, rendered as a semantic chip. */
private fun statusValue(raw: Any?): ReportValue.Status? = when (raw?.toString()?.lowercase()) {
    "open" -> ReportValue.Status(R.string.report_status_open, StatusTone.WARNING)
    "cancelled" -> ReportValue.Status(R.string.report_status_cancelled, StatusTone.NEUTRAL)
    "paid" -> ReportValue.Status(R.string.report_status_paid, StatusTone.POSITIVE)
    "partial", "partially_paid" -> ReportValue.Status(R.string.report_status_partial, StatusTone.WARNING)
    "overdue" -> ReportValue.Status(R.string.report_status_overdue, StatusTone.NEGATIVE)
    "synced", "posted" -> ReportValue.Status(R.string.report_status_synced, StatusTone.POSITIVE)
    "queued", "pending" -> ReportValue.Status(R.string.report_status_queued, StatusTone.NEUTRAL)
    else -> null
}

private fun metric(label: Int, value: ReportValue.Rupees): ReportField =
    ReportField(label, value)

// ---------------------------------------------------------------------------
// Per-report mapping
// ---------------------------------------------------------------------------

private fun trialBalance(kind: BookReportKind, payload: Map<String, Any?>): BookReportPresentation? {
    val accounts = payload.rows("accounts") ?: return null
    val totalDebit = payload.paise("totalDebit") ?: return null
    val totalCredit = payload.paise("totalCredit") ?: return null
    val net = payload.paise("net") ?: return null
    val balanced = payload.bool("balanced") ?: return null

    val rows = accounts.map { account ->
        val debit = account.paise("debit_paise") ?: return null
        val credit = account.paise("credit_paise") ?: return null
        val balance = account.paise("balance_paise") ?: return null
        ReportRow(
            title = textValue(account.text("name")?.let(::displayName) ?: account.text("code").orEmpty()),
            metadata = listOfNotNull(account.text("code")?.let(ReportValue::Text)),
            fields = listOf(
                ReportField(R.string.report_debit, ReportValue.ofPaise(debit)),
                ReportField(R.string.report_credit, ReportValue.ofPaise(credit)),
                ReportField(R.string.report_balance, ReportValue.ofPaise(balance)),
            ),
        )
    }
    return BookReportPresentation(
        kind = kind,
        period = null,
        notice = if (balanced) R.string.report_balanced else R.string.report_out_of_balance,
        metrics = listOf(
            metric(R.string.report_total_debit, ReportValue.ofPaise(totalDebit)),
            metric(R.string.report_total_credit, ReportValue.ofPaise(totalCredit)),
            metric(R.string.report_net, ReportValue.ofPaise(net)),
        ),
        sections = listOf(ReportSection(R.string.report_accounts, rows)),
        validationIssues = emptyList(),
        isEmpty = accounts.isEmpty(),
    )
}

private fun dayBook(kind: BookReportKind, payload: Map<String, Any?>): BookReportPresentation? {
    val vouchers = payload.rows("vouchers") ?: return null
    val totals = payload.obj("totals") ?: return null
    val debit = totals.paise("debit_paise") ?: return null
    val credit = totals.paise("credit_paise") ?: return null

    val rows = vouchers.map { voucher ->
        val lines = voucher.rows("lines").orEmpty().map { line ->
            ReportRow(
                title = textValue(line.text("account_name")?.let(::displayName) ?: line.text("account_code").orEmpty()),
                metadata = listOfNotNull(
                    line.text("account_code")?.let(ReportValue::Text),
                ),
                fields = listOf(
                    ReportField(R.string.report_debit, ReportValue.ofPaise(line.paise("debit_paise") ?: 0)),
                    ReportField(R.string.report_credit, ReportValue.ofPaise(line.paise("credit_paise") ?: 0)),
                ),
            )
        }
        ReportRow(
            title = textValue(
                VoucherReferenceDisplayPolicy.reference(voucher.text("ref"))
                    ?: VoucherReferenceDisplayPolicy.narration(voucher.text("narration"))
                    ?: voucher.text("type")?.replace('_', ' ')?.let(::displayName).orEmpty(),
            ),
            metadata = listOfNotNull(
                dateValue(voucher.text("date")),
                voucher.text("type")?.replace('_', ' ')?.let(::displayName)?.let(ReportValue::Text),
            ),
            details = lines,
            fields = listOf(
                ReportField(R.string.report_debit, ReportValue.ofPaise(voucher.paise("debit_paise") ?: 0)),
                ReportField(R.string.report_credit, ReportValue.ofPaise(voucher.paise("credit_paise") ?: 0)),
            ),
        )
    }
    return BookReportPresentation(
        kind = kind,
        period = payload.periodRange(),
        notice = null,
        metrics = listOf(
            metric(R.string.report_total_debit, ReportValue.ofPaise(debit)),
            metric(R.string.report_total_credit, ReportValue.ofPaise(credit)),
        ),
        sections = listOf(ReportSection(R.string.report_vouchers, rows)),
        validationIssues = emptyList(),
        isEmpty = vouchers.isEmpty(),
    )
}

private fun cashBook(kind: BookReportKind, payload: Map<String, Any?>): BookReportPresentation? {
    val opening = payload.paise("opening_paise") ?: return null
    val closing = payload.paise("closing_paise") ?: return null
    val totals = payload.obj("totals") ?: return null
    val receipts = totals.paise("receipts_paise") ?: return null
    val payments = totals.paise("payments_paise") ?: return null
    val entries = payload.rows("entries") ?: return null

    val rows = entries.map { entry ->
        val running = entry.paise("running_balance_paise") ?: return null
        ReportRow(
            title = textValue(VoucherReferenceDisplayPolicy.reference(entry.text("ref"))
                ?: VoucherReferenceDisplayPolicy.narration(entry.text("narration")).orEmpty()),
            metadata = listOfNotNull(dateValue(entry.text("date"))),
            fields = listOf(
                ReportField(R.string.report_running_balance, ReportValue.ofPaise(running)),
                ReportField(R.string.report_receipt, ReportValue.ofPaise(entry.paise("receipt_paise") ?: 0)),
                ReportField(R.string.report_payment, ReportValue.ofPaise(entry.paise("payment_paise") ?: 0)),
            ),
        )
    }
    return BookReportPresentation(
        kind = kind,
        period = payload.periodRange(),
        notice = null,
        metrics = listOf(
            metric(R.string.report_closing_balance, ReportValue.ofPaise(closing)),
            metric(R.string.report_opening_balance, ReportValue.ofPaise(opening)),
            metric(R.string.report_receipts, ReportValue.ofPaise(receipts)),
            metric(R.string.report_payments, ReportValue.ofPaise(payments)),
        ),
        sections = listOf(ReportSection(R.string.report_cash_entries, rows)),
        validationIssues = emptyList(),
        isEmpty = entries.isEmpty(),
    )
}

private fun bankRegister(kind: BookReportKind, payload: Map<String, Any?>): BookReportPresentation? {
    val accounts = payload.rows("accounts") ?: return null
    val totalMovement = payload.paise("total_net_movement_paise") ?: return null
    val rows = accounts.map { account ->
        val movement = account.paise("net_movement_paise") ?: return null
        val transactions = account.paise("transaction_count") ?: return null
        ReportRow(
            title = textValue(account.text("account_name")?.let(::displayName).orEmpty()),
            metadata = listOfNotNull(account.text("bank_name")?.let { textValue(displayName(it)) }),
            fields = listOf(
                ReportField(R.string.report_net_movement, ReportValue.ofPaise(movement)),
                ReportField(R.string.report_transaction_count, ReportValue.Text(transactions.toString())),
            ),
        )
    }
    return BookReportPresentation(
        kind = kind,
        period = payload.periodRange(),
        notice = null,
        metrics = listOf(metric(R.string.report_net_movement, ReportValue.ofPaise(totalMovement))),
        sections = listOf(ReportSection(R.string.books_group_bank, rows)),
        validationIssues = emptyList(),
        isEmpty = accounts.all { (it.paise("transaction_count") ?: 0L) == 0L },
    )
}

private fun profitAndLoss(kind: BookReportKind, payload: Map<String, Any?>): BookReportPresentation? {
    val netProfit = payload.paise("net_profit_paise") ?: return null
    val grossProfit = payload.paise("gross_profit_paise") ?: return null
    val costOfGoods = payload.paise("cost_of_goods_sold_paise") ?: return null
    val revenue = payload.obj("revenue")
    val revenueTotal = revenue?.paise("total_paise") ?: 0L
    val expenses = payload.rows("expenses").orEmpty()

    val revenueSection = ReportSection(
        R.string.report_revenue,
        listOf(
            ReportRow(
                title = ReportValue.Label(R.string.report_goods_revenue),
                fields = listOf(ReportField(R.string.report_amount, ReportValue.ofPaise(revenue?.paise("goods_paise") ?: 0))),
            ),
            ReportRow(
                title = ReportValue.Label(R.string.report_service_revenue),
                fields = listOf(ReportField(R.string.report_amount, ReportValue.ofPaise(revenue?.paise("services_paise") ?: 0))),
            ),
            ReportRow(
                title = ReportValue.Label(R.string.report_other_revenue),
                fields = listOf(ReportField(R.string.report_amount, ReportValue.ofPaise(revenue?.paise("other_paise") ?: 0))),
            ),
        ),
    )
    val costSection = ReportSection(
        R.string.report_cost_of_sales,
        listOf(
            ReportRow(
                title = ReportValue.Label(R.string.report_cost_of_goods_sold),
                fields = listOf(ReportField(R.string.report_amount, ReportValue.ofPaise(costOfGoods))),
            ),
        ),
    )
    val expenseSection = ReportSection(
        R.string.report_expenses,
        expenses.map { expense ->
            ReportRow(
                title = textValue(expense.text("name")?.let(::displayName) ?: expense.text("code").orEmpty()),
                metadata = listOfNotNull(expense.text("code")?.let(ReportValue::Text)),
                fields = listOf(
                    ReportField(R.string.report_amount, ReportValue.ofPaise(expense.paise("amount_paise") ?: 0)),
                ),
            )
        },
    )
    return BookReportPresentation(
        kind = kind,
        period = payload.periodRange(),
        notice = if (payload.bool("zero_cost_opening_stock_caveat") == true) {
            R.string.report_opening_stock_caveat
        } else null,
        metrics = listOf(
            metric(R.string.report_net_profit, ReportValue.ofPaise(netProfit)),
            metric(R.string.report_gross_profit, ReportValue.ofPaise(grossProfit)),
            metric(R.string.report_revenue, ReportValue.ofPaise(revenueTotal)),
        ),
        sections = listOf(revenueSection, costSection, expenseSection),
        validationIssues = emptyList(),
        isEmpty = revenueTotal == 0L && expenses.isEmpty() && netProfit == 0L,
    )
}

private fun expenseSummary(kind: BookReportKind, payload: Map<String, Any?>): BookReportPresentation? {
    val categories = payload.rows("categories") ?: return null
    val total = payload.paise("total_expense_paise") ?: return null
    val otherIncome = payload.paise("other_income_paise") ?: return null
    val rows = categories.map { category ->
        val amount = category.paise("total_paise") ?: return null
        ReportRow(
            title = textValue(category.text("name")?.let(::displayName).orEmpty()),
            fields = listOf(ReportField(R.string.report_amount, ReportValue.ofPaise(amount))),
        )
    }
    return BookReportPresentation(
        kind = kind,
        period = payload.periodRange(),
        notice = null,
        metrics = listOf(
            metric(R.string.dashboard_expenses, ReportValue.ofPaise(total)),
            metric(R.string.report_other_income, ReportValue.ofPaise(otherIncome)),
        ),
        sections = listOf(ReportSection(R.string.books_group_expenses, rows)),
        validationIssues = emptyList(),
        isEmpty = total == 0L,
    )
}

private fun expenseTransactions(kind: BookReportKind, payload: Map<String, Any?>): BookReportPresentation? {
    val transactions = payload.rows("transactions") ?: return null
    val hasMore = payload.bool("has_more") ?: return null
    val rows = transactions.map { transaction ->
        val date = transaction.text("txn_date") ?: return null
        val category = transaction.text("category_name")?.let(::displayName)?.takeIf(String::isNotBlank) ?: return null
        val mode = transaction.text("mode")?.let(::displayName)?.takeIf(String::isNotBlank) ?: return null
        val narration = transaction.text("narration") ?: return null
        val clientRef = transaction.text("client_ref") ?: return null
        val amount = transaction.paise("amount_paise") ?: return null
        ReportRow(
            title = ReportValue.Date(date),
            metadata = listOf(textValue(category), textValue(mode)),
            fields = listOf(
                ReportField(R.string.report_expense_narration, textValue(narration)),
                ReportField(R.string.report_expense_reference, textValue(VoucherReferenceDisplayPolicy.reference(clientRef).orEmpty())),
                ReportField(R.string.report_amount, ReportValue.ofPaise(amount)),
            ),
        )
    }
    return BookReportPresentation(
        kind = kind,
        period = payload.periodRange(),
        notice = R.string.report_expense_transactions_more_notice.takeIf { hasMore },
        metrics = emptyList(),
        sections = listOf(ReportSection(R.string.books_group_expenses, rows)),
        validationIssues = emptyList(),
        isEmpty = rows.isEmpty(),
        hasMore = hasMore,
    )
}

private fun expenseItems(kind: BookReportKind, payload: Map<String, Any?>): BookReportPresentation? {
    val items = payload.rows("items") ?: return null
    val hasMore = payload.bool("has_more") ?: return null
    val limit = integralLong(payload["limit"]) ?: return null
    val offset = integralLong(payload["offset"]) ?: return null
    if (limit !in 1L..500L || offset < 0L) return null
    val total = payload.paise("total_expense_paise")?.takeIf { it >= 0 } ?: return null
    val rows = items.map { item ->
        val name = item.text("item_name")?.takeIf(String::isNotBlank) ?: return null
        val itemId = item.text("item_id")
        val amount = item.paise("total_paise")?.takeIf { it >= 0 } ?: return null
        val count = item.paise("transaction_count")?.takeIf { it >= 0 } ?: return null
        ReportRow(
            title = textValue(if (itemId == null) name else masterRecordName(name)),
            fields = listOf(
                ReportField(R.string.report_amount, ReportValue.ofPaise(amount)),
                ReportField(R.string.report_expense_transactions_count, ReportValue.Text(count.toString())),
            ),
        )
    }
    return BookReportPresentation(
        kind = kind,
        period = payload.periodRange(),
        notice = R.string.report_expense_items_more_notice.takeIf { hasMore },
        metrics = listOf(metric(R.string.report_total_expense, ReportValue.ofPaise(total))),
        sections = if (rows.isEmpty()) emptyList() else listOf(ReportSection(R.string.report_expense_items, rows)),
        validationIssues = emptyList(),
        isEmpty = rows.isEmpty(),
        hasMore = hasMore,
    )
}

private fun otherIncomeTransactions(kind: BookReportKind, payload: Map<String, Any?>): BookReportPresentation? {
    val transactions = payload.rows("transactions") ?: return null
    val hasMore = payload.bool("has_more") ?: return null
    val limit = integralLong(payload["limit"]) ?: return null
    val offset = integralLong(payload["offset"]) ?: return null
    if (limit !in 1L..500L || offset < 0L) return null
    val rows = transactions.map { transaction ->
        val date = transaction.text("txn_date")?.takeIf(String::isNotBlank) ?: return null
        val mode = transaction.text("mode")?.let(::displayName)?.takeIf(String::isNotBlank) ?: return null
        val narration = transaction.text("narration") ?: return null
        val clientRef = transaction.text("client_ref")?.takeIf(String::isNotBlank) ?: return null
        val amount = transaction.paise("amount_paise")?.takeIf { it > 0 } ?: return null
        ReportRow(
            title = ReportValue.Date(date),
            metadata = listOf(textValue(mode)),
            fields = listOf(
                ReportField(R.string.business_other_income_narration, textValue(narration)),
                ReportField(R.string.business_other_income_client_reference, textValue(VoucherReferenceDisplayPolicy.reference(clientRef).orEmpty())),
                ReportField(R.string.report_amount, ReportValue.ofPaise(amount)),
            ),
        )
    }
    return BookReportPresentation(
        kind = kind,
        period = payload.periodRange(),
        notice = R.string.report_other_income_more_notice.takeIf { hasMore },
        metrics = emptyList(),
        sections = listOf(ReportSection(R.string.report_other_income, rows)),
        validationIssues = emptyList(),
        isEmpty = rows.isEmpty(),
        hasMore = hasMore,
    )
}

private fun otherIncomeItems(kind: BookReportKind, payload: Map<String, Any?>): BookReportPresentation? {
    val items = payload.rows("items") ?: return null
    val hasMore = payload.bool("has_more") ?: return null
    val limit = integralLong(payload["limit"]) ?: return null
    val offset = integralLong(payload["offset"]) ?: return null
    if (limit !in 1L..500L || offset < 0L) return null
    val total = payload.paise("total_income_paise")?.takeIf { it >= 0 } ?: return null
    val rows = items.map { item ->
        val name = item.text("item_name")?.takeIf(String::isNotBlank) ?: return null
        val amount = item.paise("total_paise")?.takeIf { it >= 0 } ?: return null
        val count = item.paise("transaction_count")?.takeIf { it >= 0 } ?: return null
        ReportRow(
            title = textValue(if (item.text("item_id") == null) name else masterRecordName(name)),
            fields = listOf(
                ReportField(R.string.report_amount, ReportValue.ofPaise(amount)),
                ReportField(R.string.report_expense_transactions_count, ReportValue.Text(count.toString())),
            ),
        )
    }
    return BookReportPresentation(
        kind = kind,
        period = payload.periodRange(),
        notice = R.string.report_expense_items_more_notice.takeIf { hasMore },
        metrics = listOf(metric(R.string.report_total_other_income, ReportValue.ofPaise(total))),
        sections = if (rows.isEmpty()) emptyList() else listOf(ReportSection(R.string.report_other_income_items, rows)),
        validationIssues = emptyList(),
        isEmpty = rows.isEmpty(),
        hasMore = hasMore,
    )
}

private fun otherIncomeCategories(kind: BookReportKind, payload: Map<String, Any?>): BookReportPresentation? {
    val categories = payload.rows("categories") ?: return null
    val hasMore = payload.bool("has_more") ?: return null
    val limit = integralLong(payload["limit"]) ?: return null
    val offset = integralLong(payload["offset"]) ?: return null
    if (limit !in 1L..500L || offset < 0L) return null
    val total = payload.paise("total_income_paise")?.takeIf { it >= 0 } ?: return null
    val rows = categories.map { category ->
        val name = category.text("category_name")?.takeIf(String::isNotBlank) ?: return null
        val amount = category.paise("total_paise")?.takeIf { it >= 0 } ?: return null
        val count = category.paise("transaction_count")?.takeIf { it >= 0 } ?: return null
        ReportRow(
            title = textValue(if (name == "Unassigned") name else masterRecordName(name)),
            fields = listOf(
                ReportField(R.string.report_amount, ReportValue.ofPaise(amount)),
                ReportField(R.string.report_expense_transactions_count, ReportValue.Text(count.toString())),
            ),
        )
    }
    return BookReportPresentation(
        kind = kind,
        period = payload.periodRange(),
        notice = R.string.report_other_income_categories_more_notice.takeIf { hasMore },
        metrics = listOf(metric(R.string.report_total_other_income, ReportValue.ofPaise(total))),
        sections = if (rows.isEmpty()) emptyList() else listOf(ReportSection(R.string.report_other_income_categories, rows)),
        validationIssues = emptyList(),
        isEmpty = rows.isEmpty(),
        hasMore = hasMore,
    )
}

private fun tdsReceivable(kind: BookReportKind, payload: Map<String, Any?>): BookReportPresentation? {
    val allocations = payload.rows("allocations") ?: return null
    val hasMore = payload.bool("has_more") ?: return null
    val limit = integralLong(payload["limit"]) ?: return null
    val offset = integralLong(payload["offset"]) ?: return null
    if (limit !in 1L..500L || offset < 0L) return null
    val rows = allocations.map { allocation ->
        val date = allocation.text("tds_event_date")?.takeIf(String::isNotBlank) ?: return null
        val receipt = allocation.text("receipt_ref")?.takeIf(String::isNotBlank) ?: return null
        val invoice = allocation.text("invoice_ref")?.takeIf(String::isNotBlank) ?: return null
        val section = allocation.text("tds_section_code")?.takeIf(String::isNotBlank) ?: return null
        val status = allocation.text("reconciliation_status")?.takeIf(String::isNotBlank) ?: return null
        val base = allocation.paise("tds_base_paise") ?: return null
        val deducted = allocation.paise("tds_deducted_paise") ?: return null
        val matched = allocation.paise("matched_paise") ?: return null
        ReportRow(
            title = ReportValue.Date(date),
            metadata = listOf(textValue("$invoice · $section")),
            fields = listOf(
                ReportField(R.string.report_tds_receipt_reference, textValue(receipt)),
                ReportField(R.string.report_tds_base, ReportValue.ofPaise(base)),
                ReportField(R.string.report_tds_deducted, ReportValue.ofPaise(deducted)),
                ReportField(R.string.report_tds_matched, ReportValue.ofPaise(matched)),
                ReportField(R.string.report_tds_reconciliation_status, textValue(displayName(status))),
            ),
        )
    }
    return BookReportPresentation(
        kind = kind,
        period = payload.periodRange(),
        notice = R.string.report_tds_receivable_more_notice.takeIf { hasMore },
        metrics = emptyList(),
        sections = listOf(ReportSection(R.string.report_tds_receivable, rows)),
        validationIssues = emptyList(),
        isEmpty = rows.isEmpty(),
        hasMore = hasMore,
    )
}

private fun tdsPayable(kind: BookReportKind, payload: Map<String, Any?>): BookReportPresentation? {
    val deductions = payload.rows("deductions") ?: return null
    val hasMore = payload.bool("has_more") ?: return null
    val limit = integralLong(payload["limit"]) ?: return null
    val offset = integralLong(payload["offset"]) ?: return null
    if (limit !in 1L..500L || offset < 0L) return null
    val rows = deductions.map { deduction ->
        val date = deduction.text("payment_date")?.takeIf(String::isNotBlank) ?: return null
        val partyName = deduction.text("party_name")?.takeIf(String::isNotBlank) ?: return null
        val clientRef = deduction.text("client_ref")?.takeIf(String::isNotBlank) ?: return null
        val section = deduction.text("section_code")?.takeIf(String::isNotBlank) ?: return null
        val gross = deduction.paise("gross_paise") ?: return null
        val withheld = deduction.paise("tds_paise") ?: return null
        val net = deduction.paise("net_paise") ?: return null
        ReportRow(
            title = ReportValue.Date(date),
            metadata = listOf(textValue(section)),
            fields = listOf(
                ReportField(R.string.report_tds_payable_party, textValue(partyName)),
                ReportField(R.string.report_tds_payable_payment_reference, textValue(VoucherReferenceDisplayPolicy.reference(clientRef).orEmpty())),
                ReportField(R.string.report_tds_payable_gross, ReportValue.ofPaise(gross)),
                ReportField(R.string.report_tds_payable_withheld, ReportValue.ofPaise(withheld)),
                ReportField(R.string.report_tds_payable_net, ReportValue.ofPaise(net)),
            ),
        )
    }
    return BookReportPresentation(
        kind = kind,
        period = payload.periodRange(),
        notice = R.string.report_tds_payable_more_notice.takeIf { hasMore },
        metrics = emptyList(),
        sections = listOf(ReportSection(R.string.report_tds_payable, rows)),
        validationIssues = emptyList(),
        isEmpty = rows.isEmpty(),
        hasMore = hasMore,
    )
}

private fun tcsReceivable(kind: BookReportKind, payload: Map<String, Any?>): BookReportPresentation? {
    val collections = payload.rows("collections") ?: return null
    val hasMore = payload.bool("has_more") ?: return null
    val limit = integralLong(payload["limit"]) ?: return null
    val offset = integralLong(payload["offset"]) ?: return null
    if (limit !in 1L..500L || offset < 0L) return null
    val rows = collections.map { collection ->
        val date = collection.text("invoice_date")?.takeIf(String::isNotBlank) ?: return null
        val partyName = collection.text("party_name")?.takeIf(String::isNotBlank) ?: return null
        val saleRef = collection.text("sale_ref")?.takeIf(String::isNotBlank) ?: return null
        val section = collection.text("section_code")?.takeIf(String::isNotBlank) ?: return null
        val financialYear = collection.text("financial_year")?.takeIf(String::isNotBlank) ?: return null
        val gross = collection.paise("gross_paise") ?: return null
        val collected = collection.paise("tcs_paise") ?: return null
        ReportRow(
            title = ReportValue.Date(date),
            metadata = listOf(textValue("$section · $financialYear")),
            fields = listOf(
                ReportField(R.string.report_tcs_receivable_party, textValue(partyName)),
                ReportField(R.string.report_tcs_receivable_sale_reference, textValue(saleRef)),
                ReportField(R.string.report_tcs_receivable_gross, ReportValue.ofPaise(gross)),
                ReportField(R.string.report_tcs_receivable_collected, ReportValue.ofPaise(collected)),
            ),
        )
    }
    return BookReportPresentation(
        kind = kind,
        period = payload.periodRange(),
        notice = R.string.report_tcs_receivable_more_notice.takeIf { hasMore },
        metrics = emptyList(),
        sections = listOf(ReportSection(R.string.report_tcs_receivable, rows)),
        validationIssues = emptyList(),
        isEmpty = rows.isEmpty(),
        hasMore = hasMore,
    )
}

private fun loanSummary(kind: BookReportKind, payload: Map<String, Any?>): BookReportPresentation? {
    val loans = payload.rows("loans") ?: return null
    val totalOutstanding = payload.paise("total_outstanding_paise") ?: return null
    val rows = loans.map { loan ->
        val lenderName = loan.text("lender_name")?.let(::displayName)?.takeIf(String::isNotBlank) ?: return null
        val principal = loan.paise("principal_paise") ?: return null
        val outstanding = loan.paise("outstanding_principal_paise") ?: return null
        val tenureMonths = loan.text("tenure_months")?.toIntOrNull()?.takeIf { it >= 0 } ?: return null
        val active = loan.bool("is_active") ?: return null
        ReportRow(
            title = textValue(lenderName),
            metadata = listOf(ReportValue.Label(if (active) R.string.report_active else R.string.report_inactive)),
            fields = listOf(
                ReportField(R.string.report_loan_principal, ReportValue.ofPaise(principal)),
                ReportField(R.string.report_outstanding_principal, ReportValue.ofPaise(outstanding)),
                ReportField(R.string.report_loan_tenure_months, ReportValue.Text(tenureMonths.toString())),
            ),
        )
    }
    return BookReportPresentation(
        kind = kind,
        period = null,
        notice = null,
        metrics = listOf(metric(R.string.report_active_outstanding_principal, ReportValue.ofPaise(totalOutstanding))),
        sections = listOf(ReportSection(R.string.report_loan_accounts, rows)),
        validationIssues = emptyList(),
        isEmpty = loans.isEmpty(),
    )
}

private fun fixedAssetRegister(kind: BookReportKind, payload: Map<String, Any?>): BookReportPresentation? {
    val assets = payload.rows("assets") ?: return null
    val totalCost = payload.paise("total_cost_paise") ?: return null
    val totalNetBookValue = payload.paise("total_net_book_value_paise") ?: return null
    val rows = assets.map { asset ->
        val assetName = asset.text("asset_name")?.let(::displayName)?.takeIf(String::isNotBlank) ?: return null
        val cost = asset.paise("cost_paise") ?: return null
        val depreciation = asset.paise("accumulated_depreciation_paise") ?: return null
        val netBookValue = asset.paise("net_book_value_paise") ?: return null
        val active = asset.bool("is_active") ?: return null
        ReportRow(
            title = textValue(assetName),
            metadata = listOfNotNull(
                asset.text("category")?.let { textValue(displayName(it)) },
                dateValue(asset.text("purchased_on")),
                ReportValue.Label(if (active) R.string.report_active else R.string.report_inactive),
            ),
            fields = listOf(
                ReportField(R.string.report_cost, ReportValue.ofPaise(cost)),
                ReportField(R.string.report_accumulated_depreciation, ReportValue.ofPaise(depreciation)),
                ReportField(R.string.report_net_book_value, ReportValue.ofPaise(netBookValue)),
            ),
        )
    }
    return BookReportPresentation(
        kind = kind,
        period = null,
        notice = null,
        metrics = listOf(
            metric(R.string.report_total_cost, ReportValue.ofPaise(totalCost)),
            metric(R.string.report_net_book_value, ReportValue.ofPaise(totalNetBookValue)),
        ),
        sections = listOf(ReportSection(R.string.report_fixed_assets, rows)),
        validationIssues = emptyList(),
        isEmpty = assets.isEmpty(),
    )
}

private fun balanceSheet(kind: BookReportKind, payload: Map<String, Any?>): BookReportPresentation? {
    val asOf = payload.text("as_of") ?: payload.obj("period")?.text("to") ?: return null
    if (!ReportPeriod.AsOf(asOf).isValid()) return null
    val balanced = payload.bool("balanced") ?: return null
    val assets = payload.obj("assets")?.rows("accounts") ?: return null
    val liabilities = payload.obj("liabilities")?.rows("accounts") ?: return null
    val equity = payload.obj("equity")?.rows("accounts") ?: return null
    val earnings = payload.paise("earnings_to_date_paise") ?: 0L

    fun accountRows(accounts: List<Map<String, Any?>>): List<ReportRow>? {
        val rows = mutableListOf<ReportRow>()
        for (account in accounts) {
            val closing = account.paise("closing_paise") ?: return null
            rows += ReportRow(
                title = textValue(account.text("name")?.let(::displayName) ?: account.text("code").orEmpty()),
                metadata = listOfNotNull(account.text("code")?.let(ReportValue::Text)),
                fields = listOf(ReportField(R.string.report_amount, ReportValue.ofPaise(closing))),
            )
        }
        return rows
    }

    val sections = listOf(
        ReportSection(R.string.report_assets, accountRows(assets) ?: return null),
        ReportSection(R.string.report_liabilities, accountRows(liabilities) ?: return null),
        ReportSection(R.string.report_equity, accountRows(equity) ?: return null),
    )
    val totals = payload.obj("totals")
    return BookReportPresentation(
        kind = kind,
        period = ReportPeriod.AsOf(asOf),
        notice = if (balanced) R.string.report_balanced else R.string.report_out_of_balance,
        metrics = listOfNotNull(
            totals?.paise("assets_paise")?.let { metric(R.string.report_total_assets, ReportValue.ofPaise(it)) },
            totals?.paise("liabilities_and_equity_paise")?.let {
                metric(R.string.report_total_liabilities_equity, ReportValue.ofPaise(it))
            },
            metric(R.string.report_earnings_to_date, ReportValue.ofPaise(earnings)),
        ),
        sections = sections,
        validationIssues = emptyList(),
        isEmpty = assets.isEmpty() && liabilities.isEmpty() && equity.isEmpty() && earnings == 0L,
    )
}

private fun salesRegister(kind: BookReportKind, payload: Map<String, Any?>): BookReportPresentation? {
    val documents = payload.rows("documents") ?: return null
    val totals = payload.obj("totals")
    val rows = documents.map { document ->
        val total = document.paise("total_paise") ?: return null
        val isCreditNote = document.text("document_type") == "credit_note"
        ReportRow(
            title = textValue(document.text("document_no") ?: document.text("invoice_no").orEmpty()),
            metadata = listOfNotNull(
                dateValue(document.text("document_date") ?: document.text("sold_at")),
                ReportValue.Label(
                    if (isCreditNote) R.string.report_credit_note else R.string.report_invoice,
                ),
                statusValue(document.text("status") ?: document.text("payment_status")),
            ),
            fields = listOf(ReportField(R.string.report_total, ReportValue.ofPaise(total))),
        )
    }
    return BookReportPresentation(
        kind = kind,
        period = payload.periodRange(),
        notice = null,
        metrics = listOfNotNull(
            totals?.paise("total_paise")?.let { metric(R.string.report_total_sales, ReportValue.ofPaise(it)) },
            totals?.paise("taxable_paise")?.let { metric(R.string.report_taxable_value, ReportValue.ofPaise(it)) },
        ),
        sections = listOf(ReportSection(R.string.report_documents, rows)),
        validationIssues = emptyList(),
        isEmpty = documents.isEmpty(),
    )
}

private fun billWiseProfit(kind: BookReportKind, payload: Map<String, Any?>): BookReportPresentation? {
    val documents = payload.rows("documents") ?: return null
    val totals = payload.obj("totals") ?: return null
    val grossProfit = totals.paise("gross_profit_paise") ?: return null
    val includedCount = totals.paise("included_document_count")?.takeIf { it >= 0 } ?: return null
    val unavailableCount = totals.paise("unavailable_document_count")?.takeIf { it >= 0 } ?: return null
    if (includedCount != documents.count { (it.paise("goods_line_count") ?: -1L) > 0 }.toLong() ||
        unavailableCount != documents.size.toLong() - includedCount
    ) return null
    val rows = documents.map { document ->
        val documentType = document.text("document_type") ?: return null
        if (documentType != "sale" && documentType != "credit_note") return null
        val goodsLineCount = document.paise("goods_line_count")?.takeIf { it >= 0 } ?: return null
        val profitValue = if (goodsLineCount > 0) {
            document.paise("goods_taxable_paise") ?: return null
            document.paise("cogs_paise") ?: return null
            val profit = document.paise("gross_profit_paise") ?: return null
            ReportValue.ofPaise(profit)
        } else {
            if (document["gross_profit_paise"] != null || document["goods_taxable_paise"] != null || document["cogs_paise"] != null) return null
            ReportValue.Label(R.string.report_profit_unavailable)
        }
        ReportRow(
            title = textValue(document.text("document_no") ?: document.text("document_ref") ?: return null),
            metadata = listOfNotNull(
                document.text("document_date")?.let(::dateValue),
                ReportValue.Label(if (documentType == "credit_note") R.string.report_credit_note else R.string.report_invoice),
                document.text("party_name")?.let { textValue(masterRecordName(it)) },
            ),
            fields = listOf(
                ReportField(
                    R.string.report_taxable_value,
                    document.paise("goods_taxable_paise")?.let(ReportValue::ofPaise)
                        ?: ReportValue.Label(R.string.report_profit_unavailable),
                ),
                ReportField(
                    R.string.report_cost_of_goods_sold,
                    document.paise("cogs_paise")?.let(ReportValue::ofPaise)
                        ?: ReportValue.Label(R.string.report_profit_unavailable),
                ),
                ReportField(R.string.report_gross_profit, profitValue),
            ),
        )
    }
    return BookReportPresentation(
        kind = kind,
        period = payload.periodRange(),
        notice = R.string.report_bill_wise_profit_notice,
        metrics = listOf(
            metric(R.string.report_gross_profit, ReportValue.ofPaise(grossProfit)),
            ReportField(R.string.report_profit_documents, ReportValue.Text(includedCount.toString())),
            ReportField(R.string.report_profit_unavailable_documents, ReportValue.Text(unavailableCount.toString())),
        ),
        sections = listOf(ReportSection(R.string.report_documents, rows)),
        validationIssues = emptyList(),
        isEmpty = documents.isEmpty(),
    )
}

private fun purchaseRegister(kind: BookReportKind, payload: Map<String, Any?>): BookReportPresentation? {
    val purchases = payload.rows("purchases") ?: return null
    val totals = payload.obj("totals")
    val rows = purchases.map { purchase ->
        val total = purchase.paise("total_paise") ?: return null
        ReportRow(
            title = textValue(purchase.text("supplier_inv_no").orEmpty()),
            metadata = listOfNotNull(
                dateValue(purchase.text("invoice_date")) ?: ReportValue.Text(""),
                textValue(masterRecordName(purchase.text("supplier_name").orEmpty())),
                statusValue(purchase.text("status") ?: purchase.text("payment_status")),
            ),
            fields = listOf(ReportField(R.string.report_total, ReportValue.ofPaise(total))),
        )
    }
    return BookReportPresentation(
        kind = kind,
        period = payload.periodRange(),
        notice = null,
        metrics = listOfNotNull(
            totals?.paise("total_paise")?.let { metric(R.string.report_total_purchases, ReportValue.ofPaise(it)) },
            totals?.paise("taxable_paise")?.let { metric(R.string.report_taxable_value, ReportValue.ofPaise(it)) },
        ),
        sections = listOf(ReportSection(R.string.report_documents, rows)),
        validationIssues = emptyList(),
        isEmpty = purchases.isEmpty(),
    )
}

private fun orderTransactions(kind: BookReportKind, payload: Map<String, Any?>): BookReportPresentation? {
    val orders = payload.rows("orders") ?: return null
    val rows = orders.map { order ->
        val subtotal = order.paise("subtotal_paise") ?: return null
        ReportRow(
            title = textValue(VoucherReferenceDisplayPolicy.reference(order.text("client_ref") ?: order.text("id")).orEmpty()),
            metadata = listOfNotNull(
                dateValue(order.text("order_date")),
                textValue(masterRecordName(order.text("party_name").orEmpty())),
                textValue(order.text("order_type").orEmpty()),
                statusValue(order.text("status")),
            ),
            fields = listOf(ReportField(R.string.report_order_subtotal_pretax, ReportValue.ofPaise(subtotal))),
        )
    }
    return BookReportPresentation(
        kind = kind,
        period = payload.periodRange(),
        notice = R.string.report_order_non_posting_notice,
        metrics = emptyList(),
        sections = listOf(ReportSection(R.string.report_order_transactions, rows)),
        validationIssues = emptyList(),
        isEmpty = orders.isEmpty(),
        hasMore = payload.bool("has_more") == true,
    )
}

private fun orderItems(kind: BookReportKind, payload: Map<String, Any?>): BookReportPresentation? {
    val items = payload.rows("items") ?: return null
    val rows = items.map { item ->
        val subtotal = item.paise("line_subtotal_paise") ?: return null
        val price = item.paise("unit_price_paise") ?: return null
        val quantity = item.quantity("quantity") ?: return null
        ReportRow(
            title = textValue(masterRecordName(item.text("product_name").orEmpty())),
            metadata = listOfNotNull(
                dateValue(item.text("order_date")),
                textValue(masterRecordName(item.text("party_name").orEmpty())),
                textValue(item.text("order_ref") ?: item.text("order_id").orEmpty()),
                statusValue(item.text("status")),
            ),
            fields = listOf(
                ReportField(R.string.report_order_quantity, ReportValue.Text("$quantity ${item.text("unit").orEmpty()}".trim())),
                ReportField(R.string.report_order_unit_price, ReportValue.ofPaise(price)),
                ReportField(R.string.report_order_subtotal_pretax, ReportValue.ofPaise(subtotal)),
            ),
        )
    }
    return BookReportPresentation(
        kind = kind,
        period = payload.periodRange(),
        notice = R.string.report_order_non_posting_notice,
        metrics = emptyList(),
        sections = listOf(ReportSection(R.string.report_order_items, rows)),
        validationIssues = emptyList(),
        isEmpty = items.isEmpty(),
        hasMore = payload.bool("has_more") == true,
    )
}

private fun partyTradeSummary(kind: BookReportKind, payload: Map<String, Any?>): BookReportPresentation? {
    val sales = payload.obj("sales") ?: return null
    val purchases = payload.obj("purchases") ?: return null
    val salesRows = sales.rows("parties") ?: return null
    val purchaseRows = purchases.rows("parties") ?: return null
    val salesGroups = sales.rows("groups") ?: return null
    val purchaseGroups = purchases.rows("groups") ?: return null

    fun rows(
        source: List<Map<String, Any?>>,
        unlinkedLabel: Int,
        grossLabel: Int,
        returnsLabel: Int,
        netLabel: Int,
    ): List<ReportRow>? = source.map { row ->
        val gross = row.paise("gross_paise") ?: return null
        val returns = row.paise("returns_paise") ?: return null
        val net = row.paise("net_paise") ?: return null
        val linkedName = row.text("party_name")
        ReportRow(
            title = linkedName?.let { textValue(masterRecordName(it)) } ?: ReportValue.Label(unlinkedLabel),
            fields = listOf(
                ReportField(grossLabel, ReportValue.ofPaise(gross)),
                ReportField(returnsLabel, ReportValue.ofPaise(returns)),
                ReportField(netLabel, ReportValue.ofPaise(net)),
            ),
        )
    }

    val salesPresented = rows(
        salesRows,
        R.string.report_unlinked_sales,
        R.string.report_sales_invoice_total,
        R.string.report_credit_note_total,
        R.string.report_net_sales_invoice_total,
    ) ?: return null
    val purchasesPresented = rows(
        purchaseRows,
        R.string.report_unlinked_purchases,
        R.string.report_purchase_invoice_total,
        R.string.report_debit_note_total,
        R.string.report_net_purchase_invoice_total,
    ) ?: return null
    fun groupRows(source: List<Map<String, Any?>>, grossLabel: Int, returnsLabel: Int, netLabel: Int): List<ReportRow>? = source.map { row ->
        val gross = row.paise("gross_paise") ?: return null
        val returns = row.paise("returns_paise") ?: return null
        val net = row.paise("net_paise") ?: return null
        ReportRow(title = row.text("party_group_name")?.let { textValue(displayName(it)) } ?: ReportValue.Label(R.string.report_no_party_group),
            fields = listOf(ReportField(grossLabel, ReportValue.ofPaise(gross)), ReportField(returnsLabel, ReportValue.ofPaise(returns)), ReportField(netLabel, ReportValue.ofPaise(net))))
    }
    val salesGroupRows = groupRows(salesGroups, R.string.report_sales_invoice_total, R.string.report_credit_note_total, R.string.report_net_sales_invoice_total) ?: return null
    val purchaseGroupRows = groupRows(purchaseGroups, R.string.report_purchase_invoice_total, R.string.report_debit_note_total, R.string.report_net_purchase_invoice_total) ?: return null
    val salesTotals = sales.obj("totals") ?: return null
    val purchaseTotals = purchases.obj("totals") ?: return null

    return BookReportPresentation(
        kind = kind,
        period = payload.periodRange(),
        notice = R.string.report_party_trade_basis,
        metrics = listOfNotNull(
            salesTotals.paise("net_paise")?.let { metric(R.string.report_net_sales_invoice_total, ReportValue.ofPaise(it)) },
            purchaseTotals.paise("net_paise")?.let { metric(R.string.report_net_purchase_invoice_total, ReportValue.ofPaise(it)) },
        ),
        sections = listOf(
            ReportSection(R.string.report_sales_by_customer, salesPresented),
            ReportSection(R.string.report_purchases_by_supplier, purchasesPresented),
            ReportSection(R.string.report_sales_by_party_group, salesGroupRows),
            ReportSection(R.string.report_purchases_by_party_group, purchaseGroupRows),
        ),
        validationIssues = emptyList(),
        isEmpty = salesRows.isEmpty() && purchaseRows.isEmpty(),
    )
}

private fun partyProfitability(kind: BookReportKind, payload: Map<String, Any?>): BookReportPresentation? {
    val sales = payload.obj("sales") ?: return null
    val purchases = payload.obj("purchases") ?: return null
    val salesRows = sales.rows("parties") ?: return null
    val purchaseRows = purchases.rows("parties") ?: return null
    val grossProfit = sales.obj("totals")?.paise("gross_profit_paise") ?: return null
    val netPurchases = purchases.obj("totals")?.paise("net_paise") ?: return null
    fun saleRows(): List<ReportRow>? = salesRows.map { row ->
        val name = row.text("party_name")?.let { textValue(masterRecordName(it)) } ?: ReportValue.Label(R.string.report_unlinked_sales)
        val revenue = row.paise("net_revenue_paise") ?: return null
        val cogs = row.paise("net_cogs_paise") ?: return null
        val margin = row.paise("gross_profit_paise") ?: return null
        ReportRow(name, fields = listOf(
            ReportField(R.string.report_party_net_revenue, ReportValue.ofPaise(revenue)),
            ReportField(R.string.report_party_net_cogs, ReportValue.ofPaise(cogs)),
            ReportField(R.string.report_party_gross_margin, ReportValue.ofPaise(margin)),
        ))
    }
    val presentedSales = saleRows() ?: return null
    val presentedPurchases = purchaseRows.map { row ->
        val name = row.text("party_name")?.let { textValue(masterRecordName(it)) } ?: ReportValue.Label(R.string.report_unlinked_purchases)
        val net = row.paise("net_paise") ?: return null
        ReportRow(name, fields = listOf(ReportField(R.string.report_net_purchase_invoice_total, ReportValue.ofPaise(net))))
    }
    return BookReportPresentation(
        kind = kind, period = payload.periodRange(), notice = R.string.report_party_profitability_basis,
        metrics = listOf(metric(R.string.report_party_gross_margin, ReportValue.ofPaise(grossProfit)), metric(R.string.report_net_purchase_invoice_total, ReportValue.ofPaise(netPurchases))),
        sections = listOf(ReportSection(R.string.report_party_customer_gross_margin, presentedSales), ReportSection(R.string.report_party_supplier_volume, presentedPurchases)),
        validationIssues = emptyList(), isEmpty = salesRows.isEmpty() && purchaseRows.isEmpty(),
    )
}
private fun validationIssues(payload: Map<String, Any?>): Pair<Boolean, List<ReportValidationIssue>> {
    val validation = payload.obj("validation") ?: return true to emptyList()
    val ok = validation.bool("ok") != false
    val issues = validation.rows("errors").orEmpty().map { error ->
        ReportValidationIssue(
            message = error.text("message") ?: "",
            references = (error["client_refs"] as? List<*>)?.mapNotNull { VoucherReferenceDisplayPolicy.reference(it?.toString()) }.orEmpty(),
        )
    }
    return ok to issues
}

private fun gstr1(kind: BookReportKind, payload: Map<String, Any?>): BookReportPresentation? {
    val month = payload.filingMonth() ?: return null
    val (ok, issues) = validationIssues(payload)
    val data = payload.obj("data")

    val cdnrRows = data?.rows("cdnr").orEmpty().flatMap { buyer ->
        val gstin = buyer.text("ctin") ?: return null
        (buyer.rows("nt") ?: return null).map { note ->
            val noteNumber = note.text("nt_num") ?: return null
            val noteDate = gstrDate(note.text("nt_dt")) ?: return null
            val invoiceNumber = note.text("inum") ?: return null
            val invoiceDate = gstrDate(note.text("idt")) ?: return null
            val total = note.gstRupees("val") ?: return null
            val items = note.rows("itms") ?: return null
            val details = items.map { item ->
                val detail = item.obj("itm_det") ?: return null
                val rate = detail.text("rt")?.toBigDecimalOrNull()?.takeIf { it.scale() <= 2 }
                    ?.stripTrailingZeros()?.toPlainString() ?: return null
                ReportRow(
                    title = textValue("$rate%"),
                    fields = listOf(
                        ReportField(R.string.report_taxable_value, detail.gstRupees("txval") ?: return null),
                        ReportField(R.string.report_igst, detail.gstRupees("iamt") ?: return null),
                        ReportField(R.string.report_cgst, detail.gstRupees("camt") ?: return null),
                        ReportField(R.string.report_sgst, detail.gstRupees("samt") ?: return null),
                        ReportField(R.string.report_cess, detail.gstRupees("csamt") ?: return null),
                    ),
                )
            }
            ReportRow(
                title = textValue(noteNumber),
                metadata = listOf(ReportValue.Text(gstin), ReportValue.Date(noteDate)),
                details = details,
                fields = listOf(
                    ReportField(R.string.report_original_invoice, textValue(invoiceNumber)),
                    ReportField(R.string.report_original_invoice_date, ReportValue.Date(invoiceDate)),
                    ReportField(R.string.report_credit_note_total, total),
                ),
            )
        }
    }

    fun section(title: Int, key: String, fields: (Map<String, Any?>) -> List<ReportField>): ReportSection? {
        val rows = data?.rows(key).orEmpty()
        if (rows.isEmpty()) return null
        return ReportSection(title, rows.map { row ->
            ReportRow(
                title = textValue(
                    row.text("ctin") ?: row.text("pos") ?: row.text("hsn_sc") ?: row.text("nt_num").orEmpty(),
                ),
                fields = fields(row),
            )
        })
    }

    val sections = listOfNotNull(
        section(R.string.report_gstr_b2b, "b2b") { row ->
            listOf(ReportField(R.string.report_taxable_value, rupeeOrZero(row.rupees("txval"))))
        },
        section(R.string.report_gstr_retail_supplies, "b2cs") { row ->
            listOf(ReportField(R.string.report_taxable_value, rupeeOrZero(row.rupees("txval"))))
        },
        section(R.string.report_gstr_hsn, "hsn_b2c") { row ->
            listOf(ReportField(R.string.report_taxable_value, rupeeOrZero(row.rupees("txval"))))
        },
        ReportSection(R.string.report_gstr_cdnr, cdnrRows).takeIf { cdnrRows.isNotEmpty() },
        section(R.string.report_gstr_doc_issue, "doc_issue") { row ->
            listOf(ReportField(R.string.report_total, rupeeOrZero(row.rupees("ttl"))))
        },
    )
    return BookReportPresentation(
        kind = kind,
        period = month,
        notice = if (ok) null else R.string.report_gstr_validation_failed,
        metrics = listOfNotNull(
            payload.text("gstin")?.let { ReportField(R.string.report_gstin, ReportValue.Text(it)) },
        ),
        sections = sections,
        validationIssues = issues,
        isEmpty = sections.isEmpty() && issues.isEmpty(),
    )
}

private fun gstrDate(raw: String?): String? {
    val value = raw?.takeIf { Regex("^[0-9]{2}-[0-9]{2}-[0-9]{4}$").matches(it) } ?: return null
    val format = SimpleDateFormat("dd-MM-yyyy", Locale.US).apply {
        isLenient = false
        timeZone = TimeZone.getTimeZone("UTC")
    }
    val parsed = runCatching { format.parse(value) }.getOrNull() ?: return null
    return SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }.format(parsed)
}

private fun salesHsnSummary(
    kind: BookReportKind,
    payload: Map<String, Any?>,
): BookReportPresentation? {
    val month = payload.filingMonth() ?: return null
    val (ok, issues) = validationIssues(payload)
    val hsnRows = payload.obj("data")?.rows("hsn_b2c") ?: return null
    val rows = hsnRows.map { row ->
        val code = row.text("hsn_sc") ?: return null
        val quantity = row.quantity("qty") ?: return null
        val unit = row.text("uqc") ?: return null
        val rate = row.text("rt")?.toBigDecimalOrNull()?.stripTrailingZeros()?.toPlainString() ?: return null
        val taxable = row.gstRupees("txval") ?: return null
        val igst = row.gstRupees("iamt") ?: return null
        val cgst = row.gstRupees("camt") ?: return null
        val sgst = row.gstRupees("samt") ?: return null
        val cess = row.gstRupees("csamt") ?: return null
        val fields = listOfNotNull(
            ReportField(R.string.report_quantity, ReportValue.Text(quantity)),
            ReportField(R.string.report_unit, ReportValue.Text(unit)),
            ReportField(R.string.report_gst_rate, ReportValue.Text("$rate%")),
            ReportField(R.string.report_taxable_value, taxable),
            ReportField(R.string.report_igst, igst),
            ReportField(R.string.report_cgst, cgst),
            ReportField(R.string.report_sgst, sgst),
            ReportField(R.string.report_cess, cess),
        )
        ReportRow(
            title = textValue(code),
            metadata = listOfNotNull(row.text("desc")?.let { textValue(it) }),
            fields = fields,
        )
    }
    return BookReportPresentation(
        kind = kind,
        period = month,
        notice = if (ok) null else R.string.report_gstr_validation_failed,
        metrics = listOfNotNull(
            payload.text("gstin")?.let { ReportField(R.string.report_gstin, ReportValue.Text(it)) },
        ),
        sections = if (rows.isEmpty()) emptyList() else listOf(
            ReportSection(R.string.report_sales_hsn_summary, rows),
        ),
        validationIssues = issues,
        isEmpty = rows.isEmpty() && issues.isEmpty(),
    )
}

private fun gstRateSummary(
    kind: BookReportKind,
    payload: Map<String, Any?>,
): BookReportPresentation? {
    if (payload.text("scope") != "sales_and_tax_adjusted_credit_notes") return null
    val rates = payload.rows("rates") ?: return null
    val totals = payload.obj("totals") ?: return null
    val taxableTotal = totals.paise("taxable_paise") ?: return null
    val taxTotal = totals.paise("total_tax_paise") ?: return null
    val rows = rates.map { row ->
        val rateBps = row.paise("rate_bps")?.takeIf { it >= 0 } ?: return null
        val taxable = row.paise("taxable_paise") ?: return null
        val cgst = row.paise("cgst_paise") ?: return null
        val sgst = row.paise("sgst_paise") ?: return null
        val igst = row.paise("igst_paise") ?: return null
        val totalTax = row.paise("total_tax_paise") ?: return null
        val saleCount = row.paise("sale_count")?.takeIf { it >= 0 } ?: return null
        val creditNoteCount = row.paise("credit_note_count")?.takeIf { it >= 0 } ?: return null
        val rate = BigDecimal.valueOf(rateBps, 2).stripTrailingZeros().toPlainString()
        ReportRow(
            title = textValue("$rate%"),
            fields = listOf(
                ReportField(R.string.report_taxable_value, ReportValue.ofPaise(taxable)),
                ReportField(R.string.report_cgst, ReportValue.ofPaise(cgst)),
                ReportField(R.string.report_sgst, ReportValue.ofPaise(sgst)),
                ReportField(R.string.report_igst, ReportValue.ofPaise(igst)),
                ReportField(R.string.report_total_tax, ReportValue.ofPaise(totalTax)),
                ReportField(R.string.report_sale_documents, ReportValue.Text(saleCount.toString())),
                ReportField(R.string.report_credit_notes, ReportValue.Text(creditNoteCount.toString())),
            ),
        )
    }
    return BookReportPresentation(
        kind = kind,
        period = payload.periodRange(),
        notice = R.string.report_gst_rate_summary_notice,
        metrics = listOf(
            metric(R.string.report_taxable_value, ReportValue.ofPaise(taxableTotal)),
            metric(R.string.report_total_tax, ReportValue.ofPaise(taxTotal)),
        ),
        sections = if (rows.isEmpty()) emptyList() else listOf(
            ReportSection(R.string.report_gst_rate_summary, rows),
        ),
        validationIssues = emptyList(),
        isEmpty = rows.isEmpty(),
    )
}

private fun gstTransactions(
    kind: BookReportKind,
    payload: Map<String, Any?>,
): BookReportPresentation? {
    val transactions = payload.rows("transactions") ?: return null
    val hasMore = payload.bool("has_more") ?: return null
    val limit = integralLong(payload["limit"]) ?: return null
    val offset = integralLong(payload["offset"]) ?: return null
    if (limit !in 1L..500L || offset < 0L) return null
    val rows = transactions.map { transaction ->
        val documentType = transaction.text("document_type") ?: return null
        val typeLabel = when (documentType) {
            "sale" -> R.string.report_invoice
            "purchase" -> R.string.report_purchase_invoice
            "credit_note" -> R.string.report_credit_note
            "debit_note" -> R.string.report_debit_note
            else -> return null
        }
        val documentDate = transaction.text("document_date")?.takeIf(String::isNotBlank) ?: return null
        val documentNumber = transaction.text("document_no")?.takeIf(String::isNotBlank)
            ?: transaction.text("document_ref")?.takeIf(String::isNotBlank)
            ?: return null
        val counterparty = transaction.text("counterparty_name")?.takeIf(String::isNotBlank)
        val signedCreditNote = documentType == "credit_note"
        val validAmount: (Long) -> Boolean = { signedCreditNote || it >= 0L }
        val taxable = transaction.paise("taxable_paise")?.takeIf(validAmount) ?: return null
        val cgst = transaction.paise("cgst_paise")?.takeIf(validAmount) ?: return null
        val sgst = transaction.paise("sgst_paise")?.takeIf(validAmount) ?: return null
        val igst = transaction.paise("igst_paise")?.takeIf(validAmount) ?: return null
        val total = transaction.paise("total_paise")?.takeIf(validAmount) ?: return null
        val eligibility = when (documentType) {
            "credit_note" -> {
                val adjusted = transaction.paise("tax_adjusted")?.takeIf { it in 0L..1L } ?: return null
                ReportField(
                    R.string.report_gst_tax_adjusted,
                    ReportValue.Label(if (adjusted == 1L) R.string.report_saved_yes else R.string.report_saved_no),
                )
            }
            "purchase", "debit_note" -> {
                val creditable = transaction.paise("input_tax_creditable")?.takeIf { it in 0L..1L } ?: return null
                ReportField(
                    R.string.report_input_tax_creditable,
                    ReportValue.Label(if (creditable == 1L) R.string.report_saved_yes else R.string.report_saved_no),
                )
            }
            else -> null
        }
        val fields = buildList {
            add(ReportField(
                R.string.report_counterparty,
                counterparty?.let(::textValue) ?: ReportValue.Label(R.string.report_counterparty_unlinked),
            ))
            transaction.text("counterparty_gstin")?.takeIf(String::isNotBlank)?.let {
                add(ReportField(R.string.report_gstin, textValue(it)))
            }
            transaction.text("place_of_supply")?.takeIf(String::isNotBlank)?.let {
                add(ReportField(R.string.report_place_of_supply, textValue(it)))
            }
            add(ReportField(R.string.report_taxable_value, ReportValue.ofPaise(taxable)))
            add(ReportField(R.string.report_cgst, ReportValue.ofPaise(cgst)))
            add(ReportField(R.string.report_sgst, ReportValue.ofPaise(sgst)))
            add(ReportField(R.string.report_igst, ReportValue.ofPaise(igst)))
            add(ReportField(R.string.report_total, ReportValue.ofPaise(total)))
            eligibility?.let(::add)
        }
        ReportRow(
            title = ReportValue.Date(documentDate),
            metadata = listOf(ReportValue.Label(typeLabel), textValue(documentNumber)),
            fields = fields,
        )
    }
    return BookReportPresentation(
        kind = kind,
        period = payload.periodRange(),
        notice = R.string.report_gst_transactions_notice,
        metrics = emptyList(),
        sections = if (rows.isEmpty()) emptyList() else listOf(
            ReportSection(R.string.report_gst_transactions, rows),
        ),
        validationIssues = emptyList(),
        isEmpty = rows.isEmpty(),
        hasMore = hasMore,
    )
}

private fun Map<String, Any?>.gstRupees(key: String): ReportValue.Rupees? {
    val amount = when (val value = this[key]) {
        is Int -> BigDecimal(value)
        is Long -> BigDecimal.valueOf(value)
        is Float -> value.toDouble().takeIf { it.isFinite() }?.let { BigDecimal.valueOf(it) }
        is Double -> value.takeIf { it.isFinite() }?.let { BigDecimal.valueOf(it) }
        is String -> value.toBigDecimalOrNull()
        else -> null
    } ?: return null
    if (amount.scale() > 2) return null
    return ReportValue.ofRupees(amount)
}

private fun gstr3b(kind: BookReportKind, payload: Map<String, Any?>): BookReportPresentation? {
    val month = payload.filingMonth() ?: return null
    val (ok, issues) = validationIssues(payload)
    val data = payload.obj("data")
    val outward = data?.obj("osup_det")
    val itc = data?.obj("itc_elg")?.obj("net_itc")
    val outwardValue = outward?.rupees("txval") ?: ReportValue.ofRupees(BigDecimal.ZERO)

    fun taxRows(source: Map<String, Any?>?): List<ReportRow> = listOf(
        Triple("iamt", R.string.report_igst, source?.rupees("iamt")),
        Triple("camt", R.string.report_cgst, source?.rupees("camt")),
        Triple("samt", R.string.report_sgst, source?.rupees("samt")),
        Triple("csamt", R.string.report_cess, source?.rupees("csamt")),
    ).mapNotNull { (_, label, amount) ->
        if (amount == null || amount.value.compareTo(BigDecimal.ZERO) == 0) null
        else ReportRow(
            title = ReportValue.Label(label),
            fields = listOf(ReportField(R.string.report_amount, amount)),
        )
    }

    val sections = listOfNotNull(
        outward?.takeIf { it.isNotEmpty() }?.let {
            ReportSection(
                R.string.report_gstr_outward,
                listOf(
                    ReportRow(
                        title = ReportValue.Label(R.string.report_taxable_value),
                        fields = listOf(ReportField(R.string.report_amount, outwardValue)),
                    ),
                ),
            )
        },
        itc?.takeIf { it.isNotEmpty() }?.let {
            val rows = taxRows(it)
            if (rows.isEmpty()) null else ReportSection(R.string.report_gstr_net_itc, rows)
        },
    )
    return BookReportPresentation(
        kind = kind,
        period = month,
        notice = if (ok) null else R.string.report_gstr_validation_failed,
        metrics = listOf(metric(R.string.report_gstr_taxable_turnover, outwardValue)),
        sections = sections,
        validationIssues = issues,
        isEmpty = sections.isEmpty() && issues.isEmpty(),
    )
}

private fun stockSummary(kind: BookReportKind, payload: Map<String, Any?>): BookReportPresentation? {
    val items = payload.rows("items") ?: return null
    val totals = payload.obj("totals")
    val rows = items.map { item ->
        val quantity = item.quantity("qty") ?: return null
        val value = item.paise("value_paise") ?: return null
        val low = item.bool("low_stock") == true
        val movements = if (kind == BookReportKind.STOCK_DETAIL) {
            item.rows("movements").orEmpty().map { movement ->
                val movementValue = movement.paise("value_delta_paise") ?: return null
                ReportRow(
                    title = ReportValue.Text(displayName(movement.text("event_type").orEmpty().replace('_', ' '))),
                    metadata = listOfNotNull(movement.text("occurred_at")?.let(ReportValue::Text)),
                    fields = listOf(
                        ReportField(R.string.report_movement_quantity, ReportValue.Text(movement.quantity("qty_delta") ?: return null)),
                        ReportField(R.string.report_movement_value, ReportValue.ofPaise(movementValue)),
                    ),
                )
            }
        } else emptyList()
        val fields = when (kind) {
            BookReportKind.STOCK_DETAIL -> listOf(
                ReportField(R.string.report_opening_quantity, ReportValue.Text(item.quantity("opening_qty") ?: return null)),
                ReportField(R.string.report_stock_in, ReportValue.Text(item.quantity("received_qty") ?: return null)),
                ReportField(R.string.report_stock_out, ReportValue.Text(item.quantity("sold_qty") ?: return null)),
                ReportField(R.string.report_stock_returns, ReportValue.Text(item.quantity("returned_qty") ?: return null)),
                ReportField(R.string.report_stock_written_off, ReportValue.Text(item.quantity("written_off_qty") ?: return null)),
                ReportField(R.string.report_closing_quantity, ReportValue.Text(item.quantity("qty") ?: item.quantity("closing_qty") ?: return null)),
                ReportField(R.string.report_value, ReportValue.ofPaise(value)),
            )
            BookReportKind.LOW_STOCK -> listOf(
                ReportField(R.string.report_quantity, ReportValue.Text(quantity)),
                ReportField(R.string.report_minimum_stock_qty, ReportValue.Text(item.text("minimum_stock_qty").orEmpty())),
                ReportField(R.string.report_value, ReportValue.ofPaise(value)),
            )
            else -> listOfNotNull(
                item.text("category")?.let { ReportField(R.string.report_item_category, ReportValue.Text(displayName(it))) },
                item.paise("price")?.let { ReportField(R.string.report_sale_price, ReportValue.ofPaise(it)) },
                item.paise("purchase_price_paise")?.let { ReportField(R.string.report_purchase_price, ReportValue.ofPaise(it)) },
                ReportField(R.string.report_quantity, ReportValue.Text(quantity)),
                ReportField(R.string.report_value, ReportValue.ofPaise(value)),
            )
        }
        ReportRow(
            title = textValue(masterRecordName(item.text("name") ?: item.text("item_name").orEmpty())),
            metadata = listOfNotNull(
                item.text("code")?.let(ReportValue::Text),
                if (low) ReportValue.Status(R.string.report_low_stock, StatusTone.WARNING) else null,
            ),
            details = movements,
            fields = fields,
        )
    }
    val displayedRows = if (kind == BookReportKind.STOCK_SUMMARY) {
        val totalQuantity = totals?.quantity("qty") ?: return null
        val totalValue = totals?.paise("value_paise") ?: return null
        rows + ReportRow(
            title = ReportValue.Label(R.string.report_total),
            fields = listOf(
                ReportField(R.string.report_quantity, ReportValue.Text(totalQuantity)),
                ReportField(R.string.report_value, ReportValue.ofPaise(totalValue)),
            ),
        )
    } else rows
    return BookReportPresentation(
        kind = kind,
        period = payload.periodRange(),
        notice = null,
        metrics = if (kind == BookReportKind.STOCK_SUMMARY) emptyList() else listOfNotNull(
            totals?.paise("value_paise")?.let { metric(R.string.report_stock_value, ReportValue.ofPaise(it)) },
            if (kind == BookReportKind.STOCK_DETAIL) (totals?.quantity("qty") ?: totals?.quantity("closing_qty"))?.let {
                ReportField(R.string.report_closing_quantity, ReportValue.Text(it))
            } else null,
        ),
        sections = listOf(ReportSection(R.string.report_stock_items, displayedRows)),
        validationIssues = emptyList(),
        isEmpty = items.isEmpty(),
    )
}

private fun rupeeOrZero(value: ReportValue.Rupees?): ReportValue =
    value ?: ReportValue.ofRupees(BigDecimal.ZERO)
