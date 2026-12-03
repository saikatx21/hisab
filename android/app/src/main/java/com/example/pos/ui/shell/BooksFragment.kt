package com.example.pos.ui.shell

import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.lifecycleScope
import com.example.pos.R
import com.example.pos.net.PosApi
import com.example.pos.ui.displayName
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.datepicker.MaterialDatePicker
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Server-backed books and reports. No report is calculated or cached locally. */
class BooksFragment : BindingFragment<com.example.pos.databinding.FragmentPageBinding>(com.example.pos.databinding.FragmentPageBinding::inflate) {

    private var companyProfile: PosApi.CompanyProfile? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        render()
        loadCompanyProfile()
    }

    private fun render() {
        b.pageBody.removeAllViews()
        b.header.headerTitle.setText(R.string.books_title)
        b.header.headerSubtitle.setText(R.string.books_subtitle)

        val access = Sections.section(b.pageBody, getString(R.string.books_section_access))
        if (!PosApi.signedIn || !PosApi.isAdmin) {
            Sections.empty(
                access,
                R.drawable.ic_lock,
                getString(R.string.signin_required_title),
                getString(R.string.signin_required_body),
            )
        } else {
            Sections.row(
                access,
                R.drawable.ic_cloud,
                companyProfile?.legalName?.takeIf { it.isNotBlank() }?.let(::displayName)
                    ?: getString(R.string.company_title),
                companyProfile?.let {
                    it.companyCode?.let { code -> "Company code · $code" }
                        ?: getString(R.string.company_loading)
                } ?: getString(R.string.company_loading),
            )
        }

        val boundary = Sections.section(b.pageBody, getString(R.string.books_section_boundary))
        Sections.row(boundary, R.drawable.ic_nav_sell, getString(R.string.books_boundary_sell), getString(R.string.books_boundary_sell_hint)) {
            (activity as? ShellActivity)?.navigateTo(ShellDestination.SELL)
        }
        Sections.row(boundary, R.drawable.ic_nav_stock, getString(R.string.books_boundary_stock), getString(R.string.books_boundary_stock_hint)) {
            (activity as? ShellActivity)?.navigateTo(ShellDestination.STOCK)
        }
        Sections.row(boundary, R.drawable.ic_cloud, getString(R.string.books_boundary_queue), getString(R.string.books_boundary_queue_hint)) {
            (activity as? ShellActivity)?.navigateTo(ShellDestination.SELL)
        }

        val financial = Sections.section(b.pageBody, getString(R.string.books_section_financial))
        reportRow(financial, R.string.report_trial_balance, R.string.report_trial_balance_hint, BookReportKind.TRIAL_BALANCE)
        reportRow(financial, R.string.report_day_book, R.string.report_day_book_hint, BookReportKind.DAY_BOOK)
        reportRow(financial, R.string.report_cash_book, R.string.report_cash_book_hint, BookReportKind.CASH_BOOK)
        reportRow(financial, R.string.report_profit_loss, R.string.report_profit_loss_hint, BookReportKind.PROFIT_LOSS)
        reportRow(financial, R.string.report_balance_sheet, R.string.report_balance_sheet_hint, BookReportKind.BALANCE_SHEET)

        val documents = Sections.section(b.pageBody, getString(R.string.books_section_documents))
        reportRow(documents, R.string.report_sales_register, R.string.report_sales_register_hint, BookReportKind.SALES_REGISTER)
        reportRow(documents, R.string.report_purchase_register, R.string.report_purchase_register_hint, BookReportKind.PURCHASE_REGISTER)
        reportRow(documents, R.string.report_item_activity, R.string.report_item_activity_hint, BookReportKind.ITEM_ACTIVITY)
        reportRow(documents, R.string.report_item_party_activity, R.string.report_item_party_activity_hint, BookReportKind.ITEM_PARTY_ACTIVITY)
        lockedRow(documents, R.string.workspace_purchases, R.string.workspace_purchases_hint)
        lockedRow(documents, R.string.workspace_credit_notes, R.string.workspace_credit_notes_hint)
        lockedRow(documents, R.string.workspace_debit_notes, R.string.workspace_debit_notes_hint)

        val stock = Sections.section(b.pageBody, getString(R.string.report_stock_summary))
        reportRow(stock, R.string.report_stock_summary, R.string.report_stock_summary_hint, BookReportKind.STOCK_SUMMARY)
        reportRow(stock, R.string.report_stock_by_category, R.string.report_stock_by_category_hint, BookReportKind.STOCK_CATEGORY_SUMMARY)
        reportRow(stock, R.string.report_low_stock, R.string.report_low_stock_hint, BookReportKind.LOW_STOCK)
        reportRow(stock, R.string.report_stock_detail, R.string.report_stock_detail_hint, BookReportKind.STOCK_DETAIL)
        reportRow(stock, R.string.report_stock_transfers, R.string.report_stock_transfers_hint, BookReportKind.STOCK_TRANSFERS)
        reportRow(stock, R.string.report_item_category_activity, R.string.report_item_category_activity_hint, BookReportKind.ITEM_CATEGORY_ACTIVITY)

        val tax = Sections.section(b.pageBody, getString(R.string.books_section_tax))
        reportRow(tax, R.string.report_gstr1, R.string.report_gstr1_hint, BookReportKind.GSTR1)
        reportRow(tax, R.string.report_gstr3b, R.string.report_gstr3b_hint, BookReportKind.GSTR3B)
    }

    private fun loadCompanyProfile() {
        if (!PosApi.signedIn) return
        viewLifecycleOwner.lifecycleScope.launch {
            companyProfile = withContext(Dispatchers.IO) { PosApi.fetchCompanyProfile() }
            if (isAdded) render()
        }
    }

    private fun reportRow(
        container: LinearLayout,
        title: Int,
        description: Int,
        kind: BookReportKind,
    ) {
        Sections.row(container, R.drawable.ic_cloud, getString(title), getString(description)) {
            if (!PosApi.signedIn || !PosApi.isAdmin) {
                lockedRowDialog(title, description)
                return@row
            }
            showReport(kind)
        }
    }

    /**
     * One native report screen: period chips, metric cards, tabular sections,
     * status chips, and CSV/PDF sharing. Reports are read-only server reads.
     */
    private fun showReport(kind: BookReportKind) {
        val context = requireContext()
        val chips = ChipGroup(context).apply {
            isSingleSelection = true
            setPadding(0, 0, 0, 12)
        }
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        val inner = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 16, 24, 16)
            addView(chips)
            addView(content)
        }
        val scroll = NestedScrollView(context).apply { addView(inner) }

        var latest: BookReportPresentation? = null
        var loading = false

        fun selectedRange(): ReportPeriod.Range = ReportPeriod.thisMonth()

        fun load(period: ReportPeriod) {
            if (loading) return
            loading = true
            content.removeAllViews()
            content.addView(android.widget.TextView(context).apply {
                text = context.getString(R.string.loading_title)
                setPadding(0, 24, 0, 24)
            })
            viewLifecycleOwner.lifecycleScope.launch {
                val body = withContext(Dispatchers.IO) {
                    PosApi.fetchReport(kind.path(period, preflight = kind == BookReportKind.GSTR1))
                }
                loading = false
                if (!isAdded) return@launch
                content.removeAllViews()
                val payload = body?.let { parseReportJson(it) }
                val report = payload?.let { BookReportPresentation.fromResponse(kind, it) }
                latest = report
                if (report == null) {
                    content.addView(android.widget.TextView(context).apply {
                        text = context.getString(R.string.report_load_failed)
                        setPadding(0, 24, 0, 24)
                    })
                } else {
                    content.addView(ReportRenderer.buildView(context, report))
                }
            }
        }

        fun applyRange(range: ReportPeriod.Range) {
            val period = when (kind) {
                BookReportKind.BALANCE_SHEET -> ReportPeriod.AsOf(range.to)
                BookReportKind.GSTR1, BookReportKind.GSTR3B ->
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
            .setView(scroll)
            .setPositiveButton(R.string.report_share_csv) { _, _ ->
                latest?.let { ReportRenderer.shareCsv(context, it) }
            }
            .setNeutralButton(R.string.report_share_pdf) { _, _ ->
                latest?.let { ReportRenderer.sharePdf(context, it, companyProfile?.legalName) }
            }
            .setNegativeButton(R.string.close, null)
            .create()
        dialog.show()
        applyRange(selectedRange())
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
}
