package com.example.pos.ui.shell

import android.os.Bundle
import android.view.View
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.widget.NestedScrollView
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.example.pos.R
import com.example.pos.data.ReportSnapshotStore
import com.example.pos.ledger.LocalGstTransactionRegisterPolicy
import com.example.pos.ledger.LocalLedgerReportPolicy
import com.example.pos.ledger.LocalLedgerRegisterPolicy
import com.example.pos.ledger.LocalSalesRegisterPolicy
import com.example.pos.ledger.VoucherReferenceDisplayPolicy
import com.example.pos.net.PosApi
import com.example.pos.stock.LocalStockSummaryPolicy
import com.example.pos.ui.IndianDatePolicy
import com.example.pos.ui.IndianNumberPolicy
import com.example.pos.ui.displayName
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.datepicker.MaterialDatePicker
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Books and reports, with selected reports calculated from the local ledger. */
class BooksFragment : BindingFragment<com.example.pos.databinding.FragmentPageBinding>(com.example.pos.databinding.FragmentPageBinding::inflate) {
    private var reportQuery = ""
    private var companyProfile: PosApi.CompanyProfile? = null

    private data class ReportShortcut(val title: Int, val hint: Int, val action: () -> Unit)
    private data class ReportGroup(
        val title: Int,
        val entries: List<Triple<Int, Int, BookReportKind>>,
        val shortcuts: List<ReportShortcut> = emptyList(),
    )

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        render()
        loadCompanyProfile()
    }

    private fun render() {
        b.pageBody.removeAllViews()
        b.header.headerTitle.setText(R.string.books_title)
        b.header.headerSubtitle.setText(R.string.books_subtitle)

        val searchLayout = com.google.android.material.textfield.TextInputLayout(requireContext()).apply {
            boxBackgroundMode = com.google.android.material.textfield.TextInputLayout.BOX_BACKGROUND_OUTLINE
            hint = getString(R.string.books_report_search)
            startIconDrawable = androidx.core.content.ContextCompat.getDrawable(requireContext(), android.R.drawable.ic_menu_search)
            endIconMode = com.google.android.material.textfield.TextInputLayout.END_ICON_CLEAR_TEXT
        }
        val search = com.google.android.material.textfield.TextInputEditText(searchLayout.context).apply {
            setSingleLine(true)
            setText(reportQuery)
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
            inputType = android.text.InputType.TYPE_CLASS_TEXT
            doAfterTextChanged { reportQuery = it?.toString().orEmpty(); renderReportGroups() }
        }
        searchLayout.addView(search)
        b.pageBody.addView(searchLayout, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { setMargins(dp(14), dp(4), dp(14), dp(8)) })

        val groups = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
        groups.tag = REPORT_GROUPS_TAG
        b.pageBody.addView(groups)
        renderReportGroups()
    }

    private fun renderReportGroups() {
        val groups = b.pageBody.findViewWithTag<LinearLayout>(REPORT_GROUPS_TAG) ?: return
        groups.removeAllViews()
        val query = reportQuery.trim()
        val reportGroups = listOf(
            ReportGroup(R.string.books_group_transactions, listOf(
                Triple(R.string.report_sales_register, R.string.report_sales_register_hint, BookReportKind.SALES_REGISTER),
                Triple(R.string.report_purchase_register, R.string.report_purchase_register_hint, BookReportKind.PURCHASE_REGISTER),
                Triple(R.string.report_order_transactions, R.string.report_order_transactions_hint, BookReportKind.ORDER_TRANSACTIONS),
                Triple(R.string.report_order_items, R.string.report_order_items_hint, BookReportKind.ORDER_ITEMS),
                Triple(R.string.report_all_transactions, R.string.report_all_transactions_hint, BookReportKind.ALL_TRANSACTIONS),
                Triple(R.string.report_day_book, R.string.report_day_book_hint, BookReportKind.DAY_BOOK),
                Triple(R.string.report_bill_wise_profit, R.string.report_bill_wise_profit_hint, BookReportKind.BILL_WISE_PROFIT),
                Triple(R.string.report_profit_loss, R.string.report_profit_loss_hint, BookReportKind.PROFIT_LOSS),
                Triple(R.string.report_balance_sheet, R.string.report_balance_sheet_hint, BookReportKind.BALANCE_SHEET),
                Triple(R.string.report_trial_balance, R.string.report_trial_balance_hint, BookReportKind.TRIAL_BALANCE),
                Triple(R.string.report_cash_book, R.string.report_cash_book_hint, BookReportKind.CASH_BOOK),
            )),
            ReportGroup(R.string.books_group_items_stock, listOf(
                Triple(R.string.report_stock_summary, R.string.report_stock_summary_hint, BookReportKind.STOCK_SUMMARY),
                Triple(R.string.report_stock_by_category, R.string.report_stock_by_category_hint, BookReportKind.STOCK_CATEGORY_SUMMARY),
                Triple(R.string.report_low_stock, R.string.report_low_stock_hint, BookReportKind.LOW_STOCK),
                Triple(R.string.report_stock_detail, R.string.report_stock_detail_hint, BookReportKind.STOCK_DETAIL),
                Triple(R.string.report_stock_transfers, R.string.report_stock_transfers_hint, BookReportKind.STOCK_TRANSFERS),
                Triple(R.string.report_item_activity, R.string.report_item_activity_hint, BookReportKind.ITEM_ACTIVITY),
                Triple(R.string.report_item_category_activity, R.string.report_item_category_activity_hint, BookReportKind.ITEM_CATEGORY_ACTIVITY),
            )),
            ReportGroup(R.string.books_group_parties, listOf(
                Triple(R.string.report_party_trade_summary, R.string.report_party_trade_summary_hint, BookReportKind.PARTY_TRADE_SUMMARY),
                Triple(R.string.report_party_profitability, R.string.report_party_profitability_hint, BookReportKind.PARTY_PROFITABILITY),
            )),
            ReportGroup(R.string.books_group_gst_other, listOf(
                Triple(R.string.report_gstr1, R.string.report_gstr1_hint, BookReportKind.GSTR1),
                Triple(R.string.report_gstr3b, R.string.report_gstr3b_hint, BookReportKind.GSTR3B),
                Triple(R.string.report_gst_rate_summary, R.string.report_gst_rate_summary_hint, BookReportKind.GST_RATE_SUMMARY),
                Triple(R.string.report_gst_transactions, R.string.report_gst_transactions_hint, BookReportKind.GST_TRANSACTIONS),
                Triple(R.string.report_tds_receivable, R.string.report_tds_receivable_hint, BookReportKind.TDS_RECEIVABLE),
                Triple(R.string.report_tds_payable, R.string.report_tds_payable_hint, BookReportKind.TDS_PAYABLE),
                Triple(R.string.report_tcs_receivable, R.string.report_tcs_receivable_hint, BookReportKind.TCS_RECEIVABLE),
                Triple(R.string.report_sales_hsn_summary, R.string.report_sales_hsn_summary_hint, BookReportKind.SALES_HSN_SUMMARY),
            )),
            ReportGroup(R.string.books_group_expenses_income, listOf(
                Triple(R.string.report_expense_summary, R.string.report_expense_summary_hint, BookReportKind.EXPENSE_SUMMARY),
                Triple(R.string.report_expense_transactions, R.string.report_expense_transactions_hint, BookReportKind.EXPENSE_TRANSACTIONS),
                Triple(R.string.report_expense_items, R.string.report_expense_items_hint, BookReportKind.EXPENSE_ITEMS),
                Triple(R.string.report_other_income, R.string.report_other_income_hint, BookReportKind.OTHER_INCOME_TRANSACTIONS),
                Triple(R.string.report_other_income_items, R.string.report_other_income_items_hint, BookReportKind.OTHER_INCOME_ITEMS),
                Triple(R.string.report_other_income_categories, R.string.report_other_income_categories_hint, BookReportKind.OTHER_INCOME_CATEGORIES),
            )),
            ReportGroup(R.string.books_group_bank, listOf(
                Triple(R.string.report_bank_register, R.string.report_bank_register_hint, BookReportKind.BANK_REGISTER),
            )),
            ReportGroup(R.string.books_group_loans_assets, listOf(
                Triple(R.string.report_loan_summary, R.string.report_loan_summary_hint, BookReportKind.LOAN_SUMMARY),
                Triple(R.string.report_fixed_asset_register, R.string.report_fixed_asset_register_hint, BookReportKind.FIXED_ASSET_REGISTER),
            ), shortcuts = listOf(
                ReportShortcut(R.string.report_loan_statement, R.string.report_loan_statement_hint) {
                    showLoanStatementPicker()
                },
            )),
        )
        val preferences = requireContext().getSharedPreferences(REPORT_PINS_PREFERENCES, 0)
        val pinned = preferences.getStringSet(REPORT_PINS_KEY, emptySet()).orEmpty()
        val allReports = reportGroups.flatMap(ReportGroup::entries)
        val pinnedReports = ReportPinPolicy.pinnedFirst(
            allReports.filter { (name, hint, _) ->
                query.isBlank() || getString(name).contains(query, true) || getString(hint).contains(query, true)
            },
            pinned,
        ) { it.third.name }

        fun addRows(
            title: Int,
            entries: List<Triple<Int, Int, BookReportKind>>,
            shortcuts: List<ReportShortcut> = emptyList(),
        ) {
            if (entries.isEmpty() && shortcuts.isEmpty()) return
            val rows = Sections.section(groups, getString(title))
            entries.forEach { (name, hint, kind) -> reportRow(rows, name, hint, kind, pinned) }
            shortcuts.forEach { shortcut ->
                if (query.isBlank() || getString(shortcut.title).contains(query, true) ||
                    getString(shortcut.hint).contains(query, true)
                ) {
                    Sections.row(rows, R.drawable.ic_nav_books, getString(shortcut.title), getString(shortcut.hint)) {
                        if (!PosApi.signedIn || !PosApi.isAdmin) {
                            lockedRowDialog(shortcut.title, shortcut.hint)
                        } else {
                            shortcut.action()
                        }
                    }
                }
            }
        }

        addRows(R.string.books_pinned_reports, pinnedReports.filter { it.third.name in pinned })
        fun addGroup(
            title: Int,
            entries: List<Triple<Int, Int, BookReportKind>>,
            shortcuts: List<ReportShortcut> = emptyList(),
        ) {
            val visible = entries.filter { (name, hint, kind) ->
                kind.name !in pinned &&
                    (query.isBlank() || getString(name).contains(query, true) || getString(hint).contains(query, true))
            }
            val visibleShortcuts = shortcuts.filter { shortcut ->
                query.isBlank() || getString(shortcut.title).contains(query, true) ||
                    getString(shortcut.hint).contains(query, true)
            }
            addRows(title, visible, visibleShortcuts)
        }

        reportGroups.filter { it.title == R.string.books_group_transactions }
            .forEach { addGroup(it.title, it.entries) }

        if (query.isBlank() || listOf(
                R.string.books_party_balances, R.string.dashboard_debtors, R.string.dashboard_creditors,
                R.string.parties_report_all, R.string.report_party_items,
            ).any { getString(it).contains(query, true) }) {
            Sections.section(groups, getString(R.string.books_group_parties)).apply {
                Sections.row(this, R.drawable.ic_nav_books, getString(R.string.report_party_items), getString(R.string.report_party_items_hint)) {
                    (activity as? ShellActivity)?.openBookReport(BookReportKind.ITEM_PARTY_ACTIVITY)
                }
                Sections.row(this, R.drawable.ic_people, getString(R.string.parties_report_all), getString(R.string.parties_report_all_subtitle)) {
                    (activity as? ShellActivity)?.openPartyBalanceBreakdown("all")
                }
                Sections.row(this, R.drawable.ic_people, getString(R.string.books_party_balances), getString(R.string.books_party_balances_hint)) {
                    (activity as? ShellActivity)?.openPartyBalanceBreakdown("customer")
                }
                Sections.row(this, R.drawable.ic_people, getString(R.string.dashboard_debtors), getString(R.string.dashboard_party_balance_subtitle)) {
                    (activity as? ShellActivity)?.openPartyBalanceBreakdown("customer")
                }
                Sections.row(this, R.drawable.ic_people, getString(R.string.dashboard_creditors), getString(R.string.dashboard_party_balance_subtitle)) {
                    (activity as? ShellActivity)?.openPartyBalanceBreakdown("supplier")
                }
            }
        }

        reportGroups.filter { it.title != R.string.books_group_transactions }
            .forEach { addGroup(it.title, it.entries, it.shortcuts) }
        if (groups.childCount == 0) {
            Sections.empty(groups, R.drawable.ic_nav_books, getString(R.string.books_no_reports_title), getString(R.string.books_no_reports_body))
        }
    }

    private fun showLoanStatementPicker() {
        if (!PosApi.signedIn || !PosApi.isAdmin) return
        val context = requireContext()
        val rows = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(12))
        }
        val scroll = NestedScrollView(context).apply {
            configureThinVerticalScrollbar(this)
            addView(rows)
        }
        val refresh = SwipeRefreshLayout(context).apply { addView(scroll) }
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.report_loan_statement)
            .setView(refresh)
            .setPositiveButton(R.string.close, null)
            .create()
        val companyId = PosApi.currentCompanyId
        val sessionId = PosApi.customerLookupSessionId
        var generation = 0L
        lateinit var load: () -> Unit

        fun showMessage(
            message: Int,
            retry: Boolean = false,
            title: Int = R.string.report_loan_statement,
        ) {
            rows.removeAllViews()
            if (message == R.string.report_loan_statement_loading) {
                Sections.loading(rows, getString(title), getString(message))
            } else {
                Sections.empty(rows, R.drawable.ic_nav_books, getString(title), getString(message))
            }
            if (retry) Sections.row(
                rows,
                R.drawable.ic_nav_books,
                getString(R.string.company_users_retry),
                onClick = { load() },
            )
        }

        load = {
            val request = ++generation
            showMessage(R.string.report_loan_statement_loading)
            refresh.isRefreshing = true
            viewLifecycleOwner.lifecycleScope.launch {
                try {
                    val loans = SuspendFallbackPolicy.capture {
                        withContext(Dispatchers.IO) { PosApi.fetchLoanAccounts() }
                    }.getOrNull()
                    if (!isAdded || !dialog.isShowing || request != generation) return@launch
                    if (companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId || !PosApi.isAdmin) {
                        dialog.dismiss()
                    } else if (loans == null) {
                        showMessage(R.string.report_loan_statement_error, retry = true)
                    } else if (loans.isEmpty()) {
                        showMessage(
                            R.string.report_loan_statement_empty_body,
                            title = R.string.report_loan_statement_empty_title,
                        )
                    } else {
                        rows.removeAllViews()
                        loans.forEach { loan ->
                            Sections.row(
                                rows,
                                R.drawable.ic_nav_books,
                                displayName(loan.lenderName),
                                getString(
                                    R.string.report_loan_statement_outstanding,
                                    IndianNumberPolicy.currencyFromPaise(loan.outstandingPrincipalPaise),
                                ),
                            ) { showLoanPayments(loan) }
                        }
                    }
                } finally {
                    if (request == generation) refresh.isRefreshing = false
                }
            }
        }

        refresh.setOnRefreshListener { load() }
        showReportWindow(dialog)
        load()
    }

    private fun showLoanPayments(loan: PosApi.LoanAccountRecord) {
        val context = requireContext()
        val pageSize = 100
        val payments = mutableListOf<PosApi.LoanPaymentRecord>()
        var hasMore = false
        val rows = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(12))
        }
        val scroll = NestedScrollView(context).apply {
            configureThinVerticalScrollbar(this)
            addView(rows)
        }
        val refresh = SwipeRefreshLayout(context).apply { addView(scroll) }
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(getString(R.string.report_loan_statement_named, displayName(loan.lenderName)))
            .setView(refresh)
            .setPositiveButton(R.string.close, null)
            .create()
        val companyId = PosApi.currentCompanyId
        val sessionId = PosApi.customerLookupSessionId
        var generation = 0L
        lateinit var load: () -> Unit
        lateinit var loadMore: () -> Unit

        fun showMessage(
            message: Int,
            retry: Boolean = false,
            title: Int = R.string.report_loan_statement,
        ) {
            rows.removeAllViews()
            Sections.empty(rows, R.drawable.ic_nav_books, getString(title), getString(message))
            if (retry) Sections.row(
                rows,
                R.drawable.ic_nav_books,
                getString(R.string.company_users_retry),
                onClick = { load() },
            )
        }

        fun renderPayments() {
            rows.removeAllViews()
            rows.addView(android.widget.TextView(context).apply {
                setText(R.string.report_loan_statement_limit_note)
                setPadding(dp(12), dp(4), dp(12), dp(12))
            })
            payments.forEach { payment ->
                val split = getString(
                    R.string.report_loan_payment_split,
                    IndianNumberPolicy.currencyFromPaise(payment.principalPaise),
                    IndianNumberPolicy.currencyFromPaise(payment.interestPaise),
                )
                val subtitle = listOfNotNull(
                    split,
                    payment.narration.takeIf(String::isNotBlank)?.let(::displayName),
                    VoucherReferenceDisplayPolicy.reference(payment.clientRef),
                ).joinToString(" · ")
                Sections.row(
                    rows,
                    R.drawable.ic_nav_books,
                    "${IndianDatePolicy.display(payment.date)} · ${displayName(payment.mode)}",
                    subtitle,
                    IndianNumberPolicy.currencyFromPaise(payment.amountPaise),
                )
            }
            if (hasMore) {
                rows.addView(com.google.android.material.button.MaterialButton(context).apply {
                    setText(R.string.report_loan_statement_load_older)
                    setOnClickListener { loadMore() }
                })
            }
        }

        loadMore = {
            if (hasMore && !refresh.isRefreshing) {
                val request = ++generation
                val offset = payments.size
                refresh.isRefreshing = true
                viewLifecycleOwner.lifecycleScope.launch {
                    try {
                        val page = SuspendFallbackPolicy.capture {
                            withContext(Dispatchers.IO) {
                                PosApi.fetchLoanPayments(loan.id, offset, pageSize, probeMore = true)
                            }
                        }.getOrNull()
                        if (!isAdded || !dialog.isShowing || request != generation) return@launch
                        if (companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId || !PosApi.isAdmin) {
                            dialog.dismiss()
                        } else if (page == null) {
                            com.google.android.material.snackbar.Snackbar.make(
                                rows,
                                R.string.report_loan_statement_error,
                                com.google.android.material.snackbar.Snackbar.LENGTH_LONG,
                            ).setAction(R.string.company_users_retry) { loadMore() }.show()
                        } else {
                            hasMore = page.size > pageSize
                            payments.addAll(page.take(pageSize))
                            renderPayments()
                        }
                    } finally {
                        if (request == generation) refresh.isRefreshing = false
                    }
                }
            }
        }

        load = {
            val request = ++generation
            payments.clear()
            hasMore = false
            showMessage(R.string.report_loan_statement_loading)
            refresh.isRefreshing = true
            viewLifecycleOwner.lifecycleScope.launch {
                try {
                    val page = SuspendFallbackPolicy.capture {
                        withContext(Dispatchers.IO) {
                            PosApi.fetchLoanPayments(loan.id, offset = 0, limit = pageSize, probeMore = true)
                        }
                    }.getOrNull()
                    if (!isAdded || !dialog.isShowing || request != generation) return@launch
                    if (companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId || !PosApi.isAdmin) {
                        dialog.dismiss()
                    } else if (page == null) {
                        showMessage(R.string.report_loan_statement_error, retry = true)
                    } else if (page.isEmpty()) {
                        showMessage(
                            R.string.report_loan_statement_no_payments_body,
                            title = R.string.report_loan_statement_no_payments_title,
                        )
                    } else {
                        hasMore = page.size > pageSize
                        payments.addAll(page.take(pageSize))
                        renderPayments()
                    }
                } finally {
                    if (request == generation) refresh.isRefreshing = false
                }
            }
        }

        refresh.setOnRefreshListener { load() }
        showReportWindow(dialog)
        load()
    }

    private fun loadCompanyProfile() {
        if (!PosApi.signedIn) return
        val companyId = PosApi.currentCompanyId
        val sessionId = PosApi.customerLookupSessionId
        viewLifecycleOwner.lifecycleScope.launch {
            val loaded = SuspendFallbackPolicy.capture {
                withContext(Dispatchers.IO) { PosApi.fetchCompanyProfile() }
            }.getOrNull()
            if (!isAdded || companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId) {
                return@launch
            }
            companyProfile = loaded
        }
    }

    private fun reportRow(
        container: LinearLayout,
        title: Int,
        description: Int,
        kind: BookReportKind,
        pinned: Set<String>,
    ) {
        val row = Sections.row(container, R.drawable.ic_cloud, getString(title), getString(description)) {
            if (!PosApi.signedIn || !PosApi.isAdmin) {
                lockedRowDialog(title, description)
                return@row
            }
            showReport(kind)
        }
        val isPinned = kind.name in pinned
        row.root.addView(android.widget.TextView(requireContext()).apply {
            text = if (isPinned) "★" else "☆"
            contentDescription = getString(if (isPinned) R.string.books_unpin_report else R.string.books_pin_report)
            gravity = android.view.Gravity.CENTER
            minWidth = dp(48)
            minHeight = dp(48)
            setTextAppearance(R.style.TextAppearance_Hisab_Title)
            isFocusable = true
            isClickable = true
            setOnClickListener {
                val next = pinned.toMutableSet().apply {
                    if (!add(kind.name)) remove(kind.name)
                }
                requireContext().getSharedPreferences(REPORT_PINS_PREFERENCES, 0)
                    .edit().putStringSet(REPORT_PINS_KEY, next).apply()
                renderReportGroups()
            }
        })
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    /** Open report content on a full-size, scrollable themed window. */
    private fun showReportWindow(dialog: android.app.Dialog) {
        dialog.show()
        val surface = com.google.android.material.color.MaterialColors.getColor(
            requireContext(),
            com.google.android.material.R.attr.colorSurface,
            "colorSurface",
        )
        dialog.window?.apply {
            setLayout(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
            )
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(surface))
        }
    }

    fun openReportFromShortcut(kind: BookReportKind) {
        openReport(kind, partyId = null)
    }

    fun openPartyItemReport(partyId: Int) {
        if (partyId <= 0) return
        openReport(BookReportKind.ITEM_PARTY_ACTIVITY, partyId)
    }

    private fun openReport(kind: BookReportKind, partyId: Int?) {
        if (!isAdded) return
        if (!PosApi.signedIn || !PosApi.isAdmin) {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.signin_required_title)
                .setMessage(R.string.signin_required_body)
                .setPositiveButton(R.string.close, null)
                .show()
            return
        }
        showReport(kind, partyId)
    }

    /**
     * One native report screen: period chips, metric cards, tabular sections,
     * status chips, and CSV/PDF sharing. Local ledger books bypass the server.
     */
    private fun showReport(kind: BookReportKind, partyId: Int? = null) {
        val context = requireContext()
        val chips = ChipGroup(context).apply {
            isSingleSelection = true
            setPadding(0, 0, 0, 12)
        }
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        val itemsWithStockFilter = CheckBox(context).apply {
            setText(R.string.report_items_with_stock_only)
            visibility = if (kind == BookReportKind.STOCK_SUMMARY) View.VISIBLE else View.GONE
        }
        val inner = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 16, 24, 16)
            addView(chips)
            addView(itemsWithStockFilter)
            addView(content)
        }
        val scroll = NestedScrollView(context).apply {
            configureThinVerticalScrollbar(this)
            addView(inner)
        }
        val reportRefresh = SwipeRefreshLayout(context).apply { addView(scroll) }

        var latest: BookReportPresentation? = null
        var loading = false
        var activePeriod: ReportPeriod? = null
        var onlyItemsWithStock = false
        var retryReport: (() -> Unit)? = null
        var loadOlder: (() -> Unit)? = null
        var loadingOlder = false
        var loadOlderError = false
        var reportLoadedAt = 0L
        var reportSavedSnapshot = false
        var activeScope: String? = null
        var reportGeneration = 0L
        var dismissReport: (() -> Unit)? = null

        fun selectedRange(): ReportPeriod.Range = ReportPeriod.thisMonth()

        fun showLoadError() {
            content.removeAllViews()
            Sections.empty(
                content,
                R.drawable.ic_nav_books,
                getString(R.string.report_unavailable_title),
                getString(R.string.report_load_failed),
            )
            Sections.row(
                content,
                R.drawable.ic_nav_books,
                getString(R.string.company_users_retry),
                onClick = { retryReport?.invoke() },
            )
        }

        fun showSnapshotRefreshError() {
            val context = requireContext()
            content.addView(TextView(context).apply {
                setText(R.string.report_load_failed)
                setTextColor(androidx.core.content.ContextCompat.getColor(context, R.color.color_text_secondary))
                setPadding(dp(12), dp(12), dp(12), dp(4))
            }, 1.coerceAtMost(content.childCount))
            content.addView(MaterialButton(context).apply {
                setText(R.string.company_users_retry)
                setOnClickListener { retryReport?.invoke() }
            }, 2.coerceAtMost(content.childCount))
        }

        fun renderReport(
            report: BookReportPresentation,
            cachedAt: Long,
            savedSnapshot: Boolean,
            localBook: Boolean = false,
        ) {
            latest = report
            reportLoadedAt = cachedAt
            reportSavedSnapshot = savedSnapshot
            content.removeAllViews()
            val time = SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault()).format(Date(cachedAt))
            content.addView(android.widget.TextView(context).apply {
                text = context.getString(
                    when {
                        localBook -> R.string.report_local_book
                        savedSnapshot -> R.string.report_saved_snapshot
                        else -> R.string.report_updated_from_server
                    },
                    time,
                )
                textSize = 12f
                setTextColor(androidx.core.content.ContextCompat.getColor(context, R.color.color_text_secondary))
                setPadding(0, 0, 0, 8)
            })
            content.addView(ReportRenderer.buildView(context, report))
            if (kind in setOf(
                    BookReportKind.EXPENSE_TRANSACTIONS,
                    BookReportKind.EXPENSE_ITEMS,
                    BookReportKind.OTHER_INCOME_TRANSACTIONS,
                    BookReportKind.OTHER_INCOME_ITEMS,
                    BookReportKind.OTHER_INCOME_CATEGORIES,
                    BookReportKind.TDS_RECEIVABLE,
                    BookReportKind.TDS_PAYABLE,
                    BookReportKind.TCS_RECEIVABLE,
                    BookReportKind.GST_TRANSACTIONS,
                    BookReportKind.ORDER_TRANSACTIONS,
                    BookReportKind.ORDER_ITEMS,
                ) && report.hasMore
            ) {
                content.addView(MaterialButton(context).apply {
                    setText(when {
                        kind == BookReportKind.EXPENSE_TRANSACTIONS && loadingOlder -> R.string.report_expense_transactions_loading_older
                        kind == BookReportKind.EXPENSE_TRANSACTIONS -> R.string.report_expense_transactions_load_older
                        loadingOlder -> R.string.report_load_older_loading
                        else -> R.string.report_load_older
                    })
                    isEnabled = !loadingOlder
                    setOnClickListener { loadOlder?.invoke() }
                })
                if (loadOlderError) {
                    Sections.row(
                        content,
                        R.drawable.ic_nav_books,
                        getString(if (kind == BookReportKind.EXPENSE_TRANSACTIONS)
                            R.string.report_expense_transactions_load_failed else R.string.report_load_older_failed),
                        onClick = { loadOlder?.invoke() },
                    )
                }
            }
        }

        fun load(period: ReportPeriod?) {
            if (loading) {
                reportRefresh.isRefreshing = false
                return
            }
            loading = true
            val request = ++reportGeneration
            activePeriod = period
            latest = null
            activeScope = null
            loadingOlder = false
            loadOlderError = false
            loadOlder = null
            content.removeAllViews()
            Sections.loading(
                content,
                context.getString(R.string.report_loading_title),
                context.getString(R.string.report_loading_body),
            )
            viewLifecycleOwner.lifecycleScope.launch {
                try {
                    if (kind == BookReportKind.GST_TRANSACTIONS) {
                        val scope = PosApi.customerCacheScope
                        activeScope = scope
                        if (scope == null || !PosApi.signedIn || !PosApi.isAdmin) {
                            showLoadError()
                            return@launch
                        }
                        val range = (period as? ReportPeriod.Range) ?: ReportPeriod.thisMonth()
                        val throughExclusive = java.time.LocalDate.parse(range.to).plusDays(1).toString()
                        val payload = withContext(Dispatchers.IO) {
                            val dao = com.example.pos.data.PosDb.get(context).dao()
                            LocalGstTransactionRegisterPolicy.payload(
                                scope = scope,
                                fromDate = range.from,
                                throughDate = range.to,
                                sales = dao.localSaleDocuments(scope, range.from, throughExclusive),
                                creditNotes = dao.localCreditNotes(scope, range.from, throughExclusive),
                            )
                        }
                        if (!isAdded || request != reportGeneration || !PosApi.signedIn || !PosApi.isAdmin ||
                            scope != PosApi.customerCacheScope
                        ) {
                            dismissReport?.invoke()
                            return@launch
                        }
                        val report = BookReportPresentation.fromResponse(kind, payload)
                        if (report == null) showLoadError()
                        else renderReport(report, System.currentTimeMillis(), savedSnapshot = true, localBook = true)
                        return@launch
                    }
                    if (kind == BookReportKind.SALES_REGISTER) {
                        val scope = PosApi.customerCacheScope
                        activeScope = scope
                        if (scope == null || !PosApi.signedIn || !PosApi.isAdmin) {
                            showLoadError()
                            return@launch
                        }
                        val range = (period as? ReportPeriod.Range) ?: ReportPeriod.thisMonth()
                        val throughExclusive = java.time.LocalDate.parse(range.to).plusDays(1).toString()
                        val payload = runCatching {
                            withContext(Dispatchers.IO) {
                                val dao = com.example.pos.data.PosDb.get(context).dao()
                                LocalSalesRegisterPolicy.payload(
                                    scope,
                                    range.from,
                                    range.to,
                                    dao.localSaleDocuments(scope, range.from, throughExclusive),
                                    dao.localCreditNotes(scope, range.from, throughExclusive),
                                )
                            }
                        }.getOrNull()
                        if (!isAdded || request != reportGeneration || !PosApi.signedIn || !PosApi.isAdmin ||
                            scope != PosApi.customerCacheScope
                        ) {
                            dismissReport?.invoke()
                            return@launch
                        }
                        val report = payload?.let { BookReportPresentation.fromResponse(kind, it) }
                        if (report == null) showLoadError()
                        else renderReport(report, System.currentTimeMillis(), savedSnapshot = true, localBook = true)
                        return@launch
                    }
                    if (kind == BookReportKind.DAY_BOOK || kind == BookReportKind.ALL_TRANSACTIONS ||
                        kind == BookReportKind.CASH_BOOK || kind == BookReportKind.BANK_REGISTER ||
                        kind == BookReportKind.EXPENSE_SUMMARY || kind == BookReportKind.EXPENSE_TRANSACTIONS ||
                        kind == BookReportKind.EXPENSE_ITEMS || kind == BookReportKind.OTHER_INCOME_TRANSACTIONS ||
                        kind == BookReportKind.OTHER_INCOME_ITEMS || kind == BookReportKind.OTHER_INCOME_CATEGORIES
                    ) {
                        val scope = PosApi.customerCacheScope
                        activeScope = scope
                        if (scope == null || !PosApi.signedIn || !PosApi.isAdmin) {
                            showLoadError()
                            return@launch
                        }
                        val range = (period as? ReportPeriod.Range) ?: ReportPeriod.thisMonth()
                        val payload = runCatching {
                            withContext(Dispatchers.IO) {
                                val dao = com.example.pos.data.PosDb.get(context).dao()
                                when (kind) {
                                    BookReportKind.CASH_BOOK -> LocalLedgerRegisterPolicy.cashBook(
                                        range.from, range.to, dao.localLedgerVoucherReportLines(scope, null, range.to),
                                    )
                                    BookReportKind.BANK_REGISTER -> LocalLedgerRegisterPolicy.bankRegister(
                                        range.from, range.to, dao.localLedgerVoucherReportLines(scope, range.from, range.to),
                                    )
                                    BookReportKind.EXPENSE_SUMMARY -> LocalLedgerRegisterPolicy.expenseSummary(
                                        range.from, range.to, dao.localLedgerVoucherReportLines(scope, range.from, range.to),
                                    )
                                    BookReportKind.EXPENSE_TRANSACTIONS -> LocalLedgerRegisterPolicy.expenseTransactions(
                                        range.from, range.to, dao.localLedgerVoucherReportLines(scope, range.from, range.to),
                                    )
                                    BookReportKind.OTHER_INCOME_TRANSACTIONS -> LocalLedgerRegisterPolicy.otherIncomeTransactions(
                                        range.from, range.to, dao.localLedgerVoucherReportLines(scope, range.from, range.to),
                                    )
                                    BookReportKind.EXPENSE_ITEMS -> LocalLedgerRegisterPolicy.itemCategoryReport(
                                        scope, range.from, range.to,
                                        dao.localExpenseSourcesForReport(scope, range.from, range.to).map {
                                            LocalLedgerRegisterPolicy.Source(scope, it.date, it.amountPaise, it.itemId, it.itemName, null)
                                        },
                                        byCategory = false,
                                    )
                                    BookReportKind.OTHER_INCOME_ITEMS, BookReportKind.OTHER_INCOME_CATEGORIES -> {
                                        val byCategory = kind == BookReportKind.OTHER_INCOME_CATEGORIES
                                        LocalLedgerRegisterPolicy.itemCategoryReport(
                                            scope, range.from, range.to,
                                            dao.localOtherIncomeSourcesForReport(scope, range.from, range.to).map {
                                                LocalLedgerRegisterPolicy.Source(scope, it.date, it.amountPaise, it.itemId, it.itemName, it.categoryName)
                                            },
                                            byCategory = byCategory,
                                            income = true,
                                        )
                                    }
                                    else -> LocalLedgerRegisterPolicy.dayBook(
                                        range.from, range.to, dao.localLedgerVoucherReportLines(scope, range.from, range.to),
                                    )
                                }
                            }
                        }.getOrNull()
                        if (!isAdded || request != reportGeneration || !PosApi.signedIn || !PosApi.isAdmin ||
                            scope != PosApi.customerCacheScope
                        ) {
                            dismissReport?.invoke()
                            return@launch
                        }
                        val report = payload?.let { BookReportPresentation.fromResponse(kind, it) }
                        if (report == null) showLoadError()
                        else renderReport(report, System.currentTimeMillis(), savedSnapshot = true, localBook = true)
                        return@launch
                    }
                    if (kind == BookReportKind.TRIAL_BALANCE) {
                        val scope = PosApi.customerCacheScope
                        activeScope = scope
                        if (scope == null || !PosApi.signedIn || !PosApi.isAdmin) {
                            showLoadError()
                            return@launch
                        }
                        val range = (period as? ReportPeriod.Range) ?: ReportPeriod.thisMonth()
                        val result = withContext(Dispatchers.IO) {
                            val dao = com.example.pos.data.PosDb.get(context).dao()
                            LocalLedgerReportPolicy.trialBalance(
                                dao.localLedgerReportLines(scope, null, range.to).map {
                                    LocalLedgerReportPolicy.Line(
                                        accountCode = it.accountCode,
                                        accountName = it.accountName,
                                        accountType = it.accountType,
                                        debitPaise = it.debitPaise,
                                        creditPaise = it.creditPaise,
                                    )
                                },
                            )
                        }
                        if (!isAdded || request != reportGeneration || !PosApi.signedIn || !PosApi.isAdmin ||
                            scope != PosApi.customerCacheScope
                        ) {
                            dismissReport?.invoke()
                            return@launch
                        }
                        val report = BookReportPresentation.fromResponse(
                            kind,
                            LocalLedgerReportPolicy.presentationPayload(result),
                        )
                        if (report == null) showLoadError()
                        else renderReport(report, System.currentTimeMillis(), savedSnapshot = true, localBook = true)
                        return@launch
                    }
                    if (kind == BookReportKind.PROFIT_LOSS || kind == BookReportKind.BALANCE_SHEET) {
                        val scope = PosApi.customerCacheScope
                        activeScope = scope
                        if (scope == null || !PosApi.signedIn || !PosApi.isAdmin) {
                            showLoadError()
                            return@launch
                        }
                        val range = (period as? ReportPeriod.Range) ?: ReportPeriod.thisMonth()
                        val payload = runCatching {
                            withContext(Dispatchers.IO) {
                                val dao = com.example.pos.data.PosDb.get(context).dao()
                                if (kind == BookReportKind.PROFIT_LOSS) {
                                    val lines = dao.localLedgerReportLines(scope, range.from, range.to).map {
                                        LocalDashboardPolicy.LedgerLine(
                                            it.accountCode, it.accountName, it.accountType, it.debitPaise, it.creditPaise,
                                        )
                                    }
                                    LocalLedgerReportPolicy.trialBalance(lines.map {
                                        LocalLedgerReportPolicy.Line(
                                            it.accountCode, it.accountName, it.accountType, it.debitPaise, it.creditPaise,
                                        )
                                    })
                                    LocalDashboardPolicy.profitLoss(lines) + mapOf(
                                        "period" to mapOf("from" to range.from, "to" to range.to),
                                    )
                                } else {
                                    val asOf = (period as? ReportPeriod.AsOf)?.date ?: range.to
                                    val lines = dao.localLedgerReportLines(scope, null, asOf).map {
                                        LocalDashboardPolicy.LedgerLine(
                                            it.accountCode, it.accountName, it.accountType, it.debitPaise, it.creditPaise,
                                        )
                                    }
                                    val settingsJson = dao.localShopSnapshot(scope)?.settingsJson.orEmpty()
                                    val fyStart = runCatching {
                                        JSONObject(settingsJson).optString("financial_year_start", "04-01")
                                    }.getOrDefault("04-01")
                                    val earningsFrom = LocalDashboardPolicy.financialYearStart(asOf, fyStart)
                                    val earningsLines = dao.localLedgerReportLines(scope, earningsFrom, asOf).map {
                                        LocalDashboardPolicy.LedgerLine(
                                            it.accountCode, it.accountName, it.accountType, it.debitPaise, it.creditPaise,
                                        )
                                    }
                                    LocalDashboardPolicy.balanceSheet(asOf, lines, earningsLines)
                                }
                            }
                        }.getOrNull()
                        if (!isAdded || request != reportGeneration || !PosApi.signedIn || !PosApi.isAdmin ||
                            scope != PosApi.customerCacheScope
                        ) {
                            dismissReport?.invoke()
                            return@launch
                        }
                        val report = payload?.let { BookReportPresentation.fromResponse(kind, it) }
                        if (report == null) showLoadError()
                        else renderReport(report, System.currentTimeMillis(), savedSnapshot = true, localBook = true)
                        return@launch
                    }
                    if (kind == BookReportKind.STOCK_SUMMARY || kind == BookReportKind.STOCK_CATEGORY_SUMMARY) {
                        val scope = PosApi.customerCacheScope
                        activeScope = scope
                        if (scope == null || !PosApi.signedIn || !PosApi.isAdmin) {
                            showLoadError()
                            return@launch
                        }
                        val localPayload = runCatching {
                            withContext(Dispatchers.IO) {
                                val dao = com.example.pos.data.PosDb.get(context).dao()
                                val items = requireNotNull(
                                    com.example.pos.data.PosDb.productsForCatalogScope(context, scope),
                                ) { "Company catalogue changed during report read" }.map { item ->
                                    LocalStockSummaryPolicy.Item(
                                        id = item.id,
                                        name = item.name,
                                        category = item.category,
                                        pricePaise = item.pricePaise.toLong(),
                                        purchasePricePaise = item.purchasePricePaise,
                                        stockMilli = item.stockMilli,
                                        isGood = item.kind == "good",
                                    )
                                }
                                val lots = dao.allLocalFifoLots(scope).map { lot ->
                                    LocalStockSummaryPolicy.Lot(
                                        scope = lot.scope,
                                        productId = lot.productId,
                                        quantityMilli = lot.qtyRemainingMilli,
                                        costPaise = lot.costRemainingPaise,
                                    )
                                }
                                val allLedgerLines = dao.localLedgerReportLines(scope, null, ReportPeriod.today().to).map {
                                    LocalLedgerReportPolicy.Line(
                                        it.accountCode, it.accountName, it.accountType, it.debitPaise, it.creditPaise,
                                    )
                                }
                                LocalLedgerReportPolicy.trialBalance(allLedgerLines)
                                val inventoryLedgerValue = allLedgerLines.asSequence()
                                    .filter { it.accountCode == "1200" }
                                    .fold(0L) { total, line ->
                                        Math.addExact(total, Math.subtractExact(line.debitPaise, line.creditPaise))
                                    }
                                LocalStockSummaryPolicy.payload(
                                    scope = scope,
                                    items = items,
                                    lots = lots,
                                    categories = kind == BookReportKind.STOCK_CATEGORY_SUMMARY,
                                    onlyItemsWithStock = onlyItemsWithStock && kind == BookReportKind.STOCK_SUMMARY,
                                    inventoryLedgerValuePaise = inventoryLedgerValue,
                                )
                            }
                        }.getOrNull()
                        if (!isAdded || request != reportGeneration || !PosApi.signedIn || !PosApi.isAdmin ||
                            scope != PosApi.customerCacheScope
                        ) {
                            dismissReport?.invoke()
                            return@launch
                        }
                        val report = localPayload?.let { BookReportPresentation.fromResponse(kind, it) }
                        if (report == null) showLoadError()
                        else renderReport(report, System.currentTimeMillis(), savedSnapshot = true, localBook = true)
                        return@launch
                    }
                    val key = kind.path(
                        period,
                        preflight = kind == BookReportKind.GSTR1,
                        itemsWithStockOnly = onlyItemsWithStock,
                        partyId = partyId,
                    )
                    val scope = PosApi.customerCacheScope
                    activeScope = scope
                    fun display(body: String, cachedAt: Long, savedSnapshot: Boolean): Boolean {
                        val payload = parseReportJson(body)
                        val report = payload?.let { BookReportPresentation.fromResponse(kind, it) }
                        if (report == null) return false
                        renderReport(report, cachedAt, savedSnapshot)
                        return true
                    }
                    val cached = if (scope != null) SuspendFallbackPolicy.capture {
                        withContext(Dispatchers.IO) { ReportSnapshotStore.read(context, scope, key) }
                    }.getOrNull() else null
                    if (cached != null && isAdded && scope == PosApi.customerCacheScope && PosApi.isAdmin) {
                        if (!display(cached.payload, cached.cachedAtMillis, savedSnapshot = true)) {
                            showLoadError()
                        }
                    }

                    val body = SuspendFallbackPolicy.capture {
                        withContext(Dispatchers.IO) { PosApi.fetchReport(key) }
                    }.getOrNull()
                    if (!isAdded || request != reportGeneration || !PosApi.signedIn || !PosApi.isAdmin ||
                        scope != PosApi.customerCacheScope
                    ) {
                        dismissReport?.invoke()
                        return@launch
                    }
                    if (body != null) {
                        if (display(body, System.currentTimeMillis(), savedSnapshot = false)) {
                            if (scope != null) SuspendFallbackPolicy.capture {
                                withContext(Dispatchers.IO) { ReportSnapshotStore.write(context, scope, key, body) }
                            }
                        } else if (latest != null) {
                            showSnapshotRefreshError()
                        } else {
                            showLoadError()
                        }
                    } else if (cached == null) {
                        showLoadError()
                    } else if (latest != null) {
                        showSnapshotRefreshError()
                    }
                } finally {
                    loading = false
                    reportRefresh.isRefreshing = false
                }
            }
        }

        loadOlder = loadOlderAction@{
            val current = latest
            val scope = activeScope
            if (kind !in setOf(
                    BookReportKind.EXPENSE_TRANSACTIONS,
                    BookReportKind.EXPENSE_ITEMS,
                    BookReportKind.OTHER_INCOME_TRANSACTIONS,
                    BookReportKind.OTHER_INCOME_ITEMS,
                    BookReportKind.OTHER_INCOME_CATEGORIES,
                    BookReportKind.TDS_RECEIVABLE,
                    BookReportKind.TDS_PAYABLE,
                    BookReportKind.TCS_RECEIVABLE,
                    BookReportKind.GST_TRANSACTIONS,
                    BookReportKind.ORDER_TRANSACTIONS,
                    BookReportKind.ORDER_ITEMS,
                ) || current?.hasMore != true ||
                loading || loadingOlder || scope == null
            ) return@loadOlderAction
            val request = reportGeneration
            val offset = current.sections.sumOf { it.rows.size }
            val base = kind.path(activePeriod)
            val pageKey = "$base&offset=$offset"
            loadingOlder = true
            loadOlderError = false
            renderReport(current, reportLoadedAt, reportSavedSnapshot)
            viewLifecycleOwner.lifecycleScope.launch {
                var shouldRender = true
                try {
                    val body = withContext(Dispatchers.IO) { PosApi.fetchReport(pageKey) }
                    if (!isAdded || request != reportGeneration || !PosApi.signedIn || !PosApi.isAdmin ||
                        scope != PosApi.customerCacheScope
                    ) {
                        shouldRender = false
                        dismissReport?.invoke()
                        return@launch
                    }
                    val page = body?.let(::parseReportJson)
                        ?.let { BookReportPresentation.fromResponse(kind, it) }
                    if (page == null) {
                        loadOlderError = true
                    } else {
                        val mergedSections = current.sections.mapIndexed { index, section ->
                            section.copy(rows = section.rows + page.sections.getOrNull(index)?.rows.orEmpty())
                        }
                        val merged = current.copy(
                            notice = page.notice,
                            sections = mergedSections,
                            isEmpty = current.isEmpty && page.isEmpty,
                            hasMore = page.hasMore,
                        )
                        loadOlderError = false
                        latest = merged
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    loadOlderError = true
                } finally {
                    loadingOlder = false
                    if (shouldRender && isAdded && request == reportGeneration && scope == PosApi.customerCacheScope) {
                        latest?.let { renderReport(it, reportLoadedAt, reportSavedSnapshot) }
                    }
                }
            }
        }

        retryReport = { load(activePeriod) }

        reportRefresh.setOnRefreshListener { load(activePeriod) }
        itemsWithStockFilter.setOnCheckedChangeListener { _, checked ->
            onlyItemsWithStock = checked
            if (kind == BookReportKind.STOCK_SUMMARY) load(activePeriod)
        }

        fun applyRange(range: ReportPeriod.Range) {
            val period = when (kind) {
                BookReportKind.BALANCE_SHEET -> ReportPeriod.AsOf(range.to)
                BookReportKind.GSTR1, BookReportKind.GSTR3B, BookReportKind.SALES_HSN_SUMMARY ->
                    ReportPeriod.filingMonthOf(range.to) ?: range
                else -> range
            }
            load(period)
        }

        fun addPreset(label: Int, range: () -> ReportPeriod.Range) {
            chips.addView(Chip(context).apply {
                text = context.getString(label)
                isCheckable = true
                isChecked = false
                setOnClickListener { applyRange(range()) }
            })
        }
        addPreset(R.string.report_filter_today) { ReportPeriod.today() }
        addPreset(R.string.report_filter_week) { ReportPeriod.thisWeek() }
        addPreset(R.string.report_filter_month) { ReportPeriod.thisMonth() }
        addPreset(R.string.report_filter_quarter) { ReportPeriod.fyQuarter() }
        chips.addView(Chip(context).apply {
            text = context.getString(R.string.report_filter_custom)
            isCheckable = false
            setOnClickListener {
                val picker = MaterialDatePicker.Builder.dateRangePicker()
                    .setTitleText(R.string.report_filter_custom)
                    .build()
                picker.addOnPositiveButtonClickListener { span ->
                    // MaterialDatePicker returns UTC midnight millis.
                    val format = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
                        timeZone = TimeZone.getTimeZone("UTC")
                    }
                    val from = format.format(Date(span.first))
                    val to = format.format(Date(span.second))
                    val range = ReportPeriod.Range(from, to)
                    if (range.isValid()) applyRange(range)
                }
                picker.show(childFragmentManager, "report-range")
            }
        })

        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(kind.titleRes)
            .setView(reportRefresh)
            .setPositiveButton(R.string.report_share_csv) { _, _ ->
                latest?.let { ReportRenderer.shareCsv(context, it) }
            }
            .setNeutralButton(R.string.report_share_pdf) { _, _ ->
                latest?.let { ReportRenderer.sharePdf(context, it, companyProfile?.legalName?.let(::displayName)) }
            }
            .setNegativeButton(R.string.close, null)
            .create()
        dismissReport = { dialog.dismiss() }
        showReportWindow(dialog)
        if (kind == BookReportKind.LOAN_SUMMARY || kind == BookReportKind.FIXED_ASSET_REGISTER) {
            chips.visibility = View.GONE
            load(null)
        } else {
            applyRange(selectedRange())
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun parseReportJson(body: String): Map<String, Any?>? = runCatching {
        (jsonValue(JSONObject(body)) as? Map<String, Any?>)
    }.getOrNull()

    private fun jsonValue(value: Any?): Any? = when (value) {
        is JSONObject -> value.keys().asSequence().associateWith { key ->
            jsonValue(value.opt(key))
        }
        is JSONArray -> (0 until value.length()).map { index -> jsonValue(value.opt(index)) }
        JSONObject.NULL -> null
        else -> value
    }

    private fun lockedRow(container: LinearLayout, title: Int, description: Int) {
        Sections.row(container, R.drawable.ic_lock, getString(title), getString(description)) {
            lockedRowDialog(title, description)
        }
    }

    private fun lockedRowDialog(title: Int, description: Int) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(title)
            .setMessage(getString(description) + "\n\n" + getString(R.string.signin_required_body))
            .setPositiveButton(R.string.close, null)
            .show()
    }

    private companion object {
        const val REPORT_GROUPS_TAG = "books_report_groups"
        const val REPORT_PINS_PREFERENCES = "book_report_pins"
        const val REPORT_PINS_KEY = "pinned_report_kinds"
    }
}
