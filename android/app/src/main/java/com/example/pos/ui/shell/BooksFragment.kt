package com.example.pos.ui.shell

import android.graphics.Typeface
import android.os.Bundle
import android.view.View
import android.widget.ScrollView
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import com.example.pos.R
import com.example.pos.net.PosApi
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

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
                companyProfile?.legalName?.takeIf { it.isNotBlank() } ?: getString(R.string.company_title),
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
        reportRow(financial, R.string.report_trial_balance, R.string.report_trial_balance_hint, "/reports/trial-balance")
        reportRow(financial, R.string.report_day_book, R.string.report_day_book_hint, "/reports/day-book")
        reportRow(financial, R.string.report_cash_book, R.string.report_cash_book_hint, "/reports/cash-book")
        reportRow(financial, R.string.report_profit_loss, R.string.report_profit_loss_hint, "/reports/profit-loss")
        reportRow(financial, R.string.report_balance_sheet, R.string.report_balance_sheet_hint, "/reports/balance-sheet")

        val documents = Sections.section(b.pageBody, getString(R.string.books_section_documents))
        reportRow(documents, R.string.report_sales_register, R.string.report_sales_register_hint, "/reports/sales-register")
        reportRow(documents, R.string.report_purchase_register, R.string.report_purchase_register_hint, "/reports/purchase-register")
        lockedRow(documents, R.string.workspace_purchases, R.string.workspace_purchases_hint)
        lockedRow(documents, R.string.workspace_credit_notes, R.string.workspace_credit_notes_hint)
        lockedRow(documents, R.string.workspace_debit_notes, R.string.workspace_debit_notes_hint)

        val tax = Sections.section(b.pageBody, getString(R.string.books_section_tax))
        reportRow(tax, R.string.report_gstr1, R.string.report_gstr1_hint, "/reports/gstr1")
        reportRow(tax, R.string.report_gstr3b, R.string.report_gstr3b_hint, "/reports/gstr3b")
    }

    private fun loadCompanyProfile() {
        if (!PosApi.signedIn) return
        viewLifecycleOwner.lifecycleScope.launch {
            companyProfile = withContext(Dispatchers.IO) { PosApi.fetchCompanyProfile() }
            if (isAdded) render()
        }
    }

    private fun reportRow(container: android.widget.LinearLayout, title: Int, description: Int, path: String) {
        Sections.row(container, R.drawable.ic_cloud, getString(title), getString(description)) {
            if (!PosApi.signedIn || !PosApi.isAdmin) {
                lockedRowDialog(title, description)
                return@row
            }
            showReport(title, path)
        }
    }

    private fun showReport(title: Int, path: String) {
        val output = TextView(requireContext()).apply {
            setPadding(32, 24, 32, 24)
            typeface = Typeface.MONOSPACE
            text = getString(R.string.loading_title)
            setTextIsSelectable(true)
        }
        val scroll = ScrollView(requireContext()).apply { addView(output) }
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(title)
            .setView(scroll)
            .setPositiveButton(R.string.close, null)
            .create()
        dialog.show()
        viewLifecycleOwner.lifecycleScope.launch {
            val body = withContext(Dispatchers.IO) { PosApi.fetchReport(path) }
            if (!dialog.isShowing) return@launch
            output.text = body?.let(::prettyReport) ?: getString(R.string.report_load_failed)
        }
    }

    private fun prettyReport(body: String): String = runCatching {
        readableJson(JSONObject(body), 0).trim()
    }.getOrElse { getString(R.string.report_load_failed) }

    private fun readableJson(value: Any, depth: Int): String {
        val pad = "  ".repeat(depth)
        return when (value) {
            is JSONObject -> buildString {
                value.keys().forEach { key ->
                    val child = value.opt(key)
                    if (child == JSONObject.NULL) return@forEach
                    append(pad).append(humanLabel(key)).append(": ")
                    if (child is JSONObject || child is JSONArray) {
                        append("\n").append(readableJson(child, depth + 1))
                    } else {
                        append(displayReportValue(key, child)).append("\n")
                    }
                }
            }
            is JSONArray -> buildString {
                for (i in 0 until value.length()) {
                    append(pad).append("• ")
                    val child = value.opt(i)
                    if (child is JSONObject || child is JSONArray) {
                        append("\n").append(readableJson(child, depth + 1))
                    } else append(child).append("\n")
                }
            }
            else -> value.toString()
        }
    }

    private fun humanLabel(key: String): String = key
        .replace('_', ' ')
        .replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }

    private fun displayReportValue(key: String, value: Any): String =
        if (key.endsWith("_paise") && value is Number) {
            "₹" + java.math.BigDecimal.valueOf(value.toLong(), 2).toPlainString()
        } else value.toString()

    private fun lockedRow(container: android.widget.LinearLayout, title: Int, description: Int) {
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
