package com.example.pos.ui.shell

import android.os.Bundle
import android.view.View
import com.example.pos.R
import com.example.pos.databinding.FragmentPageBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * Books tab. Every accounting report is admin-only on the server, and an admin
 * credential must never be compiled into the APK, so this shows the truthful
 * "secure sign-in required" state until server-side user sign-in exists.
 */
class BooksFragment : BindingFragment<FragmentPageBinding>(FragmentPageBinding::inflate) {

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        b.header.headerTitle.setText(R.string.books_title)
        b.header.headerSubtitle.setText(R.string.books_subtitle)
        val card = Sections.section(b.pageBody, getString(R.string.books_section_access))
        Sections.empty(
            card,
            R.drawable.ic_lock,
            getString(R.string.signin_required_title),
            getString(R.string.signin_required_body),
        )

        val boundary = Sections.section(b.pageBody, getString(R.string.books_section_boundary))
        Sections.row(
            boundary,
            R.drawable.ic_nav_sell,
            getString(R.string.books_boundary_sell),
            getString(R.string.books_boundary_sell_hint),
        )
        Sections.row(
            boundary,
            R.drawable.ic_nav_stock,
            getString(R.string.books_boundary_stock),
            getString(R.string.books_boundary_stock_hint),
        )
        Sections.row(
            boundary,
            R.drawable.ic_cloud,
            getString(R.string.books_boundary_queue),
            getString(R.string.books_boundary_queue_hint),
        )

        val financial = Sections.section(b.pageBody, getString(R.string.books_section_financial))
        lockedRow(financial, R.string.report_trial_balance, R.string.report_trial_balance_hint)
        lockedRow(financial, R.string.report_day_book, R.string.report_day_book_hint)
        lockedRow(financial, R.string.report_cash_book, R.string.report_cash_book_hint)
        lockedRow(financial, R.string.report_profit_loss, R.string.report_profit_loss_hint)
        lockedRow(financial, R.string.report_balance_sheet, R.string.report_balance_sheet_hint)

        val documents = Sections.section(b.pageBody, getString(R.string.books_section_documents))
        lockedRow(documents, R.string.report_sales_register, R.string.report_sales_register_hint)
        lockedRow(documents, R.string.report_purchase_register, R.string.report_purchase_register_hint)
        lockedRow(documents, R.string.workspace_purchases, R.string.workspace_purchases_hint)
        lockedRow(documents, R.string.workspace_credit_notes, R.string.workspace_credit_notes_hint)
        lockedRow(documents, R.string.workspace_debit_notes, R.string.workspace_debit_notes_hint)

        val tax = Sections.section(b.pageBody, getString(R.string.books_section_tax))
        lockedRow(tax, R.string.report_gstr1, R.string.report_gstr1_hint)
        lockedRow(tax, R.string.report_gstr3b, R.string.report_gstr3b_hint)
        lockedRow(tax, R.string.report_einvoice, R.string.report_einvoice_hint)
    }

    private fun lockedRow(container: android.widget.LinearLayout, title: Int, description: Int) {
        Sections.row(container, R.drawable.ic_lock, getString(title), getString(description)) {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(title)
                .setMessage(getString(description) + "\n\n" + getString(R.string.signin_required_body))
                .setPositiveButton(R.string.close, null)
                .show()
        }
    }
}
