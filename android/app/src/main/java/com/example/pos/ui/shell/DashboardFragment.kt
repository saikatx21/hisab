package com.example.pos.ui.shell

import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import androidx.core.content.ContextCompat
import androidx.annotation.ColorRes
import androidx.lifecycle.lifecycleScope
import androidx.room.withTransaction
import com.example.pos.R
import com.example.pos.data.PosDb
import com.example.pos.data.ReportSnapshotStore
import com.example.pos.databinding.FragmentPageBinding
import com.example.pos.ledger.LocalLedgerReportPolicy
import com.example.pos.net.PosApi
import com.example.pos.stock.LocalStockSummaryPolicy
import com.example.pos.ui.IndianDatePolicy
import com.example.pos.ui.IndianNumberPolicy
import com.example.pos.ui.displayName
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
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

/** Read-only dashboard from company-scoped Room sources, with server fallback for unsupported sources. */
class DashboardFragment : BindingFragment<FragmentPageBinding>(FragmentPageBinding::inflate) {

    private var loading = false

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        b.header.headerTitle.setText(R.string.dashboard_title)
        b.header.headerSubtitle.setText(R.string.dashboard_subtitle)
        configurePullToRefresh(b.root) { loadDashboard() }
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
        if (loading) {
            finishPullToRefresh()
            return
        }
        loading = true
        if (!PosApi.signedIn || !PosApi.isAdmin) {
            loading = false
            b.pageBody.removeAllViews()
            Sections.empty(
                b.pageBody,
                R.drawable.ic_lock,
                getString(R.string.dashboard_login_title),
                getString(R.string.dashboard_login_body),
            )
            finishPullToRefresh()
            return
        }
        if (b.pageBody.childCount == 0) {
            Sections.loading(
                b.pageBody,
                getString(R.string.loading_title),
                getString(R.string.dashboard_loading),
            )
        }

