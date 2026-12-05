package com.example.pos.ui.shell

import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import androidx.core.content.ContextCompat
import androidx.annotation.ColorRes
import androidx.lifecycle.lifecycleScope
import androidx.room.withTransaction
import com.example.pos.R
import com.example.pos.data.PosDb
import com.example.pos.databinding.FragmentPageBinding
import com.example.pos.net.PosApi
import com.example.pos.ui.IndianNumberPolicy
import com.example.pos.ui.displayName
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.chip.Chip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Read-only company dashboard; all financial amounts come from Worker reports. */
class DashboardFragment : BindingFragment<FragmentPageBinding>(FragmentPageBinding::inflate) {

    private var loading = false

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        b.header.headerTitle.setText(R.string.dashboard_title)
        b.header.headerSubtitle.setText(R.string.dashboard_subtitle)
    }

    override fun onResume() {
        super.onResume()
        loadDashboard()
    }

    override fun onDestroyView() {
        loading = false
        super.onDestroyView()
    }

    private fun loadDashboard() {
        if (loading) return
        loading = true
        b.pageBody.removeAllViews()
        Sections.empty(
            b.pageBody,
            R.drawable.ic_cloud,
            getString(R.string.loading_title),
            getString(R.string.dashboard_loading),
        )
        if (!PosApi.signedIn || !PosApi.isAdmin) {
            loading = false
            b.pageBody.removeAllViews()
            Sections.empty(
                b.pageBody,
                R.drawable.ic_lock,
                getString(R.string.dashboard_login_title),
                getString(R.string.dashboard_login_body),
            )
            return
        }

        viewLifecycleOwner.lifecycleScope.launch {
            val range = monthRange()
            val previousRange = previousMonthToDateRange()
            val asOf = range.second
            val appContext = requireContext().applicationContext
            val dashboard = withContext(Dispatchers.IO) {
                coroutineScope {
                    val trend = async { fetchObject("/reports/sales-trend?from=${range.first}&to=${range.second}") }
                    val previousTrend = async {
                        fetchObject("/reports/sales-trend?from=${previousRange.first}&to=${previousRange.second}")
                    }
                    val balance = async { fetchObject("/reports/balance-sheet?as_of=$asOf") }
                    val profit = async { fetchObject("/reports/profit-loss?from=${range.first}&to=${range.second}") }
                    val purchases = async { fetchObject("/reports/purchase-register?from=${range.first}&to=${range.second}") }
                    val expenses = async { fetchObject("/reports/expense-summary?from=${range.first}&to=${range.second}") }
                    val loans = async { fetchObject("/reports/loan-summary") }
                    val bankRegister = async { fetchObject("/reports/bank-register?from=${range.first}&to=${range.second}") }
                    val stock = async { fetchObject("/reports/stock") }
                    val lowStock = async { fetchObject("/reports/stock?filter=low_stock") }
                    val queue = runCatching {
                        val db = PosDb.get(appContext)
                        db.withTransaction { db.dao().pendingCount() to db.dao().failedCount() }
                    }.getOrNull()
                    DashboardData(
                        trend = trend.await(),
                        previousTrend = previousTrend.await(),
                        balance = balance.await(),
                        profit = profit.await(),
                        purchases = purchases.await(),
                        expenses = expenses.await(),
                        loans = loans.await(),
                        bankRegister = bankRegister.await(),
                        stock = stock.await(),
                        lowStockCount = lowStock.await()?.optJSONArray("items")?.length(),
                        pendingSales = queue?.first,
                        rejectedSales = queue?.second,
                    )
                }
            }
            loading = false
            if (!isAdded) return@launch
            render(dashboard, range, asOf)
        }
    }

    private fun fetchObject(path: String): JSONObject? =
        PosApi.fetchReport(path)?.let { runCatching { JSONObject(it) }.getOrNull() }

    private fun render(data: DashboardData, range: Pair<String, String>, asOf: String) {
        b.pageBody.removeAllViews()

        val sales = data.trend
        val salesSection = Sections.section(b.pageBody, getString(R.string.dashboard_sales_section))
        val days = sales?.optJSONArray("days") ?: JSONArray()
        val total = sales?.optLong("total_paise")
        val today = days.findDate(asOf)?.optLong("total_paise")
        val salesRange = getString(R.string.dashboard_sales_range, range.first, range.second)
        Sections.row(
            salesSection,
            R.drawable.ic_nav_sell,
            getString(R.string.dashboard_sales_total),
            salesRange,
            trailing = total?.let(::formatPaise) ?: getString(R.string.dashboard_unavailable),
        ) { shell.openBookReport(BookReportKind.SALES_REGISTER) }
        val currentSales = sales?.optLong("total_paise")
        val previousSales = data.previousTrend?.optLong("total_paise")
        val change = DashboardSalesTrendPolicy.change(currentSales, previousSales)
        salesSection.addView(Chip(requireContext()).apply {
            isCheckable = false
            isClickable = false
            isFocusable = false
            text = when {
                change == null && previousSales == 0L -> getString(R.string.dashboard_sales_no_previous_period)
                change == null -> getString(R.string.dashboard_unavailable)
                change.direction == SalesTrendChange.Direction.UP ->
                    getString(R.string.dashboard_sales_change_up, change.percentage.toPlainString())
                change.direction == SalesTrendChange.Direction.DOWN ->
                    getString(R.string.dashboard_sales_change_down, change.percentage.abs().toPlainString())
                else -> getString(R.string.dashboard_sales_change_flat, change.percentage.toPlainString())
            }
            val (background, foreground) = when (change?.direction) {
                SalesTrendChange.Direction.UP -> R.color.color_credit_indicator to R.color.color_credit
                SalesTrendChange.Direction.DOWN -> R.color.color_debit_indicator to R.color.color_debit
                else -> R.color.color_surface_container to R.color.color_text_secondary
            }
            chipBackgroundColor = ContextCompat.getColorStateList(context, background)
            setTextColor(color(foreground))
            setPadding(dp(6), 0, dp(6), 0)
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            .apply { setMargins(dp(12), dp(4), dp(12), dp(4)) })
        salesSection.addView(
            SalesTrendChartView(requireContext(), days, today),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(188)),
        )
        TextView(requireContext()).apply {
            text = getString(R.string.dashboard_today_sales) + ": " +
                (today?.let(::formatPaise) ?: getString(R.string.dashboard_unavailable))
            textSize = 13f
            typeface = ResourcesCompat.getFont(context, R.font.navi_body_demibold)
            setTextColor(color(R.color.color_text_primary))
            setPadding(dp(14), dp(6), dp(14), dp(12))
            salesSection.addView(this)
        }

        val reports = Sections.section(b.pageBody, getString(R.string.dashboard_most_used_reports))
        Sections.row(reports, R.drawable.ic_nav_sell, getString(R.string.report_sales_register), getString(R.string.report_sales_register_hint)) {
            shell.openBookReport(BookReportKind.SALES_REGISTER)
        }
        Sections.row(reports, R.drawable.ic_nav_stock, getString(R.string.report_purchase_register), getString(R.string.report_purchase_register_hint)) {
            shell.openBookReport(BookReportKind.PURCHASE_REGISTER)
        }
        Sections.row(reports, R.drawable.ic_nav_books, getString(R.string.report_balance_sheet), getString(R.string.report_balance_sheet_hint)) {
            shell.openBookReport(BookReportKind.BALANCE_SHEET)
        }
        Sections.row(reports, R.drawable.ic_nav_books, getString(R.string.report_profit_loss), getString(R.string.report_profit_loss_hint)) {
            shell.openBookReport(BookReportKind.PROFIT_LOSS)
        }
        Sections.row(
            reports,
            R.drawable.ic_nav_books,
            getString(R.string.dashboard_reports_see_all),
            getString(R.string.dashboard_reports_see_all_hint),
        ) { shell.navigateTo(ShellDestination.BOOKS) }

        val health = Sections.section(b.pageBody, getString(R.string.dashboard_finance_section))
        val itemCount = data.stock?.optJSONArray("items")?.length()
        val grid = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        val firstRow = LinearLayout(requireContext()).apply { orientation = LinearLayout.HORIZONTAL }
        val secondRow = LinearLayout(requireContext()).apply { orientation = LinearLayout.HORIZONTAL }
        val thirdRow = LinearLayout(requireContext()).apply { orientation = LinearLayout.HORIZONTAL }
        val fourthRow = LinearLayout(requireContext()).apply { orientation = LinearLayout.HORIZONTAL }
        firstRow.addView(metricCard(
            getString(R.string.dashboard_net_profit),
            data.profit?.optLong("net_profit_paise")?.let(::formatPaise) ?: unavailable(),
            onClick = { shell.openBookReport(BookReportKind.PROFIT_LOSS) },
        ), weightedParams())
        firstRow.addView(metricCard(
            getString(R.string.dashboard_stock_value),
            stockValue(data.stock)?.let(::formatPaise) ?: unavailable(),
            itemCount?.let { getString(R.string.dashboard_item_count, it) },
            onClick = { shell.openBookReport(BookReportKind.STOCK_SUMMARY) },
        ), weightedParams())
        secondRow.addView(metricCard(
            getString(R.string.dashboard_debtors),
            data.balance?.optJSONObject("assets")?.optLong("sundry_debtors_paise")?.let(::formatPaise)
                ?: unavailable(),
            getString(R.string.dashboard_as_of, asOf),
            onClick = { shell.openPartyBalanceBreakdown("customer") },
        ), weightedParams())
        secondRow.addView(metricCard(
            getString(R.string.dashboard_creditors),
            data.balance?.optJSONObject("liabilities")?.optLong("sundry_creditors_paise")?.let(::formatPaise)
                ?: unavailable(),
            getString(R.string.dashboard_as_of, asOf),
            onClick = { shell.openPartyBalanceBreakdown("supplier") },
        ), weightedParams())
        thirdRow.addView(metricCard(
            getString(R.string.dashboard_purchases),
            data.purchases?.optJSONObject("totals")?.optLong("total_paise")?.let(::formatPaise) ?: unavailable(),
            getString(R.string.dashboard_this_month),
            onClick = { shell.openBookReport(BookReportKind.PURCHASE_REGISTER) },
        ), weightedParams())
        thirdRow.addView(metricCard(
            getString(R.string.dashboard_expenses),
            data.profit?.optLong("total_other_expenses_paise")?.let(::formatPaise) ?: unavailable(),
            getString(R.string.dashboard_this_month),
            onClick = { shell.openBookReport(BookReportKind.PROFIT_LOSS) },
        ), weightedParams())
        fourthRow.addView(metricCard(
            getString(R.string.dashboard_cash_in_hand),
            data.balance?.optJSONObject("assets")?.optLong("cash_paise")?.let(::formatPaise) ?: unavailable(),
            getString(R.string.dashboard_as_of, asOf),
            onClick = { shell.openBookReport(BookReportKind.CASH_BOOK) },
        ), weightedParams())
        fourthRow.addView(metricCard(
            getString(R.string.dashboard_bank_balance),
            data.balance?.optJSONObject("assets")?.optLong("bank_paise")?.let(::formatPaise) ?: unavailable(),
            getString(R.string.dashboard_as_of, asOf),
            onClick = { shell.openBookReport(BookReportKind.CASH_BOOK) },
        ), weightedParams())
        grid.addView(firstRow)
        grid.addView(secondRow)
        grid.addView(thirdRow)
        grid.addView(fourthRow)
        health.addView(grid)
        TextView(requireContext()).apply {
            text = getString(R.string.dashboard_balance_note)
            textSize = 12f
            setTextColor(color(R.color.color_text_secondary))
            setPadding(dp(12), dp(4), dp(12), dp(12))
            health.addView(this)
        }

        val expenseSection = Sections.section(b.pageBody, getString(R.string.dashboard_expense_breakdown))
        val expensePayload = data.expenses
        if (expensePayload == null) {
            Sections.empty(
                expenseSection,
                R.drawable.ic_info,
                getString(R.string.dashboard_expenses_unavailable_title),
                getString(R.string.dashboard_expenses_unavailable_body),
            )
        } else {
            val categories = expensePayload.optJSONArray("categories")
                ?.let { rows -> (0 until rows.length()).mapNotNull { rows.optJSONObject(it) } }
                .orEmpty()
                .mapNotNull { row ->
                    val name = row.optString("name").trim()
                    if (name.isEmpty()) null else DashboardExpenseCategory(name, row.optLong("total_paise"))
                }
            val visibleCategories = DashboardExpensePolicy.visibleCategories(categories)
            if (visibleCategories.isEmpty()) {
                Sections.empty(
                    expenseSection,
                    R.drawable.ic_nav_books,
                    getString(R.string.dashboard_no_expenses_title),
                    getString(R.string.dashboard_no_expenses_body),
                )
            } else {
                visibleCategories.forEach { category ->
                    Sections.row(
                        expenseSection,
                        R.drawable.ic_nav_books,
                        displayName(category.name),
                        getString(R.string.dashboard_this_month),
                        trailing = formatPaise(category.amountPaise),
                    ) { shell.openBookReport(BookReportKind.EXPENSE_SUMMARY) }
                }
            }
        }

        val loanSection = Sections.section(b.pageBody, getString(R.string.dashboard_loan_accounts))
        val loanPayload = data.loans
        if (loanPayload == null) {
            Sections.empty(
                loanSection,
                R.drawable.ic_info,
                getString(R.string.dashboard_loans_unavailable_title),
                getString(R.string.dashboard_loans_unavailable_body),
            )
        } else {
            val loans = loanPayload.optJSONArray("loans")
                ?.let { rows -> (0 until rows.length()).mapNotNull { rows.optJSONObject(it) } }
                .orEmpty()
                .mapNotNull { row ->
                    val lender = row.optString("lender_name").trim()
                    if (lender.isEmpty() || !row.has("outstanding_principal_paise")) null
                    else DashboardLoanAccount(
                        lenderName = lender,
                        outstandingPaise = row.optLong("outstanding_principal_paise"),
                        isActive = row.optBoolean("is_active"),
                    )
                }
            val visibleLoans = DashboardLoanPolicy.visibleAccounts(loans)
            if (visibleLoans.isEmpty()) {
                Sections.empty(
                    loanSection,
                    R.drawable.ic_nav_books,
                    getString(R.string.dashboard_no_loans_title),
                    getString(R.string.dashboard_no_loans_body),
                )
            } else {
                visibleLoans.forEach { loan ->
                    Sections.row(
                        loanSection,
                        R.drawable.ic_nav_books,
                        displayName(loan.lenderName),
                        getString(R.string.dashboard_outstanding_principal),
                        trailing = formatPaise(loan.outstandingPaise),
                    ) { shell.openBookReport(BookReportKind.LOAN_SUMMARY) }
                }
            }
        }

        val bankSection = Sections.section(b.pageBody, getString(R.string.dashboard_bank_activity))
        val bankPayload = data.bankRegister
        if (bankPayload == null) {
            Sections.empty(
                bankSection,
                R.drawable.ic_info,
                getString(R.string.dashboard_bank_unavailable_title),
                getString(R.string.dashboard_bank_unavailable_body),
            )
        } else {
            val accounts = bankPayload.optJSONArray("accounts")
                ?.let { rows -> (0 until rows.length()).mapNotNull { rows.optJSONObject(it) } }
                .orEmpty()
            if (accounts.isEmpty()) {
                Sections.empty(
                    bankSection,
                    R.drawable.ic_nav_books,
                    getString(R.string.dashboard_no_bank_activity_title),
                    getString(R.string.dashboard_no_bank_activity_body),
                )
            } else {
                accounts.forEach { account ->
                    val accountName = account.optString("account_name").trim()
                    if (accountName.isNotEmpty()) {
                        val bankName = account.optString("bank_name").takeUnless { it == "null" || it.isBlank() }
                        Sections.row(
                            bankSection,
                            R.drawable.ic_nav_books,
                            displayName(accountName),
                            listOfNotNull(bankName?.let(::displayName), getString(R.string.dashboard_this_month_net_movement))
                                .joinToString(" · "),
                            trailing = formatPaise(account.optLong("net_movement_paise")),
                        ) { shell.openBookReport(BookReportKind.BANK_REGISTER) }
                    }
                }
            }
        }

        val attention = Sections.section(b.pageBody, getString(R.string.dashboard_attention_section))
        Sections.row(
            attention, R.drawable.ic_info, getString(R.string.dashboard_low_stock),
            getString(R.string.report_low_stock),
            data.lowStockCount?.toString() ?: unavailable(),
        ) { shell.navigateTo(ShellDestination.STOCK) }
        val pending = data.pendingSales
        val rejected = data.rejectedSales
        val queueStatus = when {
            pending == null || rejected == null -> unavailable()
            pending == 0 && rejected == 0 -> getString(R.string.dashboard_queue_clear)
            else -> getString(R.string.dashboard_queue_status, pending, rejected)
        }
        Sections.row(
            attention, R.drawable.ic_cloud, getString(R.string.dashboard_queue),
            queueStatus,
            pending?.toString() ?: unavailable(),
        ) { shell.openSalesQueue() }

        val unavailable = data.trend == null || data.previousTrend == null || data.balance == null || data.profit == null || data.purchases == null ||
            data.expenses == null || data.loans == null || data.bankRegister == null || data.stock == null || data.lowStockCount == null ||
            data.pendingSales == null || data.rejectedSales == null
        if (unavailable) {
            MaterialButton(requireContext()).apply {
                text = getString(R.string.dashboard_retry)
                setOnClickListener { loadDashboard() }
                b.pageBody.addView(this)
            }
            TextView(requireContext()).apply {
                text = getString(R.string.dashboard_failed)
                textSize = 12f
                setTextColor(color(R.color.color_text_secondary))
                setPadding(dp(8), dp(4), dp(8), dp(12))
                b.pageBody.addView(this)
            }
        }
    }

    private fun metricCard(
        title: String,
        value: String,
        subtitle: String? = null,
        onClick: (() -> Unit)? = null,
    ): MaterialCardView =
        MaterialCardView(requireContext()).apply {
            radius = dp(12).toFloat()
            strokeWidth = dp(1)
            strokeColor = ContextCompat.getColor(context, R.color.color_border)
            setCardBackgroundColor(color(R.color.color_surface_container))
            val column = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(12), dp(12), dp(12))
            }
            column.addView(TextView(context).apply {
                text = title
                textSize = 12f
                setTextColor(color(R.color.color_text_secondary))
            })
            column.addView(TextView(context).apply {
                text = value
                textSize = 18f
                typeface = ResourcesCompat.getFont(context, R.font.navi_body_demibold)
                setTextColor(color(R.color.color_text_primary))
                setPadding(0, dp(5), 0, 0)
            })
            if (!subtitle.isNullOrBlank()) column.addView(TextView(context).apply {
                text = subtitle
                textSize = 10f
                setTextColor(color(R.color.color_text_secondary))
                setPadding(0, dp(3), 0, 0)
            })
            addView(column)
            if (onClick != null) {
                isClickable = true
                isFocusable = true
                setOnClickListener { onClick() }
                contentDescription = "$title, $value. ${getString(R.string.dashboard_open_details)}"
            } else {
                contentDescription = "$title, $value${subtitle?.let { ", $it" }.orEmpty()}"
            }
        }

    private fun stockValue(payload: JSONObject?): Long? = payload?.optJSONObject("totals")
        ?.takeIf { it.has("value_paise") }?.optLong("value_paise")
        ?: payload?.takeIf { it.has("totalValuePaise") }?.optLong("totalValuePaise")

    private fun unavailable(): String = getString(R.string.dashboard_unavailable)

    private fun color(@ColorRes resource: Int): Int =
        checkNotNull(ContextCompat.getColorStateList(requireContext(), resource)).defaultColor

    private fun formatPaise(value: Long): String = IndianNumberPolicy.currencyFromPaise(value)

    private fun monthRange(): Pair<String, String> {
        val calendar = indiaCalendar().apply { set(Calendar.DAY_OF_MONTH, 1) }
        return indiaDate(calendar.time) to indiaDate(Date())
    }

    private fun previousMonthToDateRange(): Pair<String, String> {
        val calendar = indiaCalendar()
        val elapsedDay = calendar.get(Calendar.DAY_OF_MONTH)
        calendar.add(Calendar.MONTH, -1)
        calendar.set(Calendar.DAY_OF_MONTH, minOf(elapsedDay, calendar.getActualMaximum(Calendar.DAY_OF_MONTH)))
        val end = indiaDate(calendar.time)
        calendar.set(Calendar.DAY_OF_MONTH, 1)
        return indiaDate(calendar.time) to end
    }

    private fun indiaCalendar(): Calendar = Calendar.getInstance(TimeZone.getTimeZone("Asia/Kolkata"), Locale.US)

    private fun indiaDate(date: Date): String = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        .apply { timeZone = TimeZone.getTimeZone("Asia/Kolkata") }.format(date)

    private fun weightedParams() = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        .apply { setMargins(dp(4), dp(4), dp(4), dp(4)) }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private data class DashboardData(
        val trend: JSONObject?,
        val previousTrend: JSONObject?,
        val balance: JSONObject?,
        val profit: JSONObject?,
        val purchases: JSONObject?,
        val expenses: JSONObject?,
        val loans: JSONObject?,
        val bankRegister: JSONObject?,
        val stock: JSONObject?,
        val lowStockCount: Int?,
        val pendingSales: Int?,
        val rejectedSales: Int?,
    )

    private fun JSONArray.findDate(date: String): JSONObject? =
        (0 until length()).asSequence().mapNotNull { optJSONObject(it) }
            .firstOrNull { it.optString("date") == date }
}
