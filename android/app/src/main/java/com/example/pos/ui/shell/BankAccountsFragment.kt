package com.example.pos.ui.shell

import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.text.InputType
import androidx.lifecycle.lifecycleScope
import com.example.pos.R
import com.example.pos.net.PosApi
import com.example.pos.ui.displayName
import com.example.pos.ui.titleCaseOnBlur
import com.example.pos.ui.IndianNumberPolicy
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Company-scoped account directory; balances remain in the bank register report. */
class BankAccountsFragment : BindingFragment<com.example.pos.databinding.FragmentPageBinding>(
    com.example.pos.databinding.FragmentPageBinding::inflate,
) {
    private var loadGeneration = 0
    private var upiBankAccountId: String? = null
    private var cardBankAccountId: String? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        b.header.headerTitle.setText(R.string.bank_accounts_title)
        b.header.headerSubtitle.setText(R.string.bank_accounts_subtitle)
        configurePullToRefresh(b.root) { loadAccounts() }
        loadAccounts()
    }

    private fun loadAccounts() {
        val request = ++loadGeneration
        val companyId = PosApi.currentCompanyId
        val sessionId = PosApi.customerLookupSessionId
        b.pageBody.removeAllViews()
        Sections.loading(
            b.pageBody,
            getString(R.string.bank_accounts_loading_title),
            getString(R.string.bank_accounts_loading),
        )
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val (accountsResult, linksResult) = withContext(Dispatchers.IO) {
                    SuspendFallbackPolicy.captureBoth(
                        first = { PosApi.fetchBankAccounts() },
                        second = { PosApi.fetchBankPaymentLinks() },
                    )
                }
                val accounts = accountsResult.getOrNull()
                val links = linksResult.getOrNull()
                if (!isAdded || request != loadGeneration) return@launch
                if (!BankAccountDisplayPolicy.isCurrentScope(
                        companyId,
                        sessionId,
                        PosApi.currentCompanyId,
                        PosApi.customerLookupSessionId,
                    )
                ) {
                    loadAccounts()
                    return@launch
                }
                b.pageBody.removeAllViews()
                if (accounts == null) {
                    showLoadError()
                } else {
                    upiBankAccountId = links?.upiAccountId
                    cardBankAccountId = links?.cardAccountId
                    b.pageBody.addView(MaterialButton(requireContext()).apply {
                        setText(R.string.bank_accounts_add)
                        setOnClickListener { showCreateAccountDialog() }
                    }, buttonLayout())
                    if (accounts.isEmpty()) {
                        Sections.empty(
                            b.pageBody,
                            R.drawable.ic_nav_books,
                            getString(R.string.dashboard_no_bank_activity_title),
                            getString(R.string.dashboard_no_bank_activity_body),
                        )
                    } else {
                        val rows = Sections.section(b.pageBody, getString(R.string.bank_accounts_title))
                        accounts.forEach { account ->
                            val bankName = account.bankName?.let(::displayName)
                            val maskedNumber = BankAccountDisplayPolicy.maskAccountNumber(account.accountNumber)
                            val subtitle = when {
                                bankName != null && maskedNumber != null -> getString(
                                    R.string.bank_accounts_subtitle_with_number,
                                    bankName,
                                    maskedNumber,
                                )
                                bankName != null -> bankName
                                maskedNumber != null -> maskedNumber
                                else -> getString(R.string.bank_accounts_number_unavailable)
                            }
                            Sections.row(
                                rows,
                                R.drawable.ic_nav_books,
                                displayName(account.accountName),
                                subtitle,
                                getString(if (account.active) R.string.bank_accounts_active else R.string.bank_accounts_inactive),
                                onClick = { showTransactions(account) },
                            )
                        }
                    }
                    val linksRows = Sections.section(b.pageBody, getString(R.string.bank_accounts_payment_links_title))
                    if (links == null) {
                        Sections.row(
                            linksRows, R.drawable.ic_cloud,
                            getString(R.string.bank_accounts_payment_links_title),
                            getString(R.string.bank_accounts_link_error),
                            getString(R.string.company_users_retry),
                            onClick = { loadAccounts() },
                        )
                    } else {
                        listOf("upi", "card").forEach { mode ->
                            val id = if (mode == "upi") upiBankAccountId else cardBankAccountId
                            val label = accounts.firstOrNull { it.id == id }?.accountName
                                ?.let(::displayName) ?: getString(R.string.bank_accounts_not_linked)
                            Sections.row(
                                linksRows,
                                R.drawable.ic_nav_books,
                                getString(if (mode == "upi") R.string.bank_accounts_link_upi else R.string.bank_accounts_link_card),
                                getString(R.string.bank_accounts_link_hint),
                                label,
                                onClick = { showPaymentLinkPicker(mode, accounts, companyId, sessionId) },
                            )
                        }
                    }
                    b.pageBody.addView(MaterialButton(requireContext()).apply {
                        setText(R.string.report_bank_register)
                        setOnClickListener { shell.openBookReport(BookReportKind.BANK_REGISTER) }
                    }, buttonLayout())
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (isAdded && request == loadGeneration) {
                    b.pageBody.removeAllViews()
                    showLoadError()
                }
            } finally {
                if (request == loadGeneration) finishPullToRefresh()
            }
        }
    }

    private fun showCreateAccountDialog() {
        if (!PosApi.signedIn || !PosApi.isAdmin) return
        val context = requireContext()
        val form = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        val name = input(form, getString(R.string.bank_accounts_field_name), InputType.TYPE_CLASS_TEXT)
        val bank = input(form, getString(R.string.bank_accounts_field_bank), InputType.TYPE_CLASS_TEXT)
        name.titleCaseOnBlur()
        val number = input(form, getString(R.string.bank_accounts_field_number), InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)
        val ifsc = input(form, getString(R.string.bank_accounts_field_ifsc), InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS)
        val error = TextView(context).apply { setTextColor(android.graphics.Color.RED) }
        form.addView(error)
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.bank_accounts_add)
            .setView(androidx.core.widget.NestedScrollView(context).apply { addView(form) })
            .setNegativeButton(R.string.close, null)
            .setPositiveButton(R.string.bank_accounts_save, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                error.text = ""
                if (name.text.isNullOrBlank()) {
                    name.error = getString(R.string.bank_accounts_name_required)
                    return@setOnClickListener
                }
                dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).isEnabled = false
                viewLifecycleOwner.lifecycleScope.launch {
                    val result = withContext(Dispatchers.IO) {
                        PosApi.createBankAccount(
                            displayName(name.text?.toString().orEmpty()).trim(), bank.text?.toString().orEmpty(),
                            number.text?.toString().orEmpty(), ifsc.text?.toString().orEmpty(),
                        )
                    }
                    if (!isAdded) return@launch
                    dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).isEnabled = true
                    when (result) {
                        PosApi.WriteResult.Ok -> {
                            dialog.dismiss()
                            Sections.success(b.pageBody, getString(R.string.bank_accounts_created))
                            loadAccounts()
                        }
                        PosApi.WriteResult.NotSignedIn -> error.setText(R.string.finance_session_required)
                        PosApi.WriteResult.NetworkError -> error.setText(R.string.parties_network_error)
                        is PosApi.WriteResult.Rejected -> error.text = result.message
                    }
                }
            }
        }
        dialog.show()
    }

    private fun showPaymentLinkPicker(
        mode: String,
        accounts: List<PosApi.BankAccount>,
        companyId: String?,
        sessionId: String?,
    ) {
        if (!PosApi.signedIn || !PosApi.isAdmin) return
        if (!mayUpdatePaymentLinks(companyId, sessionId)) {
            loadAccounts()
            showWriteError(getString(R.string.bank_accounts_scope_changed))
            return
        }
        val active = accounts.filter { it.active }
        val items = listOf(getString(R.string.bank_accounts_not_linked)) + active.map { displayName(it.accountName) }
        val current = if (mode == "upi") upiBankAccountId else cardBankAccountId
        val selectedIndex = active.indexOfFirst { it.id == current } + 1
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(if (mode == "upi") R.string.bank_accounts_link_upi else R.string.bank_accounts_link_card)
            .setSingleChoiceItems(items.toTypedArray(), selectedIndex) { dialog, which ->
                val chosenId = active.getOrNull(which - 1)?.id
                val newUpi = if (mode == "upi") chosenId else upiBankAccountId
                val newCard = if (mode == "card") chosenId else cardBankAccountId
                if (!mayUpdatePaymentLinks(companyId, sessionId)) {
                    dialog.dismiss()
                    loadAccounts()
                    showWriteError(getString(R.string.bank_accounts_scope_changed))
                    return@setSingleChoiceItems
                }
                dialog.dismiss()
                viewLifecycleOwner.lifecycleScope.launch {
                    val result = withContext(Dispatchers.IO) {
                        if (mayUpdatePaymentLinks(companyId, sessionId)) {
                            PosApi.updateBankPaymentLinks(newUpi, newCard)
                        } else {
                            null
                        }
                    }
                    if (!isAdded) return@launch
                    if (!mayUpdatePaymentLinks(companyId, sessionId)) {
                        loadAccounts()
                        showWriteError(getString(R.string.bank_accounts_scope_changed))
                        return@launch
                    }
                    if (result == null) {
                        loadAccounts()
                        showWriteError(getString(R.string.bank_accounts_scope_changed))
                        return@launch
                    }
                    when (result) {
                        PosApi.WriteResult.Ok -> {
                            upiBankAccountId = newUpi
                            cardBankAccountId = newCard
                            Sections.success(b.pageBody, getString(R.string.bank_accounts_link_saved))
                            loadAccounts()
                        }
                        PosApi.WriteResult.NotSignedIn -> showWriteError(getString(R.string.finance_session_required))
                        PosApi.WriteResult.NetworkError -> showWriteError(getString(R.string.parties_network_error))
                        is PosApi.WriteResult.Rejected -> showWriteError(result.message)
                    }
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showTransactions(account: PosApi.BankAccount) {
        val context = requireContext()
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(8))
        }
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(displayName(account.accountName))
            .setView(androidx.core.widget.NestedScrollView(context).apply {
                configureThinVerticalScrollbar(this)
                addView(content)
            })
            .setPositiveButton(R.string.close, null)
            .create()
        val companyId = PosApi.currentCompanyId
        val sessionId = PosApi.customerLookupSessionId
        var loading = false

        fun loadTransactions() {
            if (loading) return
            loading = true
            content.removeAllViews()
            Sections.loading(
                content,
                getString(R.string.bank_accounts_title),
                getString(R.string.bank_accounts_transactions_loading),
            )
            viewLifecycleOwner.lifecycleScope.launch {
                try {
                    val transactions = withContext(Dispatchers.IO) {
                        BankAccountTransactionsLoadPolicy.load {
                            PosApi.fetchBankAccountTransactions(account.id)
                        }
                    }
                    if (!isAdded || companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId) {
                        dialog.dismiss()
                        return@launch
                    }
                    content.removeAllViews()
                    if (transactions == null) {
                        Sections.empty(
                            content,
                            R.drawable.ic_cloud,
                            getString(R.string.bank_accounts_transactions_error),
                            getString(R.string.parties_network_error),
                        )
                        Sections.row(
                            content,
                            R.drawable.ic_cloud,
                            getString(R.string.company_users_retry),
                            onClick = { loadTransactions() },
                        )
                    } else if (transactions.isEmpty()) {
                        Sections.empty(
                            content,
                            R.drawable.ic_nav_books,
                            getString(R.string.bank_accounts_transactions_empty),
                            getString(R.string.bank_accounts_transactions_empty_body),
                        )
                    } else {
                        transactions.forEach { txn ->
                            val mode = txn.paymentMode?.let { " · ${displayName(it)}" }.orEmpty()
                            Sections.row(
                                content, R.drawable.ic_nav_books,
                                txn.narration.ifBlank { getString(R.string.bank_accounts_transaction) },
                                "${txn.date.take(10)}$mode",
                                IndianNumberPolicy.currencyFromPaise(txn.amountPaise),
                            )
                        }
                    }
                } finally {
                    loading = false
                }
            }
        }

        dialog.show()
        loadTransactions()
    }

    private fun input(parent: LinearLayout, hint: String, type: Int): TextInputEditText {
        val layout = TextInputLayout(requireContext()).apply {
            this.hint = hint
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
        }
        val edit = TextInputEditText(requireContext()).apply { inputType = type }
        layout.addView(edit)
        parent.addView(layout, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(8)
        })
        return edit
    }

    private fun showWriteError(message: String) {
        MaterialAlertDialogBuilder(requireContext())
            .setMessage(message)
            .setPositiveButton(R.string.close, null)
            .show()
    }

    private fun mayUpdatePaymentLinks(companyId: String?, sessionId: String?): Boolean =
        BankAccountDisplayPolicy.mayUpdatePaymentLinks(
            signedIn = PosApi.signedIn,
            isAdmin = PosApi.isAdmin,
            capturedCompanyId = companyId,
            capturedSessionId = sessionId,
            currentCompanyId = PosApi.currentCompanyId,
            currentSessionId = PosApi.customerLookupSessionId,
        )

    private fun buttonLayout() = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        LinearLayout.LayoutParams.WRAP_CONTENT,
    ).apply { setMargins(dp(14), dp(8), dp(14), dp(12)) }

    private fun showLoadError() {
        Sections.empty(
            b.pageBody,
            R.drawable.ic_cloud,
            getString(R.string.bank_accounts_load_failed_title),
            getString(R.string.bank_accounts_load_failed_body),
        )
        b.pageBody.addView(MaterialButton(requireContext()).apply {
            setText(R.string.company_users_retry)
            setOnClickListener { loadAccounts() }
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { setMargins(dp(14), dp(8), dp(14), dp(12)) })
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