        viewLifecycleOwner.lifecycleScope.launch {
            try {
            val range = monthRange()
            val previousRange = previousMonthToDateRange()
            val asOf = range.second
            val appContext = requireContext().applicationContext
            val scope = PosApi.customerCacheScope
            if (scope.isNullOrBlank()) {
                if (isAdded) {
                    b.pageBody.removeAllViews()
                    Sections.empty(
                        b.pageBody,
                        R.drawable.ic_info,
                        getString(R.string.dashboard_unavailable),
                        getString(R.string.dashboard_login_body),
                    )
                }
                return@launch
            }
            val localDashboard = runCatching {
                withContext(Dispatchers.IO) {
                    val dao = PosDb.get(appContext).dao()
                    val throughExclusive = java.time.LocalDate.parse(asOf).plusDays(1).toString()
                    val currentSales = dao.localSaleDocuments(scope, range.first, throughExclusive)
                    val currentCredits = dao.localCreditNotes(scope, range.first, throughExclusive)
                    val previousThroughExclusive = java.time.LocalDate.parse(previousRange.second).plusDays(1).toString()
                    val previousSales = dao.localSaleDocuments(scope, previousRange.first, previousThroughExclusive)
                    val previousCredits = dao.localCreditNotes(scope, previousRange.first, previousThroughExclusive)
                    val monthLines = dao.localLedgerReportLines(scope, range.first, asOf).map {
                        LocalDashboardPolicy.LedgerLine(
                            it.accountCode, it.accountName, it.accountType, it.debitPaise, it.creditPaise,
                        )
                    }
                    val allLines = dao.localLedgerReportLines(scope, null, asOf).map {
                        LocalDashboardPolicy.LedgerLine(
                            it.accountCode, it.accountName, it.accountType, it.debitPaise, it.creditPaise,
                        )
                    }
                    LocalLedgerReportPolicy.trialBalance(allLines.map {
                        LocalLedgerReportPolicy.Line(
                            it.accountCode, it.accountName, it.accountType, it.debitPaise, it.creditPaise,
                        )
                    })
                    val inventoryLedgerValue = allLines.asSequence().filter { it.accountCode == "1200" }
                        .fold(0L) { total, line ->
                            Math.addExact(total, Math.subtractExact(line.debitPaise, line.creditPaise))
                        }
                    LocalLedgerReportPolicy.trialBalance(monthLines.map {
                        LocalLedgerReportPolicy.Line(
                            it.accountCode, it.accountName, it.accountType, it.debitPaise, it.creditPaise,
                        )
                    })
                    val stock = LocalStockSummaryPolicy.payload(
                        scope,
                        requireNotNull(PosDb.productsForCatalogScope(appContext, scope)) {
                            "Company catalogue changed during dashboard read"
                        }.map { item ->
                            LocalStockSummaryPolicy.Item(
                                item.id, item.name, item.category, item.pricePaise.toLong(),
                                item.purchasePricePaise, item.stockMilli, item.kind == "good",
                            )
                        },
                        dao.allLocalFifoLots(scope).map { lot ->
                            LocalStockSummaryPolicy.Lot(lot.scope, lot.productId, lot.qtyRemainingMilli, lot.costRemainingPaise)
                        },
                        inventoryLedgerValuePaise = inventoryLedgerValue,
                    )
                    DashboardData(
                        trend = JSONObject(
                            LocalDashboardPolicy.salesTrend(
                                range.first, asOf,
                                currentSales.map { LocalDashboardPolicy.Document(it.businessDate, it.totalPaise) },
                                currentCredits.map { LocalDashboardPolicy.Document(it.businessDate, it.totalPaise) },
                            ),
                        ),
                        previousTrend = JSONObject(
                            LocalDashboardPolicy.salesTrend(
                                previousRange.first, previousRange.second,
                                previousSales.map { LocalDashboardPolicy.Document(it.businessDate, it.totalPaise) },
                                previousCredits.map { LocalDashboardPolicy.Document(it.businessDate, it.totalPaise) },
                            ),
                        ),
                        balance = JSONObject(LocalDashboardPolicy.dashboardBalances(allLines)),
                        profit = JSONObject(LocalDashboardPolicy.profitLoss(monthLines)),
                        purchases = null,
                        expenses = null,
                        loans = null,
                        bankRegister = null,
                        stock = JSONObject(stock),
                        lowStockCount = null,
                        pendingSales = null,
                        rejectedSales = null,
                        openSaleOrders = null,
                        openSalesInvoices = null,
                        localOnly = true,
                    )
                }
            }.getOrNull()
            if (!isAdded || scope != PosApi.customerCacheScope || !PosApi.isAdmin) return@launch
            if (localDashboard != null) {
                render(localDashboard, range, asOf, System.currentTimeMillis(), fromCache = true)
                return@launch
            }

            val paths = dashboardPaths(range, previousRange)
            val cached = SuspendFallbackPolicy.capture {
                withContext(Dispatchers.IO) {
                    val dao = PosDb.get(appContext).dao()
                    val rows = paths.associateWith { dao.reportSnapshot(scope, it) }
                    val queue = SuspendFallbackPolicy.capture {
                        dao.pendingCount() to dao.failedCount()
                    }.getOrNull()
                    rows to queue
                }
            }.getOrNull()
            val cachedRows = cached?.first.orEmpty()
            val cachedPayloads = cachedRows.mapValues { (path, row) ->
                row?.payload?.toValidatedObject(path)
            }
            if (cachedPayloads.values.any { it != null } && isAdded && scope == PosApi.customerCacheScope) {
                render(
                    dashboardData(paths, cachedPayloads, cached?.second),
                    range,
                    asOf,
                    paths.mapNotNull { path ->
                        cachedRows[path]?.cachedAtMillis.takeIf { cachedPayloads[path] != null }
                    }.maxOrNull(),
                    fromCache = true,
                )
            }
            val dashboard = withContext(Dispatchers.IO) {
                coroutineScope {
                    val requests = paths.associateWith { path ->
                        async {
                            SuspendFallbackPolicy.capture {
                                fetchObject(path, appContext, scope)
                            }.getOrNull()
                        }
                    }
                    val queue = SuspendFallbackPolicy.capture {
                        val db = PosDb.get(appContext)
                        db.withTransaction { db.dao().pendingCount() to db.dao().failedCount() }
                    }.getOrNull()
                    val fresh = requests.mapValues { (_, request) -> request.await() }
                    val resolved = paths.associateWith { path -> fresh[path] ?: cachedPayloads[path] }
                    // Orders and invoice balances are optional add-on routes;
                    // either may be absent during a staggered Worker rollout.
                    dashboardData(paths, resolved, queue) to paths.dropLast(2).all { fresh[it] != null }
                }
            }
            if (!isAdded || scope != PosApi.customerCacheScope || !PosApi.isAdmin) return@launch
            val refreshedAt = SuspendFallbackPolicy.capture {
                withContext(Dispatchers.IO) {
                    paths.mapNotNull { path ->
                        PosDb.get(appContext).dao().reportSnapshot(scope, path)?.let { snapshot ->
                            snapshot.cachedAtMillis.takeIf { snapshot.payload.toValidatedObject(path) != null }
                        }
                    }.maxOrNull()
                }
            }.getOrNull()
            render(
                dashboard.first,
                range,
                asOf,
                refreshedAt,
                fromCache = !dashboard.second,
                refreshFailed = !dashboard.second,
            )
            } finally {
                loading = false
                finishPullToRefresh()
            }
        }
    }

    private fun dashboardPaths(
        range: Pair<String, String>,
        previousRange: Pair<String, String>,
    ): List<String> = listOf(
        "/reports/sales-trend?from=${range.first}&to=${range.second}",
        "/reports/sales-trend?from=${previousRange.first}&to=${previousRange.second}",
        "/reports/balance-sheet?as_of=${range.second}",
        "/reports/profit-loss?from=${range.first}&to=${range.second}",
        "/reports/purchase-register?from=${range.first}&to=${range.second}",
        "/reports/expense-summary?from=${range.first}&to=${range.second}",
        "/reports/loan-summary",
        "/reports/bank-register?from=${range.first}&to=${range.second}",
        "/reports/stock",
        "/reports/stock?filter=low_stock",
        DashboardOpenSaleOrderPolicy.REPORT_PATH,
        DashboardOpenInvoicePolicy.reportPath(range.second),
    )

    private suspend fun fetchObject(path: String, context: android.content.Context, scope: String): JSONObject? {
        if (scope != PosApi.customerCacheScope || !PosApi.signedIn || !PosApi.isAdmin) return null
        val body = PosApi.fetchReport(path) ?: return null
        if (scope != PosApi.customerCacheScope) return null
        val payload = body.toValidatedObject(path) ?: return null
        SuspendFallbackPolicy.capture { ReportSnapshotStore.write(context, scope, path, body) }
        return payload
    }

    private fun dashboardData(
        paths: List<String>,
        payloads: Map<String, JSONObject?>,
        queue: Pair<Int, Int>?,
    ): DashboardData = DashboardData(
        trend = payloads[paths[0]],
        previousTrend = payloads[paths[1]],
        balance = payloads[paths[2]],
        profit = payloads[paths[3]],
        purchases = payloads[paths[4]],
        expenses = payloads[paths[5]],
        loans = payloads[paths[6]],
        bankRegister = payloads[paths[7]],
        stock = payloads[paths[8]],
        lowStockCount = payloads[paths[9]]?.optJSONArray("items")?.length(),
        pendingSales = queue?.first,
        rejectedSales = queue?.second,
        openSaleOrders = payloads[paths[10]],
        openSalesInvoices = payloads[paths[11]],
    )

    private fun openSaleOrderSnapshot(payload: JSONObject?): DashboardOpenSaleOrderSnapshot? {
        payload ?: return null
        val rows = payload.optJSONArray("orders") ?: return null
        val normalizedRows = mutableListOf<Map<String, Any?>>()
        for (index in 0 until rows.length()) {
            val row = rows.optJSONObject(index) ?: return null
            normalizedRows += mapOf(
                "order_type" to row.opt("order_type"),
                "status" to row.opt("status"),
                "party_name" to row.opt("party_name"),
                "order_date" to row.opt("order_date"),
                "subtotal_paise" to row.opt("subtotal_paise"),
            )
        }
        return DashboardOpenSaleOrderPolicy.snapshot(normalizedRows, payload.opt("has_more"))
    }

    private fun openSalesInvoiceSnapshot(payload: JSONObject?): DashboardOpenInvoiceSnapshot? {
        payload ?: return null
        val summary = payload.optJSONObject("all_time_open_invoices") ?: return null
        val rows = summary.optJSONArray("invoices") ?: return null
        val normalizedRows = mutableListOf<Map<String, Any?>>()
        for (index in 0 until rows.length()) {
            val row = rows.optJSONObject(index) ?: return null
            normalizedRows += mapOf(
                "party_name" to row.opt("party_name"),
                "invoice_date" to row.opt("invoice_date"),
                "outstanding_paise" to row.opt("outstanding_paise"),
            )
        }
        return DashboardOpenInvoicePolicy.allTimeSnapshot(
            normalizedRows,
            summary.opt("total_outstanding_paise"),
            summary.opt("has_more"),
        )
    }

    private fun String.toValidatedObject(path: String): JSONObject? = runCatching {
        JSONObject(this).also { payload ->
            val basePath = path.substringBefore('?')
            val contractIsValid = DashboardReportPayloadPolicy.isValid(path, payload.toDashboardMap())
            val reportSemanticsAreValid = when (basePath) {
                "/reports/order-transactions" -> openSaleOrderSnapshot(payload) != null
                "/reports/party-invoice-balances" -> openSalesInvoiceSnapshot(payload) != null
                else -> true
            }
            if (!contractIsValid || !reportSemanticsAreValid) {
                throw IllegalArgumentException("invalid dashboard report payload")
            }
        }
    }.getOrNull()

    private fun JSONObject.toDashboardMap(): Map<String, Any?> = buildMap {
        val keys = keys()
        while (keys.hasNext()) {
            val key = keys.next()
            put(key, opt(key).toDashboardValue())
        }
    }

    private fun Any?.toDashboardValue(): Any? {
        val value = this ?: return null
        if (value === JSONObject.NULL) return null
        return when (value) {
            is JSONObject -> value.toDashboardMap()
            is JSONArray -> (0 until value.length()).map { value.opt(it).toDashboardValue() }
            else -> value
        }
    }

    private fun render(
        data: DashboardData,
        range: Pair<String, String>,
        asOf: String,
        updatedAtMillis: Long?,
        fromCache: Boolean,
        refreshFailed: Boolean = false,
    ) {
        if (data.localOnly) {
            b.header.headerSubtitle.text = getString(R.string.report_local_book, IndianDatePolicy.display(asOf))
        } else if (updatedAtMillis != null) {
            val time = SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault()).format(Date(updatedAtMillis))
            b.header.headerSubtitle.text = getString(
                if (fromCache) R.string.dashboard_saved_snapshot else R.string.dashboard_data_refreshed,
                time,
            )
        }
        b.pageBody.removeAllViews()
        if (refreshFailed) {
            val refreshError = Sections.section(b.pageBody, getString(R.string.dashboard_title))
            Sections.empty(
                refreshError,
                R.drawable.ic_cloud,
                getString(R.string.dashboard_refresh_failed_title),
                getString(R.string.dashboard_failed),
            )
            Sections.row(
                refreshError,
                R.drawable.ic_cloud,
                getString(R.string.dashboard_retry),
                onClick = { loadDashboard() },
            )
        }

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
        val capitalEmployed = data.balance?.let(DashboardCapitalEmployedPolicy::fromBalanceSheet)
        val fifthRow = LinearLayout(requireContext()).apply { orientation = LinearLayout.HORIZONTAL }
        fifthRow.addView(metricCard(
            getString(R.string.dashboard_capital_employed),
            capitalEmployed?.capitalEmployedPaise?.let(::formatPaise) ?: unavailable(),
            getString(R.string.dashboard_capital_employed_hint),
            onClick = capitalEmployed?.let { breakdown -> { showCapitalEmployedAccounts(breakdown, asOf) } },
        ), weightedParams())
        grid.addView(firstRow)
        grid.addView(secondRow)
        grid.addView(thirdRow)
        grid.addView(fourthRow)
        grid.addView(fifthRow)
        health.addView(grid)
        TextView(requireContext()).apply {
            text = getString(R.string.dashboard_balance_note)
            textSize = 12f
            setTextColor(color(R.color.color_text_secondary))
            setPadding(dp(12), dp(4), dp(12), dp(12))
            health.addView(this)
        }

        fun unavailableBody(@androidx.annotation.StringRes onlineMessage: Int): String =
            getString(if (data.localOnly) R.string.dashboard_local_unavailable else onlineMessage)

        val openSalesSection = Sections.section(b.pageBody, getString(R.string.dashboard_open_sale_orders))
        val openSalesSnapshot = openSaleOrderSnapshot(data.openSaleOrders)
        when {
            openSalesSnapshot == null -> Sections.empty(
                openSalesSection,
                R.drawable.ic_info,
                getString(R.string.dashboard_open_sale_orders_unavailable_title),
                unavailableBody(R.string.dashboard_open_sale_orders_unavailable_body),
            )
            openSalesSnapshot.orders.isEmpty() -> Sections.empty(
                openSalesSection,
                R.drawable.ic_nav_sell,
                getString(R.string.dashboard_no_open_sale_orders_title),
                getString(R.string.dashboard_no_open_sale_orders_body),
            )
            else -> {
                openSalesSnapshot.orders.forEach { order ->
                    Sections.row(
                        openSalesSection,
                        R.drawable.ic_nav_sell,
                        order.partyName,
                        getString(
                            R.string.dashboard_open_sale_order_details,
                            IndianDatePolicy.display(order.orderDate),
                        ),
                        trailing = formatPaise(order.subtotalPaise),
                    ) { shell.openBookReport(BookReportKind.ORDER_TRANSACTIONS) }
                }
                if (openSalesSnapshot.hasMore) {
                    Sections.row(
                        openSalesSection,
                        R.drawable.ic_nav_books,
                        getString(R.string.dashboard_open_sale_orders_view_all),
                        getString(R.string.dashboard_open_sale_orders_pre_tax_note),
                    ) { shell.openBookReport(BookReportKind.ORDER_TRANSACTIONS) }
                }
            }
        }

        val openInvoicesSection = Sections.section(b.pageBody, getString(R.string.dashboard_open_sales_invoices))
        val openInvoiceSnapshot = openSalesInvoiceSnapshot(data.openSalesInvoices)
        when {
            openInvoiceSnapshot == null -> Sections.empty(
                openInvoicesSection,
                R.drawable.ic_info,
                getString(R.string.dashboard_open_sales_invoices_unavailable_title),
                unavailableBody(R.string.dashboard_open_sales_invoices_unavailable_body),
            )
            openInvoiceSnapshot.invoices.isEmpty() -> Sections.empty(
                openInvoicesSection,
                R.drawable.ic_nav_sell,
                getString(R.string.dashboard_no_open_sales_invoices_title),
                getString(R.string.dashboard_no_open_sales_invoices_body),
            )
            else -> {
                Sections.row(
                    openInvoicesSection,
                    R.drawable.ic_nav_books,
                    getString(R.string.dashboard_open_sales_invoices_total),
                    getString(R.string.dashboard_open_sales_invoices_period_note),
                    trailing = formatPaise(openInvoiceSnapshot.totalOutstandingPaise),
                    onClick = { shell.openBookReport(BookReportKind.SALES_REGISTER) },
                )
                openInvoiceSnapshot.invoices.forEach { invoice ->
                    Sections.row(
                        openInvoicesSection,
                        R.drawable.ic_nav_sell,
                        invoice.partyName,
                        getString(
                            R.string.dashboard_open_sales_invoice_details,
                            IndianDatePolicy.display(invoice.invoiceDate),
                        ),
                        trailing = formatPaise(invoice.outstandingPaise),
                    ) { shell.openBookReport(BookReportKind.SALES_REGISTER) }
                }
                if (openInvoiceSnapshot.hasMore) {
                    Sections.row(
                        openInvoicesSection,
                        R.drawable.ic_nav_books,
                        getString(R.string.dashboard_open_sales_invoices_view_all),
                        getString(R.string.dashboard_open_sales_invoices_period_note),
                    ) { shell.openBookReport(BookReportKind.SALES_REGISTER) }
                }
            }
        }

        val expenseSection = Sections.section(b.pageBody, getString(R.string.dashboard_expense_breakdown))
        val expensePayload = data.expenses
        if (expensePayload == null) {
            Sections.empty(
                expenseSection,
                R.drawable.ic_info,
                getString(R.string.dashboard_expenses_unavailable_title),
                unavailableBody(R.string.dashboard_expenses_unavailable_body),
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
                unavailableBody(R.string.dashboard_loans_unavailable_body),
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
                unavailableBody(R.string.dashboard_bank_unavailable_body),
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
        if (unavailable && !data.localOnly) {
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
            contentDescription = displayName("$title, $value. ${getString(R.string.dashboard_open_details)}")
            } else {
            contentDescription = displayName("$title, $value${subtitle?.let { ", $it" }.orEmpty()}")
            }
        }

    private fun showCapitalEmployedAccounts(breakdown: CapitalEmployedBreakdown, asOf: String) {
        val body = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(4), dp(20), dp(12))
        }
        body.addView(TextView(requireContext()).apply {
            setText(R.string.dashboard_capital_employed_formula)
            setTextAppearance(R.style.TextAppearance_Hisab_Label)
            setPadding(0, dp(4), 0, dp(8))
        })
        body.addView(TextView(requireContext()).apply {
            text = getString(R.string.dashboard_capital_employed_as_of, IndianDatePolicy.display(asOf))
            setTextAppearance(R.style.TextAppearance_Hisab_Label)
            setPadding(0, 0, 0, dp(8))
        })
        val rows = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setBackgroundResource(R.drawable.panel_background)
        }
        fun section(title: Int, amount: Long, accounts: List<CapitalEmployedAccount>) {
            rows.addView(TextView(requireContext()).apply {
                text = getString(title) + "    " + formatPaise(amount)
                setTextAppearance(R.style.TextAppearance_Hisab_Title)
                setPadding(0, dp(6), 0, dp(4))
            })
            accounts.forEach { account ->
                rows.addView(LinearLayout(requireContext()).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(4), dp(5), dp(4), dp(5))
                    addView(TextView(context).apply {
                        text = "${account.name} · ${account.code}"
                        textSize = 13f
                        setTextColor(color(R.color.color_text_secondary))
                    }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                    addView(TextView(context).apply {
                        text = formatPaise(account.closingPaise)
                        textSize = 13f
                        typeface = ResourcesCompat.getFont(context, R.font.navi_body_demibold)
                        setTextColor(color(R.color.color_text_primary))
                    })
                })
            }
        }
        section(R.string.dashboard_capital_employed_assets, breakdown.assetsPaise, breakdown.assets)
        section(R.string.dashboard_capital_employed_liabilities, breakdown.liabilitiesPaise, breakdown.liabilities)
        body.addView(rows)
        body.addView(TextView(requireContext()).apply {
            text = getString(R.string.dashboard_capital_employed_result) + "    " + formatPaise(breakdown.capitalEmployedPaise)
            setTextAppearance(R.style.TextAppearance_Hisab_Title)
            setPadding(0, dp(12), 0, 0)
        })
        val scroll = ScrollView(requireContext()).apply { addView(body) }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.dashboard_capital_employed)
            .setView(scroll)
            .setPositiveButton(R.string.close, null)
            .show()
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
        val openSaleOrders: JSONObject?,
        val openSalesInvoices: JSONObject?,
        val localOnly: Boolean = false,
    )

    private fun JSONArray.findDate(date: String): JSONObject? =
        (0 until length()).asSequence().mapNotNull { optJSONObject(it) }
            .firstOrNull { it.optString("date") == date }
}
