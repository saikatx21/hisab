package com.example.pos.ui.shell

import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.text.InputType
import androidx.lifecycle.lifecycleScope
import com.example.pos.R
import com.example.pos.data.LocalCashBankOperationEntity
import com.example.pos.data.PosDb
import com.example.pos.net.PosApi
import com.example.pos.sync.SyncWorker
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
                val (accountsResult, linksResult, openingStatusResult) = withContext(Dispatchers.IO) {
                    SuspendFallbackPolicy.captureTriple(
                        first = { PosApi.fetchBankAccounts() },
                        second = { PosApi.fetchBankPaymentLinks() },
                        third = { PosApi.fetchOpeningBalances() },
                    )
                }
                val accounts = accountsResult.getOrNull()
                val links = linksResult.getOrNull()
                val openingStatus = openingStatusResult.getOrNull()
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
                    val activeAccounts = accounts.filter { it.active }
                    b.pageBody.addView(MaterialButton(requireContext()).apply {
                        setText(R.string.bank_accounts_cash_transfer)
                        isEnabled = activeAccounts.isNotEmpty()
                        setOnClickListener { showCashBankTransferDialog(activeAccounts) }
                    }, buttonLayout())
                    b.pageBody.addView(MaterialButton(requireContext()).apply {
                        setText(R.string.cash_balance_adjust)
                        isEnabled = PosApi.isAdmin
                        setOnClickListener { showCashCountDialog() }
                    }, buttonLayout())
                    b.pageBody.addView(MaterialButton(requireContext()).apply {
                        setText(
                            when {
                                openingStatus == null -> R.string.opening_balance_status_unavailable
                                openingStatus.cashRecorded -> R.string.cash_opening_balance_recorded
                                else -> R.string.cash_opening_balance_set
                            },
                        )
                        isEnabled = PosApi.isAdmin && openingStatus != null && !openingStatus.cashRecorded
                        setOnClickListener { showOpeningBalanceDialog(null) }
                    }, buttonLayout())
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
                            if (BankAccountDisplayPolicy.canRecordAdjustment(account.active, PosApi.isAdmin)) {
                                b.pageBody.addView(MaterialButton(requireContext()).apply {
                                    setText(R.string.bank_accounts_adjust_balance)
                                    setOnClickListener { showBankAdjustmentDialog(account) }
                                }, buttonLayout())
                            }
                            if (account.active && PosApi.isAdmin) {
                                val openingRecorded = openingStatus?.bankAccountIds?.contains(account.id) == true
                                b.pageBody.addView(MaterialButton(requireContext()).apply {
                                    setText(
                                        when {
                                            openingStatus == null -> R.string.opening_balance_status_unavailable
                                            openingRecorded -> R.string.bank_opening_balance_recorded
                                            else -> R.string.bank_opening_balance_set
                                        },
                                    )
                                    isEnabled = openingStatus != null && !openingRecorded
                                    setOnClickListener { showOpeningBalanceDialog(account) }
                                }, buttonLayout())
                            }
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

    private fun showOpeningBalanceDialog(account: PosApi.BankAccount?) {
        if (!PosApi.signedIn || !PosApi.isAdmin || account?.active == false) return
        val context = requireContext()
        val companyId = PosApi.currentCompanyId
        val sessionId = PosApi.customerLookupSessionId
        val form = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
        }
        val amount = input(
            form, getString(R.string.opening_balance_amount),
            InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL,
        )
        val date = input(form, getString(R.string.opening_balance_date), InputType.TYPE_CLASS_DATETIME)
            .apply { setText(java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kolkata")).toString()) }
        form.addView(TextView(context).apply {
            setTextAppearance(R.style.TextAppearance_Hisab_Label)
            setText(R.string.opening_balance_dialog_note)
        })
        val status = TextView(context).apply { visibility = View.GONE }
        form.addView(status)
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(if (account == null) R.string.cash_opening_balance_title else R.string.bank_opening_balance_title)
            .setView(androidx.core.widget.NestedScrollView(context).apply { addView(form) })
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.bank_accounts_transfer_save, null)
            .create()
        var fingerprint: String? = null
        var retryRef: String? = null
        dialog.setOnShowListener {
            val save = dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
            save.setOnClickListener {
                val amountPaise = com.example.pos.party.PartyTransactionPolicy.amountToPaise(
                    amount.text?.toString().orEmpty(),
                )
                val dateValue = date.text?.toString()?.trim().orEmpty()
                if (amountPaise == null || amountPaise <= 0L ||
                    runCatching { java.time.LocalDate.parse(dateValue) }.isFailure
                ) {
                    status.setText(R.string.opening_balance_invalid)
                    status.visibility = View.VISIBLE
                    return@setOnClickListener
                }
                val nextFingerprint = listOf(account?.id.orEmpty(), amountPaise, dateValue).joinToString("\u0000")
                if (fingerprint != nextFingerprint || retryRef == null) {
                    fingerprint = nextFingerprint
                    retryRef = "opening-${if (account == null) "cash" else "bank-${account.id}"}-${java.util.UUID.randomUUID()}"
                }
                save.isEnabled = false
                status.setText(R.string.opening_balance_saving)
                status.visibility = View.VISIBLE
                viewLifecycleOwner.lifecycleScope.launch {
                    val clientRef = checkNotNull(retryRef)
                    val result = withContext(Dispatchers.IO) {
                        if (account == null) {
                            PosApi.recordCashOpeningBalance(amountPaise, dateValue, clientRef)
                        } else {
                            PosApi.recordBankOpeningBalance(account.id, amountPaise, dateValue, clientRef)
                        }
                    }
                    if (!isAdded || !dialog.isShowing) return@launch
                    if (companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId) {
                        dialog.dismiss()
                        loadAccounts()
                        return@launch
                    }
                    when (result) {
                        PosApi.WriteResult.Ok -> {
                            dialog.dismiss()
                            Sections.success(b.pageBody, getString(R.string.opening_balance_saved))
                            loadAccounts()
                        }
                        PosApi.WriteResult.NotSignedIn -> {
                            status.setText(R.string.finance_session_required)
                            save.isEnabled = true
                        }
                        PosApi.WriteResult.NetworkError -> {
                            status.setText(R.string.opening_balance_network_error)
                            save.isEnabled = true
                        }
                        is PosApi.WriteResult.Rejected -> {
                            status.text = result.message
                            save.isEnabled = true
                        }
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

    private fun showBankAdjustmentDialog(account: PosApi.BankAccount) {
        if (!PosApi.signedIn || !PosApi.isAdmin || !account.active) return
        val context = requireContext()
        val companyId = PosApi.currentCompanyId
        val sessionId = PosApi.customerLookupSessionId
        val form = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
        }
        val kinds = listOf("bank_charge", "interest_received", "unidentified_receipt", "unidentified_debit")
        val kindLabels = listOf(
            getString(R.string.bank_adjustment_charge),
            getString(R.string.bank_adjustment_interest),
            getString(R.string.bank_adjustment_unidentified_receipt),
            getString(R.string.bank_adjustment_unidentified_debit),
        )
        val kindPicker = com.google.android.material.textfield.MaterialAutoCompleteTextView(context).apply {
            setAdapter(android.widget.ArrayAdapter(context, android.R.layout.simple_list_item_1, kindLabels))
            setText(kindLabels.first(), false)
        }
        val kindLayout = TextInputLayout(context).apply {
            hint = getString(R.string.bank_adjustment_type)
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
            addView(kindPicker)
        }
        form.addView(kindLayout)
        val accountPicker = com.google.android.material.textfield.MaterialAutoCompleteTextView(context)
        val contraLayout = TextInputLayout(context).apply {
            hint = getString(R.string.bank_adjustment_ledger)
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
            addView(accountPicker)
        }
        form.addView(contraLayout)
        val amount = input(form, getString(R.string.bank_accounts_transfer_amount), InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        val date = input(form, getString(R.string.bank_accounts_transfer_date), InputType.TYPE_CLASS_DATETIME)
            .apply { setText(java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kolkata")).toString()) }
        val reason = input(form, getString(R.string.bank_adjustment_reason), InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
        val status = TextView(context).apply { visibility = View.GONE }
        form.addView(status)
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.bank_accounts_reconcile_adjustment)
            .setView(androidx.core.widget.NestedScrollView(context).apply { addView(form) })
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.bank_accounts_transfer_save, null)
            .create()
        var accounts: List<PosApi.JournalAccount> = emptyList()
        viewLifecycleOwner.lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) { PosApi.fetchJournalAccounts().orEmpty() }
            if (!isAdded || companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId) return@launch
            accounts = loaded.filter { !it.isGroup && it.code != "1010" }
            accountPicker.setAdapter(android.widget.ArrayAdapter(context, android.R.layout.simple_list_item_1, accounts.map { displayName(it.name) }))
            accounts.firstOrNull()?.let { accountPicker.setText(displayName(it.name), false) }
            if (accounts.isEmpty()) {
                status.setText(R.string.bank_adjustment_no_ledgers)
                status.visibility = View.VISIBLE
            }
        }
        var fingerprint: String? = null
        var retryRef: String? = null
        dialog.setOnShowListener {
            val save = dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
            save.setOnClickListener {
                val index = accounts.indexOfFirst { displayName(it.name) == accountPicker.text?.toString() }
                val ledger = accounts.getOrNull(index)
                val amountPaise = com.example.pos.party.PartyTransactionPolicy.amountToPaise(amount.text?.toString().orEmpty())
                val dateValue = date.text?.toString()?.trim().orEmpty()
                val reasonValue = reason.text?.toString()?.trim().orEmpty()
                val kindIndex = kindLabels.indexOf(kindPicker.text?.toString())
                if (ledger == null || amountPaise == null || amountPaise <= 0L ||
                    runCatching { java.time.LocalDate.parse(dateValue) }.isFailure || reasonValue.isBlank() || kindIndex < 0
                ) {
                    status.setText(R.string.bank_adjustment_invalid)
                    status.visibility = View.VISIBLE
                    return@setOnClickListener
                }
                val selectedKind = kinds[kindIndex]
                val nextFingerprint = listOf(selectedKind, ledger.code, amountPaise, dateValue, reasonValue).joinToString("\u0000")
                if (fingerprint != nextFingerprint || retryRef == null) {
                    fingerprint = nextFingerprint
                    retryRef = "bank-adj-${java.util.UUID.randomUUID()}"
                }
                save.isEnabled = false
                status.setText(R.string.bank_adjustment_saving)
                status.visibility = View.VISIBLE
                viewLifecycleOwner.lifecycleScope.launch {
                    val clientRef = checkNotNull(retryRef)
                    val result = postCashBankOperation(LocalCashBankOperationEntity(
                        scope = companyId.orEmpty(),
                        clientRef = clientRef,
                        operationType = "bank_adjustment",
                        bankAccountId = account.id,
                        kind = selectedKind,
                        amountPaise = amountPaise,
                        txnDate = dateValue,
                        reason = reasonValue,
                        contraAccountCode = ledger.code,
                        createdAtMillis = System.currentTimeMillis(),
                    )) {
                        PosApi.recordBankReconciliationAdjustment(
                            account.id, selectedKind, amountPaise, dateValue, ledger.code,
                            reasonValue, clientRef,
                        )
                    }
                    if (!isAdded || !dialog.isShowing || companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId) return@launch
                    when (result) {
                        PosApi.WriteResult.Ok -> {
                            dialog.dismiss()
                            Sections.success(b.pageBody, getString(R.string.bank_adjustment_saved))
                            loadAccounts()
                        }
                        PosApi.WriteResult.NotSignedIn, PosApi.WriteResult.NetworkError -> {
                            dialog.dismiss()
                            Sections.success(b.pageBody, getString(R.string.cash_bank_saved_pending_sync))
                            loadAccounts()
                        }
                        is PosApi.WriteResult.Rejected -> { status.text = result.message; save.isEnabled = true }
                    }
                }
            }
        }
        dialog.show()
    }

    private fun showCashCountDialog() {
        if (!PosApi.signedIn || !PosApi.isAdmin) return
        val context = requireContext()
        val company = PosApi.currentCompanyId
        val session = PosApi.customerLookupSessionId
        val form = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
        }
        val group = android.widget.RadioGroup(context).apply { orientation = android.widget.RadioGroup.VERTICAL }
        val shortageId = View.generateViewId()
        group.addView(com.google.android.material.radiobutton.MaterialRadioButton(context).apply {
            id = shortageId; setText(R.string.cash_count_shortage); isChecked = true
        })
        val excessId = View.generateViewId()
        group.addView(com.google.android.material.radiobutton.MaterialRadioButton(context).apply {
            id = excessId; setText(R.string.cash_count_excess)
        })
        form.addView(group)
        val amount = input(form, getString(R.string.bank_accounts_transfer_amount), InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        val date = input(form, getString(R.string.bank_accounts_transfer_date), InputType.TYPE_CLASS_DATETIME)
            .apply { setText(java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kolkata")).toString()) }
        val reason = input(form, getString(R.string.cash_count_reason), InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
        val preview = TextView(context).apply {
            setTextAppearance(R.style.TextAppearance_Hisab_Label)
            setText(R.string.cash_count_preview_shortage)
        }
        form.addView(preview)
        group.setOnCheckedChangeListener { _, checked -> preview.setText(
            if (checked == shortageId) R.string.cash_count_preview_shortage else R.string.cash_count_preview_excess,
        ) }
        val status = TextView(context).apply { visibility = View.GONE }
        form.addView(status)
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.cash_count_adjustment)
            .setView(androidx.core.widget.NestedScrollView(context).apply { addView(form) })
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.bank_accounts_transfer_save, null)
            .create()
        var fingerprint: String? = null
        var retryRef: String? = null
        dialog.setOnShowListener {
            val save = dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
            save.setOnClickListener {
                val paise = com.example.pos.party.PartyTransactionPolicy.amountToPaise(amount.text?.toString().orEmpty())
                val dateValue = date.text?.toString()?.trim().orEmpty()
                val reasonValue = reason.text?.toString()?.trim().orEmpty()
                if (paise == null || paise <= 0 || runCatching { java.time.LocalDate.parse(dateValue) }.isFailure || reasonValue.isBlank()) {
                    status.setText(R.string.cash_count_invalid); status.visibility = View.VISIBLE
                    return@setOnClickListener
                }
                val kind = if (group.checkedRadioButtonId == shortageId) "shortage" else "excess"
                val currentFingerprint = listOf(kind, paise, dateValue, reasonValue).joinToString("\u0000")
                if (fingerprint != currentFingerprint || retryRef == null) {
                    fingerprint = currentFingerprint; retryRef = "cash-count-${java.util.UUID.randomUUID()}"
                }
                save.isEnabled = false
                status.setText(R.string.cash_count_saving); status.visibility = View.VISIBLE
                viewLifecycleOwner.lifecycleScope.launch {
                    val clientRef = checkNotNull(retryRef)
                    val result = postCashBankOperation(LocalCashBankOperationEntity(
                        scope = company.orEmpty(),
                        clientRef = clientRef,
                        operationType = "cash_count",
                        kind = kind,
                        amountPaise = paise,
                        txnDate = dateValue,
                        reason = reasonValue,
                        createdAtMillis = System.currentTimeMillis(),
                    )) {
                        PosApi.recordCashCountAdjustment(kind, paise, dateValue, reasonValue, clientRef)
                    }
                    if (!isAdded || !dialog.isShowing || company != PosApi.currentCompanyId || session != PosApi.customerLookupSessionId) return@launch
                    when (result) {
                        PosApi.WriteResult.Ok -> { dialog.dismiss(); Sections.success(b.pageBody, getString(R.string.cash_count_saved)); loadAccounts() }
                        PosApi.WriteResult.NotSignedIn, PosApi.WriteResult.NetworkError -> {
                            dialog.dismiss()
                            Sections.success(b.pageBody, getString(R.string.cash_bank_saved_pending_sync))
                            loadAccounts()
                        }
                        is PosApi.WriteResult.Rejected -> { status.text = result.message; save.isEnabled = true }
                    }
                }
            }
        }
        dialog.show()
    }

    private fun showCashBankTransferDialog(accounts: List<PosApi.BankAccount>) {
        if (!PosApi.signedIn || !PosApi.isAdmin || accounts.isEmpty()) return
        val context = requireContext()
        val companyId = PosApi.currentCompanyId
        val sessionId = PosApi.customerLookupSessionId
        val form = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
        }
        val labels = accounts.map { account ->
            listOfNotNull(
                displayName(account.accountName),
                account.bankName?.let(::displayName)?.takeIf(String::isNotBlank),
                BankAccountDisplayPolicy.maskAccountNumber(account.accountNumber),
            ).joinToString(" · ")
        }
        val accountLayout = TextInputLayout(context).apply {
            hint = getString(R.string.bank_accounts_transfer_account)
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
            endIconMode = TextInputLayout.END_ICON_DROPDOWN_MENU
        }
        val accountPicker = com.google.android.material.textfield.MaterialAutoCompleteTextView(context).apply {
            setAdapter(android.widget.ArrayAdapter(context, android.R.layout.simple_list_item_1, labels))
            setText(labels.first(), false)
            isFocusable = false
            setOnClickListener { showDropDown() }
        }
        accountLayout.addView(accountPicker)
        form.addView(accountLayout, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { bottomMargin = dp(10) })

        val direction = android.widget.RadioGroup(context).apply {
            orientation = android.widget.RadioGroup.VERTICAL
        }
        val cashToBankId = View.generateViewId()
        direction.addView(com.google.android.material.radiobutton.MaterialRadioButton(context).apply {
            id = cashToBankId
            setText(R.string.bank_accounts_cash_to_bank)
            isChecked = true
            minHeight = dp(48)
        })
        val bankToCashId = View.generateViewId()
        direction.addView(com.google.android.material.radiobutton.MaterialRadioButton(context).apply {
            id = bankToCashId
            setText(R.string.bank_accounts_bank_to_cash)
            minHeight = dp(48)
        })
        form.addView(direction)
        val amount = input(
            form,
            getString(R.string.bank_accounts_transfer_amount),
            InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL,
        )
        val date = input(form, getString(R.string.bank_accounts_transfer_date), InputType.TYPE_CLASS_DATETIME)
            .apply { setText(java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kolkata")).toString()) }
        val narration = input(
            form,
            getString(R.string.bank_accounts_transfer_narration),
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES,
        )
        val status = TextView(context).apply {
            setTextAppearance(R.style.TextAppearance_Hisab_Label)
            setTextColor(com.google.android.material.color.MaterialColors.getColor(
                context, com.google.android.material.R.attr.colorError, "colorError",
            ))
            visibility = View.GONE
        }
        form.addView(status)
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.bank_accounts_cash_transfer)
            .setView(androidx.core.widget.NestedScrollView(context).apply { addView(form) })
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.bank_accounts_transfer_save, null)
            .create()
        var retryFingerprint: String? = null
        var retryClientRef: String? = null
        dialog.setOnShowListener {
            val save = dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
            save.setOnClickListener {
                val accountIndex = labels.indexOf(accountPicker.text?.toString())
                val account = accounts.getOrNull(accountIndex)
                val amountPaise = com.example.pos.party.PartyTransactionPolicy.amountToPaise(
                    amount.text?.toString().orEmpty(),
                )
                val dateValue = date.text?.toString()?.trim().orEmpty()
                val narrationValue = narration.text?.toString().orEmpty().trim()
                val validDate = runCatching { java.time.LocalDate.parse(dateValue) }.isSuccess
                if (account == null || amountPaise == null || amountPaise <= 0L || !validDate || narrationValue.length > 500) {
                    status.setText(R.string.bank_accounts_transfer_invalid)
                    status.visibility = View.VISIBLE
                    return@setOnClickListener
                }
                if (companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId) {
                    dialog.dismiss()
                    loadAccounts()
                    return@setOnClickListener
                }
                save.isEnabled = false
                status.setText(R.string.bank_accounts_transfer_saving)
                status.setTextColor(com.google.android.material.color.MaterialColors.getColor(
                    context, com.google.android.material.R.attr.colorOnSurfaceVariant, "colorOnSurfaceVariant",
                ))
                status.visibility = View.VISIBLE
                val kind = if (direction.checkedRadioButtonId == cashToBankId) "deposit" else "withdrawal"
                val fingerprint = listOf(account.id, kind, amountPaise.toString(), dateValue, narrationValue).joinToString("\u0000")
                if (fingerprint != retryFingerprint || retryClientRef == null) {
                    retryFingerprint = fingerprint
                    retryClientRef = "cash-bank-${java.util.UUID.randomUUID()}"
                }
                viewLifecycleOwner.lifecycleScope.launch {
                    val clientRef = checkNotNull(retryClientRef)
                    val result = postCashBankOperation(LocalCashBankOperationEntity(
                        scope = companyId.orEmpty(),
                        clientRef = clientRef,
                        operationType = "cash_bank_transfer",
                        bankAccountId = account.id,
                        kind = kind,
                        amountPaise = amountPaise,
                        txnDate = dateValue,
                        reason = narrationValue.ifBlank { getString(R.string.bank_accounts_cash_transfer) },
                        narration = narrationValue,
                        createdAtMillis = System.currentTimeMillis(),
                    )) {
                        PosApi.recordBankCashTransfer(
                            bankAccountId = account.id,
                            kind = kind,
                            amountPaise = amountPaise,
                            date = dateValue,
                            narration = narrationValue,
                            clientRef = clientRef,
                        )
                    }
                    if (!isAdded || !dialog.isShowing) return@launch
                    if (companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId) {
                        dialog.dismiss()
                        loadAccounts()
                        return@launch
                    }
                    when (result) {
                        PosApi.WriteResult.Ok -> {
                            retryFingerprint = null
                            retryClientRef = null
                            dialog.dismiss()
                            Sections.success(b.pageBody, getString(R.string.bank_accounts_transfer_saved))
                            loadAccounts()
                        }
                        PosApi.WriteResult.NotSignedIn, PosApi.WriteResult.NetworkError -> {
                            retryFingerprint = null
                            retryClientRef = null
                            dialog.dismiss()
                            Sections.success(b.pageBody, getString(R.string.cash_bank_saved_pending_sync))
                            loadAccounts()
                        }
                        is PosApi.WriteResult.Rejected -> {
                            status.text = result.message
                            save.isEnabled = true
                        }
                    }
                }
            }
        }
        dialog.show()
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

    private suspend fun postCashBankOperation(
        operation: LocalCashBankOperationEntity,
        post: () -> PosApi.WriteResult,
    ): PosApi.WriteResult {
        val appContext = requireContext().applicationContext
        return withContext(Dispatchers.IO) {
            val dao = PosDb.get(appContext).dao()
            dao.enqueueLocalCashBankOperation(operation)
            val saved = dao.localCashBankOperation(operation.scope, operation.clientRef)
                ?: return@withContext PosApi.WriteResult.Rejected(500, "Cash/bank operation could not be saved locally")
            val samePayload = saved.operationType == operation.operationType &&
                saved.bankAccountId == operation.bankAccountId && saved.kind == operation.kind &&
                saved.amountPaise == operation.amountPaise && saved.txnDate == operation.txnDate &&
                saved.reason == operation.reason && saved.contraAccountCode == operation.contraAccountCode &&
                saved.narration == operation.narration
            if (!samePayload) return@withContext PosApi.WriteResult.Rejected(409, "This retry reference belongs to a different operation")
            if (saved.state == "synced") return@withContext PosApi.WriteResult.Ok
            if (saved.state == "rejected") return@withContext PosApi.WriteResult.Rejected(409, saved.lastError ?: "This operation was rejected")
            dao.startLocalCashBankOperationAttempt(operation.scope, operation.clientRef)
            val result = post()
            when (result) {
                PosApi.WriteResult.Ok -> dao.markLocalCashBankOperationSynced(
                    operation.scope, operation.clientRef, System.currentTimeMillis(),
                )
                PosApi.WriteResult.NetworkError -> {
                    dao.recordLocalCashBankOperationError(operation.scope, operation.clientRef, "Worker network error")
                    SyncWorker.enqueueNow(appContext)
                }
                PosApi.WriteResult.NotSignedIn -> {
                    dao.recordLocalCashBankOperationError(operation.scope, operation.clientRef, "Admin session unavailable")
                    SyncWorker.enqueueNow(appContext)
                }
                is PosApi.WriteResult.Rejected -> dao.rejectLocalCashBankOperation(
                    operation.scope, operation.clientRef, "Worker ${result.code}: ${result.message}".take(500),
                )
            }
            result
        }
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
