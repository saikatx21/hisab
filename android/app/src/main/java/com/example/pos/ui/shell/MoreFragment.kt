package com.example.pos.ui.shell

import android.os.Bundle
import android.net.Uri
import android.text.InputFilter
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ImageView
import android.widget.TextView
import android.widget.Spinner
import android.widget.ArrayAdapter
import android.widget.Toast
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import androidx.core.view.isVisible
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import androidx.room.withTransaction
import androidx.activity.result.contract.ActivityResultContracts
import com.example.pos.BuildConfig
import com.example.pos.R
import com.example.pos.auth.SessionAuthPolicy
import com.example.pos.databinding.DialogLoginBinding
import com.example.pos.databinding.DialogCompanyCreateBinding
import com.example.pos.databinding.DialogPartyAccessBinding
import com.example.pos.databinding.DialogUpiSettingsBinding
import com.example.pos.databinding.FragmentPageBinding
import com.example.pos.databinding.ViewDashboardSnapshotBinding
import com.example.pos.data.PosDb
import com.example.pos.data.CompanyBackupPdf
import com.example.pos.data.CompanyExportBlockReason
import com.example.pos.data.companyExportBlockReason
import com.example.pos.net.PosApi
import com.example.pos.sync.SyncWorker
import com.example.pos.ui.ThemeDialog
import com.example.pos.ui.IndianDatePolicy
import com.example.pos.ui.IndianNumberPolicy
import com.example.pos.ui.displayName
import com.example.pos.ui.titleCaseOnBlur
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.card.MaterialCardView
import com.google.android.material.tabs.TabLayout
import com.google.android.material.color.MaterialColors
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Menu hub for company, reports, utilities, settings, and app information. */
class MoreFragment : BindingFragment<FragmentPageBinding>(FragmentPageBinding::inflate) {

    private var merchantUpiVpa: String? = null
    private var companyProfile: PosApi.CompanyProfile? = null
    private var deviceSnapshotBinding: ViewDashboardSnapshotBinding? = null
    private var deviceSnapshotGeneration = 0L
    private var pendingCompanyExport: ByteArray? = null
    private val jsonExportDestinationLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null) pendingCompanyExport = null else saveCompanyExport(uri)
    }
    private val excelExportDestinationLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/vnd.ms-excel"),
    ) { uri ->
        if (uri == null) pendingCompanyExport = null else saveCompanyExport(uri)
    }
    private val pdfExportDestinationLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/pdf"),
    ) { uri ->
        if (uri == null) pendingCompanyExport = null else saveCompanyExport(uri)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        b.header.headerTitle.setText(R.string.more_title)
        b.header.headerSubtitle.setText(R.string.more_subtitle)
        render()
        loadCompanyProfile()
    }

    /** Rebuild the page body so the account row reflects the current state. */
    private fun render() {
        b.pageBody.removeAllViews()

        val themeManager = shell.themeManager
        val user = (PosApi.currentDisplayName ?: PosApi.currentUsername)?.let(::displayName)

        val business = Sections.section(b.pageBody, getString(R.string.more_group_business))
        Sections.row(
            business,
            R.drawable.ic_cloud,
            companyProfile?.legalName?.takeIf { it.isNotBlank() }?.let(::displayName)
                ?: getString(R.string.company_title),
            companyProfile?.let {
                it.companyCode?.let { code -> "Company code · $code" }
                    ?: getString(R.string.company_loading)
            } ?: if (PosApi.signedIn) getString(R.string.company_loading)
            else getString(R.string.company_signed_out),
        ) { showCompanyProfile() }
        if (PosApi.signedIn && PosApi.currentRole == "owner") {
            Sections.row(
                business,
                R.drawable.ic_lock,
                getString(R.string.company_delete_title),
                getString(R.string.company_delete_subtitle),
            ) { showDeleteCompanyDialog() }
        }
        Sections.row(
            business,
            R.drawable.ic_nav_sell,
            getString(R.string.report_sales_register),
            getString(R.string.report_sales_register_hint),
        ) { shell.openBookReport(BookReportKind.SALES_REGISTER) }
        Sections.row(
            business,
            R.drawable.ic_nav_books,
            getString(R.string.report_purchase_register),
            getString(R.string.report_purchase_register_hint),
        ) { shell.openBookReport(BookReportKind.PURCHASE_REGISTER) }
        Sections.row(
            business,
            R.drawable.ic_nav_books,
            getString(R.string.report_expense_summary),
            getString(R.string.report_expense_summary_hint),
        ) { shell.openBookReport(BookReportKind.EXPENSE_SUMMARY) }
        if (PosApi.signedIn && PosApi.isAdmin) {
            Sections.row(
                business,
                R.drawable.ic_nav_books,
                getString(R.string.report_other_income),
                getString(R.string.business_other_income_subtitle),
            ) { showOtherIncomeTransactions() }
            Sections.row(
                business,
                R.drawable.ic_nav_books,
                getString(R.string.expense_categories_title),
                getString(R.string.expense_categories_subtitle),
            ) { showExpenseCategories() }
        }
        Sections.row(
            business,
            R.drawable.ic_nav_stock,
            getString(R.string.report_stock_summary),
            getString(R.string.report_stock_summary_hint),
        ) { shell.openBookReport(BookReportKind.STOCK_SUMMARY) }
        if (PosApi.signedIn) {
            Sections.row(
                business,
                R.drawable.ic_nav_stock,
                getString(R.string.godown_management_title),
                getString(R.string.godown_management_subtitle),
            ) { showStockLocations() }
        }
        Sections.row(
            business,
            R.drawable.ic_nav_stock,
            getString(R.string.services_title),
            getString(R.string.services_subtitle),
        ) { shell.openServices() }
        Sections.row(
            business,
            R.drawable.ic_nav_books,
            getString(R.string.more_reports_title),
            getString(R.string.more_reports_subtitle),
        ) { shell.navigateTo(ShellDestination.BOOKS) }

        val cash = Sections.section(b.pageBody, getString(R.string.more_group_cash_bank))
        val vpa = merchantUpiVpa
        Sections.row(
            cash,
            R.drawable.ic_cloud,
            getString(R.string.business_upi_title),
            if (!vpa.isNullOrBlank()) getString(R.string.business_upi_subtitle_set, vpa)
            else getString(R.string.business_upi_subtitle_unset),
        ) { showUpiSettings() }
        Sections.row(
            cash,
            R.drawable.ic_nav_books,
            getString(R.string.report_cash_book),
            getString(R.string.report_cash_book_hint),
        ) { shell.openBookReport(BookReportKind.CASH_BOOK) }
        Sections.row(
            cash,
            R.drawable.ic_nav_books,
            getString(R.string.report_bank_register),
            getString(R.string.report_bank_register_hint),
        ) { shell.openBookReport(BookReportKind.BANK_REGISTER) }
        if (PosApi.signedIn && PosApi.isAdmin) {
            Sections.row(
                cash,
                R.drawable.ic_nav_books,
                getString(R.string.bank_accounts_title),
                getString(R.string.bank_accounts_subtitle),
            ) { shell.openBankAccounts() }
            Sections.row(
                cash,
                R.drawable.ic_nav_books,
                getString(R.string.report_loan_accounts),
                getString(R.string.business_loan_accounts_subtitle),
            ) {
                showLoanAccounts()
            }
            Sections.row(
                cash,
                R.drawable.ic_nav_books,
                getString(R.string.report_fixed_assets),
                getString(R.string.business_fixed_assets_subtitle),
            ) {
                showFixedAssets()
            }
        }
        Sections.row(
            cash,
            R.drawable.ic_nav_books,
            getString(R.string.report_loan_summary),
            getString(R.string.report_loan_summary_hint),
        ) { shell.openBookReport(BookReportKind.LOAN_SUMMARY) }
        Sections.row(
            cash,
            R.drawable.ic_nav_books,
            getString(R.string.report_fixed_asset_register),
            getString(R.string.report_fixed_asset_register_hint),
        ) { shell.openBookReport(BookReportKind.FIXED_ASSET_REGISTER) }

        val data = Sections.section(b.pageBody, getString(R.string.more_group_important_utilities))
        if (PosApi.signedIn) {
            Sections.row(
                data,
                R.drawable.ic_cloud,
                getString(R.string.firm_switch_title),
                getString(R.string.firm_switch_subtitle),
            ) { showFirmSwitcher() }
            Sections.row(
                data,
                R.drawable.ic_cloud,
                getString(R.string.sync_queue_title),
                getString(R.string.sync_status_content_description),
            ) { shell.openSalesQueue() }
        }
        Sections.row(
            data,
            R.drawable.ic_cloud,
            getString(R.string.more_server),
            getString(
                if (PosApi.configured) R.string.more_server_configured
                else R.string.more_server_not_configured
            ),
        ) { showConnectionDetails() }

        val snapshot = ViewDashboardSnapshotBinding.inflate(layoutInflater, b.pageBody, false)
        deviceSnapshotBinding = snapshot
        data.addView(snapshot.root)
        snapshot.snapshotCachedMetric.setOnClickListener { shell.navigateTo(ShellDestination.STOCK) }
        snapshot.snapshotPendingMetric.setOnClickListener { shell.openSalesQueue() }
        snapshot.snapshotRejectedMetric.setOnClickListener { shell.openSalesQueue() }
        loadDeviceSnapshot(snapshot)

        if (PosApi.signedIn) {
            if (PosApi.isAdmin) {
                Sections.row(
                    data,
                    R.drawable.ic_cloud,
                    getString(R.string.company_export_title),
                    getString(R.string.company_export_subtitle),
                ) { prepareCompanyExport() }
            }
        }

        val others = Sections.section(b.pageBody, getString(R.string.more_group_others))
        Sections.row(
            others,
            R.drawable.ic_info,
            getString(R.string.app_name),
            getString(R.string.more_version, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE),
        )

        val settings = Sections.section(b.pageBody, getString(R.string.more_group_settings))
        val settingsSearch = TextInputLayout(requireContext()).apply {
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
            hint = getString(R.string.settings_search_hint)
            endIconMode = TextInputLayout.END_ICON_CLEAR_TEXT
        }
        settingsSearch.addView(TextInputEditText(settingsSearch.context).apply {
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT
        })
        settings.addView(settingsSearch, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { setMargins(dp(12), dp(8), dp(12), dp(8)) })
        val settingsEmpty = TextView(requireContext()).apply {
            text = getString(R.string.settings_search_empty)
            setTextAppearance(R.style.TextAppearance_Hisab_Label)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            visibility = View.GONE
        }
        settings.addView(settingsEmpty)
        val settingsRows = mutableListOf<Triple<View, View?, Pair<String, String>>>()

        fun addSearchableSetting(icon: Int, title: Int, description: String, action: () -> Unit) {
            val before = settings.childCount
            val row = Sections.row(settings, icon, getString(title), description, onClick = action)
            val divider = if (settings.childCount == before + 2) settings.getChildAt(before) else null
            settingsRows += Triple(row.root, divider, getString(title) to description)
        }

        addSearchableSetting(
            R.drawable.ic_palette,
            R.string.settings_general,
            themeManager.getThemeDisplayName(themeManager.themeMode),
        ) { ThemeDialog(requireContext(), themeManager).show() }
        if (PosApi.signedIn) {
            addSearchableSetting(
                R.drawable.ic_cloud,
                R.string.settings_transaction,
                getString(R.string.invoice_numbering_subtitle),
            ) { openTransactionSettings() }
        }
        addSearchableSetting(
            R.drawable.ic_lock,
            R.string.settings_account,
            if (user != null) getString(R.string.login_signed_in, user, "session")
            else getString(R.string.login_signed_out),
        ) { if (user != null) confirmSignOut() else showLogin() }
        if (user != null) {
            addSearchableSetting(
                R.drawable.ic_lock,
                R.string.two_factor_title,
                getString(R.string.two_factor_subtitle),
            ) { showTotpSetup() }
        }
        if (PosApi.signedIn) {
            if (PosApi.isAdmin) {
                addSearchableSetting(
                    R.drawable.ic_nav_books,
                    R.string.settings_invoice_print,
                    getString(R.string.settings_invoice_print_description),
                ) { showBillFormatSettings() }
                addSearchableSetting(
                    R.drawable.ic_people,
                    R.string.settings_user_management,
                    getString(R.string.settings_user_management_description),
                ) { showCompanyUsers() }
            }
            addSearchableSetting(
                R.drawable.ic_cloud,
                R.string.settings_party,
                getString(R.string.settings_party_description),
            ) { shell.openParties() }
            addSearchableSetting(
                R.drawable.ic_nav_stock,
                R.string.settings_item,
                getString(R.string.settings_item_description),
            ) { shell.navigateTo(ShellDestination.STOCK) }
            if (PosApi.isAdmin) {
                addSearchableSetting(
                    R.drawable.ic_lock,
                    R.string.recycle_bin_title,
                    getString(R.string.recycle_bin_subtitle),
                ) { showRecycleBin() }
            }
        }
        settingsSearch.editText?.doAfterTextChanged { editable ->
            val query = editable?.toString().orEmpty()
            var visibleCount = 0
            settingsRows.forEach { (row, divider, searchable) ->
                val visible = SettingsSearchPolicy.matches(query, searchable.first, searchable.second)
                row.isVisible = visible
                divider?.isVisible = visible
                if (visible) visibleCount++
            }
            settingsEmpty.isVisible = visibleCount == 0
        }

    }

    private fun loadDeviceSnapshot(snapshot: ViewDashboardSnapshotBinding) {
        val request = ++deviceSnapshotGeneration
        with(snapshot) {
            snapshotProgress.isVisible = true
            snapshotLoading.isVisible = true
            snapshotMetrics.isVisible = false
            snapshotEmpty.root.isVisible = false
        }
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val context = requireContext()
                val result = withContext(Dispatchers.IO) {
                    PosDb.switchCatalogScope(context, PosApi.currentCompanyId)
                    val db = PosDb.get(context)
                    db.withTransaction {
                        val dao = db.dao()
                        Triple(dao.products().size, dao.pendingCount(), dao.failedCount())
                    }
                }
                if (!isAdded || deviceSnapshotBinding !== snapshot || request != deviceSnapshotGeneration) return@launch
                with(snapshot) {
                    snapshotProgress.isVisible = false
                    snapshotLoading.isVisible = false
                    snapshotEmpty.root.isVisible = false
                    snapshotMetrics.isVisible = true
                    snapshotCachedValue.text = result.first.toString()
                    snapshotPendingValue.text = result.second.toString()
                    snapshotRejectedValue.text = result.third.toString()
                    snapshotCachedMetric.contentDescription = getString(R.string.home_snapshot_cached_content_description, result.first)
                    snapshotPendingMetric.contentDescription = getString(R.string.home_snapshot_pending_content_description, result.second)
                    snapshotRejectedMetric.contentDescription = getString(R.string.home_snapshot_rejected_content_description, result.third)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!isAdded || deviceSnapshotBinding !== snapshot || request != deviceSnapshotGeneration) return@launch
                with(snapshot) {
                    snapshotProgress.isVisible = false
                    snapshotLoading.isVisible = false
                    snapshotMetrics.isVisible = false
                    snapshotEmpty.emptyIcon.setImageResource(R.drawable.ic_info)
                    snapshotEmpty.emptyTitle.setText(R.string.home_snapshot_error_title)
                    snapshotEmpty.emptyBody.setText(R.string.home_snapshot_error_body)
                    snapshotEmpty.root.isVisible = true
                }
            }
        }
    }

    override fun onDestroyView() {
        deviceSnapshotGeneration++
        deviceSnapshotBinding = null
        super.onDestroyView()
    }

    private fun prepareCompanyExport() {
        val context = requireContext()
        viewLifecycleOwner.lifecycleScope.launch {
            val queueState = withContext(Dispatchers.IO) {
                val dao = PosDb.get(context).dao()
                dao.pendingCount() to dao.failedCount()
            }
            when (companyExportBlockReason(
                signedIn = PosApi.signedIn,
                isAdmin = PosApi.isAdmin,
                pendingSales = queueState.first,
                failedSales = queueState.second,
            )) {
                CompanyExportBlockReason.SIGN_IN_REQUIRED -> showCompanyExportMessage(R.string.company_export_signin_required)
                CompanyExportBlockReason.ADMIN_REQUIRED -> showCompanyExportMessage(R.string.company_export_admin_required)
                CompanyExportBlockReason.PENDING_SALES -> showCompanyExportMessage(R.string.company_export_pending_sales)
                CompanyExportBlockReason.FAILED_SALES -> showCompanyExportMessage(R.string.company_export_failed_sales)
                null -> chooseCompanyExportFormat()
            }
        }
    }

    private fun chooseCompanyExportFormat() {
        val labels = arrayOf(
            getString(R.string.company_export_json),
            getString(R.string.company_export_excel),
            getString(R.string.company_export_pdf),
        )
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.company_export_choose_format)
            .setItems(labels) { _, index ->
                val formats = listOf("json", "xls", "pdf")
                confirmCompanyExport(formats[index])
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun confirmCompanyExport(format: String) {
        val message = buildString {
            append(getString(R.string.company_export_confirm_body))
            if (format == "xls") {
                append("\n\n")
                append(getString(R.string.company_export_excel_limit_note))
            }
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.company_export_title)
            .setMessage(message)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.company_export_continue) { _, _ -> downloadCompanyExport(format) }
            .show()
    }

    private fun downloadCompanyExport(format: String) {
        val context = requireContext()
        val progress = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.company_export_title)
            .setMessage(R.string.company_export_loading)
            .setCancelable(false)
            .create()
        progress.show()
        viewLifecycleOwner.lifecycleScope.launch {
            val backup = withContext(Dispatchers.IO) {
                when (format) {
                    "xls" -> PosApi.fetchCompanyExportXls()
                    "pdf" -> PosApi.fetchCompanyExport()?.let(CompanyBackupPdf::render)
                    else -> PosApi.fetchCompanyExport()?.toByteArray(Charsets.UTF_8)
                }
            }
            if (!isAdded) return@launch
            progress.dismiss()
            if (backup == null) {
                showCompanyExportMessage(R.string.company_export_download_failed)
                return@launch
            }
            pendingCompanyExport = backup
            val fileName = "hisab-company-backup.${format}"
            val launchPicker = {
                when (format) {
                    "xls" -> excelExportDestinationLauncher.launch(fileName)
                    "pdf" -> pdfExportDestinationLauncher.launch(fileName)
                    else -> jsonExportDestinationLauncher.launch(fileName)
                }
            }
            val shellActivity = activity as? ShellActivity
            if (shellActivity == null) launchPicker() else shellActivity.launchDocumentPicker(launchPicker)
        }
    }

    private fun saveCompanyExport(uri: Uri) {
        val payload = pendingCompanyExport ?: return
        pendingCompanyExport = null
        val resolver = requireContext().contentResolver
        viewLifecycleOwner.lifecycleScope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching {
                    resolver.openOutputStream(uri, "w")?.use { it.write(payload) }
                        ?: error("Could not open the selected file")
                }.isSuccess
            }
            if (!isAdded) return@launch
            if (saved) {
                Sections.success(b.root, getString(R.string.company_export_saved))
            } else {
                showCompanyExportMessage(R.string.company_export_save_failed)
            }
        }
    }

    private fun showCompanyExportMessage(message: Int) {
        if (!isAdded) return
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.company_export_title)
            .setMessage(message)
            .setPositiveButton(R.string.close, null)
            .show()
    }

    private fun showLogin() {
        if (!PosApi.configured) {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.login_title)
                .setMessage(R.string.login_not_configured)
                .setPositiveButton(R.string.close, null)
                .show()
            return
        }
        val content = DialogLoginBinding.inflate(layoutInflater)
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.login_title)
            .setView(content.root)
            .setPositiveButton(R.string.login_action, null) // set below to keep open on error
            .setNeutralButton(R.string.login_register_action, null) // set below (register)
            .setNegativeButton(R.string.close, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val companyCode = content.loginCompanyCode.text?.toString()?.trim().orEmpty()
                val username = content.loginUsername.text?.toString()?.trim().orEmpty()
                val password = content.loginPassword.text?.toString().orEmpty()
                val problem = SessionAuthPolicy.validateCompanyCode(companyCode)
                    ?: SessionAuthPolicy.validate(username, password)
                if (problem != null) {
                    content.loginStatus.visibility = View.VISIBLE
                    content.loginStatus.text = problem
                    return@setOnClickListener
                }
                content.loginStatus.visibility = View.VISIBLE
                content.loginStatus.setText(R.string.login_in_progress)
                viewLifecycleOwner.lifecycleScope.launch {
                    when (val result = withContext(Dispatchers.IO) {
                        PosApi.login(companyCode, username, password)
                    }) {
                        is PosApi.LoginResult.SignedIn -> {
                            Sections.success(b.root, getString(R.string.login_success, result.session.username))
                            dialog.dismiss()
                            onCompanyChanged(result.session.companyId)
                        }
                        is PosApi.LoginResult.Challenge -> {
                            dialog.dismiss()
                            showSecondFactor(result)
                        }
                        PosApi.LoginResult.Failed -> {
                            val message = PosApi.lastLoginError
                                ?: getString(R.string.login_failed)
                            content.loginStatus.setText(message)
                        }
                    }
                }
            }
            // Company creation has a separate form because the server requires a
            // legal name and returns the first owner session immediately.
            dialog.getButton(android.app.AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                dialog.dismiss()
                showSignupChoice()
            }
        }
        dialog.show()
    }

    /**
     * Second step of a person-level login. No session exists until the server
     * accepts the authenticator code, an emailed code, or a recovery code.
     */
    private fun showSecondFactor(challenge: PosApi.LoginResult.Challenge) {
        val context = requireContext()
        var current = challenge
        val input = TextInputLayout(context).apply {
            hint = getString(
                if (current.factor == SessionAuthPolicy.LoginFactor.EMAIL) {
                    R.string.second_factor_email_hint
                } else {
                    R.string.second_factor_totp_hint
                },
            )
        }
        val field = TextInputEditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            filters = arrayOf(InputFilter.LengthFilter(12))
            isSingleLine = true
            minHeight = context.dp(52)
        }
        input.addView(field)
        val status = securityStatus(context)
        val body = dialogSecurityTile(
            context,
            getString(R.string.second_factor_tile_heading),
            getString(R.string.second_factor_tile_description),
            input,
            status,
        )
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.second_factor_title)
            .setView(body)
            .setPositiveButton(R.string.login_action, null)
            .setNegativeButton(R.string.close, null)
            .create()
        if (challenge.factor == SessionAuthPolicy.LoginFactor.TOTP) {
            dialog.setButton(android.app.AlertDialog.BUTTON_NEUTRAL, getString(R.string.second_factor_email_action)) { _, _ ->
                viewLifecycleOwner.lifecycleScope.launch {
                    val next = withContext(Dispatchers.IO) { PosApi.requestEmailCode(current.challengeId) }
                    if (next != null) {
                        current = PosApi.LoginResult.Challenge(
                            next, SessionAuthPolicy.LoginFactor.EMAIL, listOf("email_otp"),
                        )
                        input.hint = getString(R.string.second_factor_email_hint)
                        status.setText(R.string.second_factor_email_sent)
                    } else {
                        status.setText(PosApi.lastLoginError ?: getString(R.string.login_failed))
                    }
                }
            }
        }
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val raw = field.text?.toString()?.trim().orEmpty()
                val sixDigit = SessionAuthPolicy.verificationCode(raw)
                if (sixDigit == null && raw.length < 6) {
                    status.setText(
                        if (current.factor == SessionAuthPolicy.LoginFactor.EMAIL) {
                            R.string.second_factor_email_invalid
                        } else {
                            R.string.second_factor_totp_invalid
                        },
                    )
                    return@setOnClickListener
                }
                status.setText(R.string.login_in_progress)
                viewLifecycleOwner.lifecycleScope.launch {
                    val session = withContext(Dispatchers.IO) {
                        if (sixDigit != null) PosApi.verifyLogin(current.challengeId, sixDigit)
                        else PosApi.verifyRecovery(current.challengeId, raw)
                    }
                    if (session == null) {
                        status.setText(
                            if (current.factor == SessionAuthPolicy.LoginFactor.EMAIL) {
                                R.string.second_factor_email_invalid
                            } else {
                                R.string.second_factor_totp_invalid
                            },
                        )
                    } else {
                        dialog.dismiss()
                        Sections.success(b.root, getString(R.string.login_success, session.username))
                        onCompanyChanged(session.companyId)
                    }
                }
            }
        }
        dialog.show()
    }

    /** Enroll an authenticator app; the recovery codes are shown exactly once. */
    private fun showTotpSetup() {
        val context = requireContext()
        val input = TextInputLayout(context).apply { hint = getString(R.string.login_password_hint) }
        val password = TextInputEditText(context).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            minHeight = context.dp(52)
        }
        input.addView(password)
        val body = dialogSecurityTile(
            context,
            getString(R.string.two_factor_setup_tile_heading),
            getString(R.string.two_factor_tile_description),
            TextView(context).apply {
                setText(R.string.two_factor_password_prompt)
                setTextAppearance(R.style.TextAppearance_Hisab_Body)
            },
            input,
        )
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.two_factor_title)
            .setView(body)
            .setPositiveButton(R.string.login_action) { dialog, _ ->
                // Read the field before the dialog closes. The request runs on
                // Dispatchers.IO after Android detaches the dialog's view tree.
                val enteredPassword = password.text?.toString().orEmpty()
                dialog.dismiss()
                viewLifecycleOwner.lifecycleScope.launch {
                    val enrollment = withContext(Dispatchers.IO) {
                        PosApi.startTotp(enteredPassword)
                    }
                    if (enrollment.enrollment == null) {
                        Toast.makeText(
                            requireContext(),
                            enrollment.error ?: getString(R.string.login_failed),
                            Toast.LENGTH_LONG,
                        ).show()
                    } else {
                        showTotpConfirm(enrollment.enrollment)
                    }
                }
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun showTotpConfirm(enrollment: PosApi.TotpEnrollment) {
        val context = requireContext()
        val input = TextInputLayout(context).apply { hint = getString(R.string.second_factor_totp_hint) }
        val field = TextInputEditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            filters = arrayOf(InputFilter.LengthFilter(6))
        }
        input.addView(field)
        val status = securityStatus(context)
        val secret = TextView(context).apply {
            text = getString(R.string.two_factor_secret_value, enrollment.secret)
            setTextIsSelectable(true)
            setTextAppearance(R.style.TextAppearance_Hisab_Title)
            setPadding(context.dp(12), context.dp(12), context.dp(12), context.dp(12))
            background = context.getDrawable(R.drawable.panel_background)
        }
        val body = dialogSecurityTile(
            context,
            getString(R.string.two_factor_confirm_tile_heading),
            getString(R.string.two_factor_secret_caption),
            secret,
            input,
            status,
        )
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.two_factor_title)
            .setView(body)
            .setPositiveButton(R.string.login_action, null)
            .setNegativeButton(R.string.close, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val code = SessionAuthPolicy.verificationCode(field.text?.toString().orEmpty())
                if (code == null) {
                    status.setText(R.string.second_factor_totp_invalid)
                    return@setOnClickListener
                }
                status.setText(R.string.login_in_progress)
                viewLifecycleOwner.lifecycleScope.launch {
                    val codes = withContext(Dispatchers.IO) { PosApi.confirmTotp(code) }
                    if (codes == null) {
                        status.setText(PosApi.lastLoginError ?: getString(R.string.second_factor_totp_invalid))
                    } else {
                        dialog.dismiss()
                        val recoveryContext = requireContext()
                        val recoveryCodes = TextView(recoveryContext).apply {
                            text = codes.joinToString("\n")
                            typeface = android.graphics.Typeface.MONOSPACE
                            textSize = 15f
                            setTextColor(recoveryContext.getColor(R.color.color_text_primary))
                            setTextIsSelectable(true)
                            setPadding(recoveryContext.dp(12), recoveryContext.dp(14),
                                recoveryContext.dp(12), recoveryContext.dp(14))
                            background = recoveryContext.getDrawable(R.drawable.panel_background)
                        }
                        val recoveryDialog = MaterialAlertDialogBuilder(recoveryContext)
                            .setTitle(R.string.two_factor_recovery_title)
                            .setView(dialogSecurityTile(
                                recoveryContext,
                                getString(R.string.two_factor_recovery_tile_heading),
                                getString(R.string.two_factor_recovery_tile_description),
                                recoveryCodes,
                            ))
                            .setPositiveButton(R.string.close, null)
                            .create()
                        recoveryDialog.setOnDismissListener {
                            view?.let { Sections.success(it, getString(R.string.two_factor_enabled)) }
                        }
                        recoveryDialog.show()
                    }
                }
            }
        }
        dialog.show()
    }

    private fun dialogSecurityTile(
        context: android.content.Context,
        title: String,
        description: String,
        vararg content: View,
    ): View {
        val card = MaterialCardView(context).apply {
            radius = context.dp(18).toFloat()
            cardElevation = 0f
            strokeWidth = context.dp(1)
            strokeColor = context.getColor(R.color.color_border)
            setCardBackgroundColor(context.getColor(R.color.color_surface_elevated))
        }
        val contentColumn = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(16), context.dp(16), context.dp(16), context.dp(16))
        }
        val heading = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        val badge = MaterialCardView(context).apply {
            radius = context.dp(13).toFloat()
            cardElevation = 0f
            setCardBackgroundColor(context.getColor(R.color.color_brand_mint))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val shield = ImageView(context).apply {
            setImageResource(R.drawable.ic_shield)
            setColorFilter(context.getColor(R.color.color_brand_teal))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        badge.addView(shield, FrameLayout.LayoutParams(context.dp(22), context.dp(22), android.view.Gravity.CENTER))
        heading.addView(badge, LinearLayout.LayoutParams(context.dp(44), context.dp(44)))
        val labels = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(12), 0, 0, 0)
        }
        labels.addView(TextView(context).apply {
            text = title
            setTextAppearance(R.style.TextAppearance_Hisab_Title)
        })
        labels.addView(TextView(context).apply {
            text = description
            setTextAppearance(R.style.TextAppearance_Hisab_Body)
            setTextColor(context.getColor(R.color.color_text_secondary))
        })
        heading.addView(labels, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        contentColumn.addView(heading)
        content.forEach { child ->
            contentColumn.addView(child, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = context.dp(14) })
        }
        card.addView(contentColumn)
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(20), context.dp(12), context.dp(20), 0)
            addView(card, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ))
        }
    }

    private fun securityStatus(context: android.content.Context): TextView = TextView(context).apply {
        setTextAppearance(R.style.TextAppearance_Hisab_Body)
        setTextColor(context.getColor(R.color.color_text_secondary))
        setPadding(context.dp(4), context.dp(4), context.dp(4), context.dp(4))
        minimumHeight = context.dp(24)
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }

    private fun android.content.Context.dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private fun showSignupChoice() {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.signup_choice_title)
            .setItems(
                arrayOf(
                    getString(R.string.signup_choice_email),
                    getString(R.string.signup_choice_direct),
                ),
            ) { _, which ->
                if (which == 0) showEmailSignup() else showCreateCompany()
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    /** Step 1 of the Vyapar-style onboarding: prove the email first. */
    private fun showEmailSignup() {
        val context = requireContext()
        val input = TextInputLayout(context).apply { hint = getString(R.string.signup_email_hint) }
        val email = TextInputEditText(context).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
        }
        input.addView(email)
        val status = TextView(context).apply { setPadding(0, 16, 0, 0) }
        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 0)
            addView(TextView(context).apply { setText(R.string.signup_email_prompt) })
            addView(input)
            addView(status)
        }
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.signup_choice_title)
            .setView(body)
            .setPositiveButton(R.string.login_action, null)
            .setNegativeButton(R.string.close, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val address = email.text?.toString()?.trim().orEmpty()
                if (!address.contains('@') || address.length < 5) {
                    status.setText(R.string.signup_failed)
                    return@setOnClickListener
                }
                status.setText(R.string.login_in_progress)
                viewLifecycleOwner.lifecycleScope.launch {
                    val challenge = withContext(Dispatchers.IO) { PosApi.signupStart(address) }
                    if (challenge == null) {
                        status.setText(R.string.signup_failed)
                    } else {
                        dialog.dismiss()
                        showSignupVerify(address, challenge)
                    }
                }
            }
        }
        dialog.show()
    }

    /** Step 2: the emailed 6-digit code. */
    private fun showSignupVerify(emailAddress: String, challengeId: String) {
        val context = requireContext()
        val input = TextInputLayout(context).apply { hint = getString(R.string.second_factor_email_hint) }
        val codeField = TextInputEditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            filters = arrayOf(InputFilter.LengthFilter(6))
        }
        input.addView(codeField)
        val status = TextView(context).apply {
            setPadding(0, 16, 0, 0)
            setText(R.string.signup_email_sent)
        }
        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 0)
            addView(TextView(context).apply { text = getString(R.string.signup_otp_prompt, emailAddress) })
            addView(input)
            addView(status)
        }
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.signup_choice_title)
            .setView(body)
            .setPositiveButton(R.string.login_action, null)
            .setNegativeButton(R.string.close, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val code = SessionAuthPolicy.verificationCode(codeField.text?.toString().orEmpty())
                if (code == null) {
                    status.setText(R.string.second_factor_email_invalid)
                    return@setOnClickListener
                }
                status.setText(R.string.login_in_progress)
                viewLifecycleOwner.lifecycleScope.launch {
                    val token = withContext(Dispatchers.IO) { PosApi.signupVerify(challengeId, code) }
                    if (token == null) {
                        status.setText(PosApi.lastLoginError ?: getString(R.string.second_factor_email_invalid))
                    } else {
                        dialog.dismiss()
                        showSignupIdentity(token)
                    }
                }
            }
        }
        dialog.show()
    }

    /** Step 3: global username/password and the first company profile. */
    private fun showSignupIdentity(signupToken: String) {
        val context = requireContext()
        fun field(
            hint: String,
            kind: Int = InputType.TYPE_CLASS_TEXT,
        ): Pair<TextInputLayout, TextInputEditText> {
            val layout = TextInputLayout(context).apply { this.hint = hint }
            val edit = TextInputEditText(context).apply { inputType = kind }
            layout.addView(edit)
            return layout to edit
        }
        val usernameField = field(getString(R.string.login_username_hint))
        val username = usernameField.second
        val passwordField = field(
            getString(R.string.login_password_hint),
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
        )
        val password = passwordField.second
        val companyCodeField = field(getString(R.string.login_company_code_hint))
        val companyCode = companyCodeField.second
        val legalNameField = field(getString(R.string.company_legal_name_hint))
        val legalName = legalNameField.second
        val gstinField = field(getString(R.string.signup_gstin_hint))
        val gstin = gstinField.second
        val stateCodeField = field(
            getString(R.string.signup_state_hint),
            InputType.TYPE_CLASS_NUMBER,
        )
        val stateCode = stateCodeField.second
        val addressField = field(getString(R.string.signup_address_hint))
        val address = addressField.second
        val status = TextView(context).apply { setPadding(0, 16, 0, 0) }
        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 0)
            addView(TextView(context).apply { setText(R.string.signup_identity_prompt) })
            listOf(
                usernameField,
                passwordField,
                companyCodeField,
                legalNameField,
                gstinField,
                stateCodeField,
                addressField,
            ).forEach { (layout, _) ->
                addView(layout)
            }
            addView(status)
        }
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.signup_choice_title)
            .setView(body)
            .setPositiveButton(R.string.login_action, null)
            .setNegativeButton(R.string.close, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val code = companyCode.text?.toString()?.trim().orEmpty()
                val name = displayName(legalName.text?.toString().orEmpty()).trim()
                val user = username.text?.toString()?.trim().orEmpty()
                val pass = password.text?.toString().orEmpty()
                val gstinValue = gstin.text?.toString().orEmpty()
                val stateCodeValue = stateCode.text?.toString().orEmpty()
                val addressValue = address.text?.toString().orEmpty()
                val problem = SessionAuthPolicy.validateCompanyCode(code)
                    ?: SessionAuthPolicy.validateCompanyName(name)
                    ?: SessionAuthPolicy.validate(user, pass)
                if (problem != null) {
                    status.text = problem
                    return@setOnClickListener
                }
                status.setText(R.string.login_in_progress)
                viewLifecycleOwner.lifecycleScope.launch {
                    val session = withContext(Dispatchers.IO) {
                        PosApi.signupComplete(
                            signupToken, user, pass, code, name,
                            gstin = gstinValue,
                            stateCode = stateCodeValue,
                            address = addressValue,
                        )
                    }
                    if (session == null) {
                        status.setText(PosApi.lastLoginError ?: getString(R.string.signup_failed))
                    } else {
                        Sections.success(b.root, getString(R.string.login_success, session.username))
                        dialog.dismiss()
                        onCompanyChanged(session.companyId)
                    }
                }
            }
        }
        dialog.show()
    }

    private fun showCreateCompany() {
        val content = DialogCompanyCreateBinding.inflate(layoutInflater)
        content.companyLegalName.titleCaseOnBlur()
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.company_create_title)
            .setView(content.root)
            .setPositiveButton(R.string.company_create_action, null)
            .setNegativeButton(R.string.close, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val code = content.companyCode.text?.toString()?.trim().orEmpty()
                val legalName = displayName(content.companyLegalName.text?.toString().orEmpty()).trim()
                val username = content.companyUsername.text?.toString()?.trim().orEmpty()
                val password = content.companyPassword.text?.toString().orEmpty()
                val problem = SessionAuthPolicy.validateCompanyCode(code)
                    ?: SessionAuthPolicy.validateCompanyName(legalName)
                    ?: SessionAuthPolicy.validate(username, password)
                if (problem != null) {
                    content.companyStatus.visibility = View.VISIBLE
                    content.companyStatus.text = problem
                    return@setOnClickListener
                }
                content.companyStatus.visibility = View.VISIBLE
                content.companyStatus.setText(R.string.company_create_in_progress)
                viewLifecycleOwner.lifecycleScope.launch {
                    val session = withContext(Dispatchers.IO) {
                        PosApi.createCompany(code, legalName, username, password)
                    }
                    if (session != null) {
                        Sections.success(b.root, getString(R.string.login_success, session.username))
                        dialog.dismiss()
                        onCompanyChanged(session.companyId)
                    } else {
                        content.companyStatus.setText(R.string.login_register_failed)
                    }
                }
            }
        }
        dialog.show()
    }

    private fun confirmSignOut() {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.login_title)
            .setMessage(getString(
                R.string.login_signed_in,
                displayName(PosApi.currentDisplayName ?: PosApi.currentUsername.orEmpty()),
                "session",
            ))
            .setPositiveButton(R.string.login_signout_action) { _, _ ->
                viewLifecycleOwner.lifecycleScope.launch {
                    val appContext = requireContext().applicationContext
                    val companyId = PosApi.currentCompanyId
                    withContext(Dispatchers.IO) { PosApi.logout() }
                    withContext(Dispatchers.IO) {
                        companyId?.let { PosDb.clearCompanyCache(appContext, it) }
                        PosDb.switchCatalogScope(appContext, null)
                    }
                    companyProfile = null
                    Sections.success(b.root, getString(R.string.login_signed_out_toast))
                    render()
                }
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    fun showCompanyProfile() {
        if (!PosApi.signedIn) {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.company_title)
                .setMessage(R.string.company_signed_out)
                .setPositiveButton(R.string.close, null)
                .show()
            return
        }
        if (!PosApi.isAdmin) {
            val dialog = MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.company_title)
                .setMessage(R.string.company_loading)
                .setPositiveButton(R.string.close, null)
                .create()
            dialog.show()
            viewLifecycleOwner.lifecycleScope.launch {
                val profile = withContext(Dispatchers.IO) { PosApi.fetchCompanyProfile() }
                if (!isAdded || !dialog.isShowing) return@launch
                dialog.setMessage(profile?.let {
                    getString(
                        R.string.company_details,
                        displayName(it.legalName.ifBlank { "Unnamed company" }),
                        it.companyCode ?: "—",
                        PosApi.currentUsername?.let(::displayName) ?: "—",
                    )
                } ?: getString(R.string.company_unavailable))
            }
            return
        }

        val context = requireContext()
        val preview = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val tabs = TabLayout(context).apply {
            addTab(newTab().setText(R.string.company_profile_tab_basic))
            addTab(newTab().setText(R.string.company_profile_tab_business))
        }
        val tabPages = FrameLayout(context)
        val basicDetails = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(8))
        }
        val businessDetails = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(8))
            visibility = View.GONE
        }
        tabPages.addView(basicDetails)
        tabPages.addView(businessDetails)
        preview.addView(tabs)
        preview.addView(tabPages, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        tabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                basicDetails.visibility = if (tab.position == 0) View.VISIBLE else View.GONE
                businessDetails.visibility = if (tab.position == 1) View.VISIBLE else View.GONE
            }
            override fun onTabUnselected(tab: TabLayout.Tab) = Unit
            override fun onTabReselected(tab: TabLayout.Tab) = Unit
        })
        val card = MaterialCardView(context).apply {
            radius = dp(20).toFloat()
            cardElevation = dp(2).toFloat()
            setCardBackgroundColor(ContextCompat.getColorStateList(context, R.color.color_surface_container))
        }
        val cardBody = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(18))
        }
        val identity = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        val logo = TextView(context).apply {
            gravity = android.view.Gravity.CENTER
            textSize = 20f
            setTextColor(ContextCompat.getColorStateList(context, R.color.color_text_on_brand))
            background = ContextCompat.getDrawable(context, R.drawable.product_photo_background)
            setBackgroundTintList(ContextCompat.getColorStateList(context, R.color.color_brand_navy))
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
        }
        val identityText = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, 0, 0)
        }
        val title = TextView(context).apply { setTextAppearance(R.style.TextAppearance_Hisab_Title) }
        val code = TextView(context).apply {
            setTextAppearance(R.style.TextAppearance_Hisab_Label)
            setTextColor(ContextCompat.getColor(context, R.color.color_text_secondary))
        }
        identityText.addView(title)
        identityText.addView(code)
        identity.addView(logo)
        identity.addView(identityText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        cardBody.addView(identity)
        val details = TextView(context).apply {
            setPadding(0, dp(18), 0, 0)
            setTextAppearance(R.style.TextAppearance_Hisab_Body)
            setTextColor(ContextCompat.getColor(context, R.color.color_text_primary))
        }
        val cardReadiness = TextView(context).apply {
            setPadding(0, dp(16), 0, dp(6))
            setTextAppearance(R.style.TextAppearance_Hisab_Title)
            setText(R.string.business_card_readiness_loading)
            contentDescription = getString(R.string.business_card_readiness_loading)
        }
        val cardReadinessProgress = android.widget.ProgressBar(
            context,
            null,
            android.R.attr.progressBarStyleHorizontal,
        ).apply {
            max = 100
            progress = 0
            contentDescription = getString(R.string.business_card_readiness_loading)
        }
        val cardTip = TextView(context).apply {
            setPadding(0, dp(6), 0, 0)
            setTextAppearance(R.style.TextAppearance_Hisab_Body)
            setTextColor(ContextCompat.getColor(context, R.color.color_text_secondary))
        }
        cardBody.addView(details)
        card.addView(cardBody)
        basicDetails.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        basicDetails.addView(cardReadiness)
        basicDetails.addView(cardReadinessProgress, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(8)))
        basicDetails.addView(cardTip)
        val showGstin = CheckBox(context).apply {
            setText(R.string.business_card_show_gstin)
            isEnabled = false
            setPadding(0, dp(8), 0, 0)
        }
        basicDetails.addView(showGstin)
        val loading = TextView(context).apply {
            setText(R.string.company_loading)
            setPadding(0, dp(12), 0, dp(4))
        }
        basicDetails.addView(loading)

        val companyCodeValue = TextView(context).apply {
            setTextAppearance(R.style.TextAppearance_Hisab_Body)
            setTextColor(ContextCompat.getColor(context, R.color.color_text_primary))
        }
        val gstinValue = TextView(context).apply {
            setTextAppearance(R.style.TextAppearance_Hisab_Body)
            setTextColor(ContextCompat.getColor(context, R.color.color_text_primary))
        }
        fun addBusinessFact(label: Int, value: TextView) {
            val fact = MaterialCardView(context).apply {
                radius = dp(14).toFloat()
                cardElevation = 0f
                setCardBackgroundColor(ContextCompat.getColorStateList(context, R.color.color_surface_container))
            }
            val content = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(12), dp(16), dp(12))
            }
            content.addView(TextView(context).apply {
                setText(label)
                setTextAppearance(R.style.TextAppearance_Hisab_Label)
                setTextColor(ContextCompat.getColor(context, R.color.color_text_secondary))
            })
            content.addView(value)
            fact.addView(content)
            businessDetails.addView(fact, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            })
        }
        addBusinessFact(R.string.company_profile_company_code, companyCodeValue)
        addBusinessFact(R.string.company_profile_gstin, gstinValue)

        var profile: PosApi.BusinessCardProfile? = null
        fun renderCard() {
            val data = profile
            if (data == null) {
                title.setText(R.string.company_title)
                code.text = ""
                logo.text = "H"
                details.setText(R.string.company_unavailable)
                companyCodeValue.setText(R.string.company_unavailable)
                gstinValue.setText(R.string.company_unavailable)
                showGstin.isEnabled = false
                cardReadiness.setText(R.string.business_card_readiness_loading)
                cardReadinessProgress.progress = 0
                cardTip.setText(R.string.business_card_readiness_unavailable)
                loading.visibility = View.GONE
                return
            }
            val name = displayName(data.legalName.ifBlank { "Unnamed company" })
            title.text = name
            logo.text = name.firstOrNull()?.uppercaseChar()?.toString() ?: "H"
            code.text = data.companyCode?.let { getString(R.string.company_code_label, it) }.orEmpty()
            companyCodeValue.text = data.companyCode?.takeIf(String::isNotBlank)
                ?: getString(R.string.company_profile_not_set)
            gstinValue.text = data.gstin?.takeIf(String::isNotBlank)
                ?: getString(R.string.company_profile_not_set)
            details.text = listOfNotNull(
                data.phone?.let { getString(R.string.business_card_phone, it) },
                data.address?.let { getString(R.string.business_card_address, it) },
                data.gstin?.takeIf { showGstin.isChecked }?.let { getString(R.string.business_card_gstin, it) },
            ).joinToString("\n").ifBlank { getString(R.string.business_card_no_contact_details) }
            showGstin.isEnabled = !data.gstin.isNullOrBlank()
            val completion = listOf(data.legalName, data.phone.orEmpty(), data.address.orEmpty())
                .count(String::isNotBlank) * 100 / 3
            cardReadiness.text = getString(R.string.business_card_readiness, completion)
            cardReadiness.contentDescription = cardReadiness.text
            cardReadinessProgress.progress = completion
            cardTip.setText(
                if (completion == 100) R.string.business_card_ready_tip
                else R.string.business_card_incomplete_tip,
            )
            loading.visibility = View.GONE
        }
        showGstin.setOnCheckedChangeListener { _, _ -> renderCard() }

        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.business_card_title)
            .setView(androidx.core.widget.NestedScrollView(context).apply { addView(preview) })
            .setPositiveButton(R.string.business_card_share, null)
            .setNeutralButton(R.string.business_card_edit, null)
            .setNegativeButton(R.string.close, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).apply {
                isEnabled = false
                setOnClickListener {
                    if (profile == null) return@setOnClickListener
                    tabs.getTabAt(0)?.select()
                    card.post {
                        if (!isAdded || !dialog.isShowing) return@post
                        val title = getString(R.string.business_card_share)
                        if (!BusinessCardImageShare.share(context, card, title)) {
                            Snackbar.make(b.root, R.string.business_card_share_failed, Snackbar.LENGTH_LONG).show()
                        }
                    }
                }
            }
            dialog.getButton(android.app.AlertDialog.BUTTON_NEUTRAL).apply {
                isEnabled = profile != null
                setOnClickListener {
                    val data = profile ?: return@setOnClickListener
                    val fields = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(dp(20), dp(8), dp(20), dp(4))
                    }
                    fun addField(label: Int, value: String, type: Int = android.text.InputType.TYPE_CLASS_TEXT): TextInputEditText {
                        val input = TextInputLayout(context).apply { hint = getString(label) }
                        val edit = TextInputEditText(context).apply {
                            setText(value)
                            inputType = type
                            isSingleLine = type != android.text.InputType.TYPE_CLASS_TEXT
                        }
                        input.addView(edit)
                        fields.addView(input, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = dp(8)
                        })
                        return edit
                    }
                    val name = addField(
                        R.string.business_card_legal_name,
                        displayName(data.legalName),
                        android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS,
                    )
                    name.titleCaseOnBlur()
                    val phone = addField(R.string.business_card_phone_field, data.phone.orEmpty(), android.text.InputType.TYPE_CLASS_PHONE)
                    val address = addField(R.string.business_card_address_field, data.address.orEmpty())
                    val editor = MaterialAlertDialogBuilder(context)
                        .setTitle(R.string.business_card_edit)
                        .setView(androidx.core.widget.NestedScrollView(context).apply { addView(fields) })
                        .setPositiveButton(R.string.save, null)
                        .setNegativeButton(R.string.cancel, null)
                        .create()
                    editor.setOnShowListener {
                        editor.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                            val newName = displayName(name.text?.toString().orEmpty()).trim()
                            if (newName.isBlank()) {
                                name.error = getString(R.string.business_card_name_required)
                                return@setOnClickListener
                            }
                            editor.getButton(android.app.AlertDialog.BUTTON_POSITIVE).isEnabled = false
                            viewLifecycleOwner.lifecycleScope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    PosApi.updateBusinessCardProfile(
                                        newName,
                                        phone.text?.toString().orEmpty(),
                                        address.text?.toString().orEmpty(),
                                    )
                                }
                                if (!isAdded || !editor.isShowing) return@launch
                                when (result) {
                                    PosApi.WriteResult.Ok -> {
                                        profile = withContext(Dispatchers.IO) { PosApi.fetchBusinessCardProfile() }
                                        if (isAdded && dialog.isShowing) {
                                            renderCard()
                                            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).isEnabled = profile != null
                                            dialog.getButton(android.app.AlertDialog.BUTTON_NEUTRAL).isEnabled = profile != null
                                        }
                                        editor.dismiss()
                                        Sections.success(requireView(), getString(R.string.business_card_saved))
                                    }
                                    else -> {
                                        editor.getButton(android.app.AlertDialog.BUTTON_POSITIVE).isEnabled = true
                                        val message = (result as? PosApi.WriteResult.Rejected)?.message
                                            ?: getString(R.string.business_card_save_failed)
                                        MaterialAlertDialogBuilder(context)
                                            .setMessage(message)
                                            .setPositiveButton(R.string.close, null)
                                            .show()
                                    }
                                }
                            }
                        }
                    }
                    editor.show()
                }
            }
        }
        dialog.show()
        viewLifecycleOwner.lifecycleScope.launch {
            profile = withContext(Dispatchers.IO) { PosApi.fetchBusinessCardProfile() }
            if (!isAdded || !dialog.isShowing) return@launch
            renderCard()
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).isEnabled = profile != null
            dialog.getButton(android.app.AlertDialog.BUTTON_NEUTRAL).isEnabled = profile != null
        }
    }

    private fun showCompanyUsers() {
        if (!PosApi.isAdmin) return
        val context = requireContext()
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(4), dp(20), dp(8))
        }
        val usersScroll = androidx.core.widget.NestedScrollView(context).apply {
            addView(content)
        }
        val usersRefresh = SwipeRefreshLayout(context).apply {
            addView(usersScroll)
            setColorSchemeColors(MaterialColors.getColor(this, com.google.android.material.R.attr.colorPrimary))
        }
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.company_users_title)
            .setView(usersRefresh)
            .setPositiveButton(R.string.company_users_add, null)
            .setNegativeButton(R.string.close, null)
            .create()

        fun loading() {
            content.removeAllViews()
            content.addView(TextView(context).apply {
                setText(R.string.company_users_loading)
                setPadding(0, dp(12), 0, dp(12))
            })
        }

        var loadGeneration = 0L
        fun loadUsers() {
            val generation = ++loadGeneration
            loading()
            viewLifecycleOwner.lifecycleScope.launch {
                try {
                    val users = withContext(Dispatchers.IO) { PosApi.fetchCompanyUsers() }
                    if (!isAdded || !dialog.isShowing || generation != loadGeneration) return@launch
                    content.removeAllViews()
                    if (users == null) {
                        content.addView(TextView(context).apply {
                            setText(R.string.company_users_error)
                            setPadding(0, dp(12), 0, dp(8))
                        })
                        content.addView(android.widget.Button(context).apply {
                            setText(R.string.company_users_retry)
                            setOnClickListener { loadUsers() }
                        })
                        return@launch
                    }
                    if (users.isEmpty()) {
                        content.addView(TextView(context).apply {
                            setText(R.string.company_users_empty)
                            setPadding(0, dp(12), 0, dp(12))
                        })
                        return@launch
                    }
                    users.forEach { companyUser ->
                        val title = displayName(companyUser.displayName.ifBlank { companyUser.username })
                        val role = displayName(companyUser.role)
                        val state = getString(if (companyUser.active) R.string.company_users_active else R.string.company_users_inactive)
                        val subtitle = "${companyUser.username} · $role · $state"
                        Sections.row(content, R.drawable.ic_people, title, subtitle)
                    }
                } finally {
                    if (generation == loadGeneration) usersRefresh.isRefreshing = false
                }
            }
        }

        usersRefresh.setOnRefreshListener { loadUsers() }
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                showCreateCompanyUser { loadUsers() }
            }
        }
        dialog.show()
        loadUsers()
    }

    private fun showCreateCompanyUser(onCreated: () -> Unit) {
        val context = requireContext()
        fun field(hint: Int, inputType: Int): Pair<TextInputLayout, TextInputEditText> {
            val layout = TextInputLayout(context).apply { this.hint = getString(hint) }
            val edit = TextInputEditText(context).apply {
                setSingleLine(true)
                this.inputType = inputType
            }
            layout.addView(edit)
            return layout to edit
        }
        val usernameField = field(R.string.company_user_username_hint, InputType.TYPE_CLASS_TEXT)
        val displayNameField = field(R.string.company_user_display_name_hint, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS)
        val passwordField = field(
            R.string.company_user_password_hint,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
        )
        val username = usernameField.second
        val displayNameInput = displayNameField.second
        displayNameInput.titleCaseOnBlur()
        val password = passwordField.second
        val availableRoles = buildList {
            add("sales")
            add("inventory")
            add("accountant")
            add("auditor")
            if (PosApi.currentRole == "owner") add("admin")
        }
        var role = "sales"
        val roleButton = com.google.android.material.button.MaterialButton(
            context,
            null,
            com.google.android.material.R.attr.materialButtonOutlinedStyle,
        ).apply {
            isAllCaps = false
            setText(getString(R.string.company_user_role_label, displayNameForRole(role)))
            setOnClickListener {
                val labels = availableRoles.map(::displayNameForRole).toTypedArray()
                MaterialAlertDialogBuilder(context)
                    .setTitle(getString(R.string.company_user_role_label, displayNameForRole(role)))
                    .setItems(labels) { _, index ->
                        role = availableRoles[index]
                        text = getString(R.string.company_user_role_label, displayNameForRole(role))
                    }
                    .setNegativeButton(R.string.cancel, null)
                    .show()
            }
        }
        val status = TextView(context).apply { visibility = View.GONE }
        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(4), dp(20), 0)
            addView(usernameField.first)
            addView(displayNameField.first)
            addView(passwordField.first)
            addView(roleButton)
            addView(status)
        }
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.company_user_create_title)
            .setView(body)
            .setPositiveButton(R.string.company_user_save, null)
            .setNegativeButton(R.string.cancel, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val login = username.text?.toString()?.trim().orEmpty()
                val fullName = displayName(displayNameInput.text?.toString().orEmpty()).trim()
                val secret = password.text?.toString().orEmpty()
                if (login.isBlank() || secret.isBlank()) {
                    status.visibility = View.VISIBLE
                    status.setText(R.string.company_user_required_fields)
                    return@setOnClickListener
                }
                status.visibility = View.VISIBLE
                status.setText(R.string.company_users_loading)
                viewLifecycleOwner.lifecycleScope.launch {
                    val result = withContext(Dispatchers.IO) {
                        PosApi.createCompanyUser(login, secret, role, fullName)
                    }
                    when (result) {
                        is PosApi.WriteResult.Ok -> {
                            dialog.dismiss()
                            Sections.success(b.root, getString(R.string.company_user_created))
                            onCreated()
                        }
                        is PosApi.WriteResult.NotSignedIn -> status.setText(R.string.parties_not_signed_in)
                        is PosApi.WriteResult.NetworkError -> status.setText(R.string.parties_network_error)
                        is PosApi.WriteResult.Rejected -> {
                            status.text = getString(R.string.company_user_create_failed, result.message)
                        }
                    }
                }
            }
        }
        dialog.show()
    }

    private fun displayNameForRole(role: String): String = displayName(role)

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun showDeleteCompanyDialog() {
        if (!PosApi.signedIn || PosApi.currentRole != "owner") {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.company_delete_title)
                .setMessage(R.string.company_delete_unavailable)
                .setPositiveButton(R.string.close, null)
                .show()
            return
        }
        val profile = companyProfile
        if (profile == null) {
            loadCompanyProfile()
            Toast.makeText(requireContext(), R.string.company_loading, Toast.LENGTH_SHORT).show()
            return
        }
        if (profile.companyCode.isNullOrBlank()) {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.company_delete_title)
                .setMessage(R.string.company_delete_unavailable)
                .setPositiveButton(R.string.close, null)
                .show()
            return
        }

        val context = requireContext()
        val appContext = context.applicationContext
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (20 * resources.displayMetrics.density).toInt()
            setPadding(pad, 0, pad, 0)
        }
        val warning = TextView(context).apply {
            setText(R.string.company_delete_warning)
            val bottom = (12 * resources.displayMetrics.density).toInt()
            setPadding(0, 0, 0, bottom)
        }
        val codeLayout = TextInputLayout(context).apply {
            hint = getString(R.string.company_delete_confirm_code, profile.companyCode)
        }
        val codeField = TextInputEditText(codeLayout.context).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            setSingleLine(true)
        }
        codeLayout.addView(codeField)
        val passwordLayout = TextInputLayout(context).apply {
            hint = getString(R.string.company_delete_password)
            endIconMode = TextInputLayout.END_ICON_PASSWORD_TOGGLE
        }
        val passwordField = TextInputEditText(passwordLayout.context).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
        }
        passwordLayout.addView(passwordField)
        content.addView(warning)
        content.addView(codeLayout)
        content.addView(passwordLayout)

        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.company_delete_title)
            .setView(content)
            .setPositiveButton(R.string.company_delete_action, null)
            .setNegativeButton(R.string.close, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val companyCode = codeField.text?.toString()?.trim().orEmpty()
                val password = passwordField.text?.toString().orEmpty()
                if (companyCode.isBlank() || password.isBlank()) {
                    codeLayout.error = if (companyCode.isBlank()) getString(R.string.company_delete_required) else null
                    passwordLayout.error = if (password.isBlank()) getString(R.string.company_delete_required) else null
                    return@setOnClickListener
                }
                codeLayout.error = null
                passwordLayout.error = null
                dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).isEnabled = false
                viewLifecycleOwner.lifecycleScope.launch {
                    val result = withContext(Dispatchers.IO) {
                        val dao = PosDb.get(appContext).dao()
                        if (dao.pendingCount() > 0 || dao.failedCount() > 0) {
                            return@withContext PosApi.DeleteCompanyResult(
                                false,
                                appContext.getString(R.string.company_delete_pending_sales),
                            )
                        }
                        PosApi.deleteCompany(companyCode, password)
                    }
                    if (result.deleted) {
                        withContext(Dispatchers.IO) {
                            SyncWorker.cancel(appContext)
                            PosApi.logout()
                            PosDb.clearCompanyCache(appContext, profile.companyId)
                            PosDb.switchCatalogScope(appContext, null)
                        }
                        companyProfile = null
                        dialog.dismiss()
                        if (!isAdded) return@launch
                        Sections.success(b.root, getString(if (result.imageCleanupPending) R.string.company_delete_success_images_pending else R.string.company_delete_success))
                        render()
                    } else {
                        if (!isAdded) return@launch
                        dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).isEnabled = true
                        MaterialAlertDialogBuilder(requireContext())
                            .setTitle(R.string.company_delete_title)
                            .setMessage(result.message ?: getString(R.string.company_delete_failed))
                            .setPositiveButton(R.string.close, null)
                            .show()
                    }
                }
            }
        }
        dialog.show()
    }

    private fun loadCompanyProfile() {
        if (!PosApi.signedIn) return
        viewLifecycleOwner.lifecycleScope.launch {
            companyProfile = withContext(Dispatchers.IO) { PosApi.fetchCompanyProfile() }
            if (isAdded) render()
        }
    }

    private fun onCompanyChanged(companyId: String) {
        companyProfile = null
        viewLifecycleOwner.lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                PosDb.switchCatalogScope(requireContext(), companyId)
            }
            loadCompanyProfile()
            render()
        }
    }

    private val vpaShape = Regex("^[A-Za-z0-9][A-Za-z0-9._-]+@[A-Za-z0-9]{2,}$")

    private fun showUpiSettings() {
        if (!PosApi.signedIn) {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.business_upi_dialog_title)
                .setMessage(R.string.business_upi_requires_signin)
                .setPositiveButton(R.string.close, null)
                .show()
            return
        }
        val content = DialogUpiSettingsBinding.inflate(layoutInflater)
        content.upiName.titleCaseOnBlur()
        // Pre-fill from the server's current value.
        viewLifecycleOwner.lifecycleScope.launch {
            val current = withContext(Dispatchers.IO) { PosApi.fetchMerchantUpi() }
            if (current != null) {
                content.upiVpa.setText(current.vpa)
                content.upiName.setText(displayName(current.name))
            }
        }
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.business_upi_dialog_title)
            .setView(content.root)
            .setPositiveButton(R.string.save, null) // set below to keep open on error
            .setNegativeButton(R.string.close, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val vpa = content.upiVpa.text?.toString()?.trim().orEmpty()
                val name = displayName(content.upiName.text?.toString().orEmpty()).trim()
                if (!vpaShape.matches(vpa)) {
                    content.upiStatus.visibility = View.VISIBLE
                    content.upiStatus.setText(R.string.business_upi_invalid)
                    return@setOnClickListener
                }
                viewLifecycleOwner.lifecycleScope.launch {
                    val ok = withContext(Dispatchers.IO) { PosApi.updateMerchantUpi(vpa, name) }
                    if (ok) {
                        merchantUpiVpa = vpa
                        Sections.success(b.root, getString(R.string.business_upi_saved))
                        dialog.dismiss()
                        render()
                    } else {
                        content.upiStatus.visibility = View.VISIBLE
                        content.upiStatus.setText(R.string.business_upi_save_failed)
                    }
                }
            }
        }
        dialog.show()
    }

    // --- F44: firm switching ---------------------------------------------

    private fun <T> showAdminReadOnlyList(
        titleRes: Int,
        loadingRes: Int,
        errorRes: Int,
        emptyTitleRes: Int,
        emptyBodyRes: Int,
        fetch: () -> List<T>?,
        addActionRes: Int? = null,
        onAddAction: (() -> Unit)? = null,
        renderRow: (LinearLayout, T) -> Unit,
    ) {
        if (!PosApi.signedIn || !PosApi.isAdmin) return
        val context = requireContext()
        val rows = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(12))
        }
        val scroll = androidx.core.widget.NestedScrollView(context).apply { addView(rows) }
        val refresh = SwipeRefreshLayout(context).apply {
            addView(scroll)
            setColorSchemeColors(MaterialColors.getColor(this, com.google.android.material.R.attr.colorPrimary))
        }
        val dialogBuilder = MaterialAlertDialogBuilder(context)
            .setTitle(titleRes)
            .setView(refresh)
        if (addActionRes == null) {
            dialogBuilder.setPositiveButton(R.string.close, null)
        } else {
            dialogBuilder
                .setNegativeButton(R.string.close, null)
                .setPositiveButton(addActionRes) { _, _ -> onAddAction?.invoke() }
        }
        val dialog = dialogBuilder.create()
        val requestCompanyId = PosApi.currentCompanyId
        val requestSessionId = PosApi.customerLookupSessionId
        var generation = 0L
        lateinit var load: () -> Unit

        fun showMessage(message: Int, retry: Boolean = false) {
            rows.removeAllViews()
            Sections.empty(rows, R.drawable.ic_cloud, getString(titleRes), getString(message))
            if (retry) Sections.row(
                rows,
                R.drawable.ic_cloud,
                getString(R.string.company_users_retry),
                onClick = { load.invoke() },
            )
        }

        load = {
            val request = ++generation
            showMessage(loadingRes)
            refresh.isRefreshing = true
            viewLifecycleOwner.lifecycleScope.launch {
                try {
                    val result = withContext(Dispatchers.IO) { fetch() }
                    if (!isAdded || !dialog.isShowing || request != generation) return@launch
                    if (requestCompanyId != PosApi.currentCompanyId ||
                        requestSessionId != PosApi.customerLookupSessionId || !PosApi.isAdmin
                    ) {
                        dialog.dismiss()
                    } else if (result == null) {
                        showMessage(errorRes, retry = true)
                    } else {
                        rows.removeAllViews()
                        if (result.isEmpty()) {
                            Sections.empty(rows, R.drawable.ic_nav_books, getString(emptyTitleRes), getString(emptyBodyRes))
                        } else {
                            result.forEach { item -> renderRow(rows, item) }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    if (isAdded && dialog.isShowing && request == generation) {
                        showMessage(errorRes, retry = true)
                    }
                } finally {
                    if (request == generation) refresh.isRefreshing = false
                }
            }
        }

        refresh.setOnRefreshListener { load() }
        dialog.show()
        load()
    }

    private fun showLoanAccounts() {
        showAdminReadOnlyList(
            titleRes = R.string.report_loan_accounts,
            loadingRes = R.string.business_loans_loading,
            errorRes = R.string.business_loans_error,
            emptyTitleRes = R.string.business_loans_empty_title,
            emptyBodyRes = R.string.business_loans_empty_body,
            fetch = { PosApi.fetchLoanAccounts() },
            addActionRes = R.string.business_loan_add,
            onAddAction = { showCreateLoanDialog() },
        ) { parent, loan ->
            val rate = java.math.BigDecimal.valueOf(loan.annualRateBps.toLong(), 2)
                .stripTrailingZeros().toPlainString() + "%"
            val facts = listOfNotNull(
                getString(R.string.business_loan_principal, IndianNumberPolicy.currencyFromPaise(loan.principalPaise)),
                getString(R.string.business_loan_emi, IndianNumberPolicy.currencyFromPaise(loan.emiPaise)),
                getString(R.string.business_loan_terms, rate, loan.tenureMonths),
                loan.startedOn.takeIf(String::isNotBlank)?.let { IndianDatePolicy.display(it) },
                getString(if (loan.active) R.string.company_users_active else R.string.company_users_inactive),
            ).joinToString(" · ")
            Sections.row(
                parent,
                R.drawable.ic_nav_books,
                displayName(loan.lenderName),
                facts,
                IndianNumberPolicy.currencyFromPaise(loan.outstandingPrincipalPaise),
            )
        }
    }

    private fun showFixedAssets() {
        showAdminReadOnlyList(
            titleRes = R.string.report_fixed_assets,
            loadingRes = R.string.business_assets_loading,
            errorRes = R.string.business_assets_error,
            emptyTitleRes = R.string.business_assets_empty_title,
            emptyBodyRes = R.string.business_assets_empty_body,
            fetch = { PosApi.fetchFixedAssets() },
            addActionRes = R.string.business_asset_add,
            onAddAction = { showCreateFixedAssetDialog() },
        ) { parent, asset ->
            val facts = listOfNotNull(
                displayName(asset.category),
                asset.purchasedOn.takeIf(String::isNotBlank)?.let { IndianDatePolicy.display(it) },
                getString(R.string.business_asset_life, asset.usefulLifeYears),
                getString(
                    R.string.business_asset_accumulated_depreciation,
                    IndianNumberPolicy.currencyFromPaise(asset.accumulatedDepreciationPaise),
                ),
                getString(if (asset.active) R.string.company_users_active else R.string.company_users_inactive),
            ).joinToString(" · ")
            Sections.row(
                parent,
                R.drawable.ic_nav_books,
                displayName(asset.assetName),
                facts,
                IndianNumberPolicy.currencyFromPaise(asset.costPaise),
            )
        }
    }

    private fun showCreateLoanDialog() {
        if (!PosApi.signedIn || !PosApi.isAdmin) return
        val context = requireContext()
        val form = financeForm()
        val lender = financeInput(form, getString(R.string.business_loan_field_lender), InputType.TYPE_CLASS_TEXT)
        val principal = financeInput(form, getString(R.string.business_loan_field_principal), InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        val rate = financeInput(form, getString(R.string.business_loan_field_rate), InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        val tenure = financeInput(form, getString(R.string.business_loan_field_tenure), InputType.TYPE_CLASS_NUMBER)
        val date = financeInput(form, getString(R.string.business_loan_field_date), InputType.TYPE_CLASS_DATETIME or InputType.TYPE_DATETIME_VARIATION_DATE)
            .apply { setText(java.time.LocalDate.now().toString()) }
        val mode = financeModeSpinner(form)
        val error = financeError(form)
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.business_loan_add)
            .setView(androidx.core.widget.NestedScrollView(context).apply { addView(form) })
            .setNegativeButton(R.string.close, null)
            .setPositiveButton(R.string.finance_create_transaction, null)
            .create()
        val clientRef = java.util.UUID.randomUUID().toString()
        dialog.setOnShowListener {
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val paise = parseFinancePaise(principal.text?.toString().orEmpty())
                val rateBps = runCatching {
                    java.math.BigDecimal(rate.text?.toString().orEmpty()).movePointRight(2).intValueExact()
                }.getOrNull()
                val months = tenure.text?.toString()?.toIntOrNull()
                val issue = when {
                    lender.text.isNullOrBlank() -> getString(R.string.finance_error_lender)
                    paise == null -> getString(R.string.finance_error_amount)
                    rateBps == null || rateBps < 0 -> getString(R.string.finance_error_rate)
                    months == null || months <= 0 -> getString(R.string.finance_error_tenure)
                    !isIsoDate(date.text?.toString().orEmpty()) -> getString(R.string.finance_error_date)
                    else -> null
                }
                if (issue != null) { error.text = issue; return@setOnClickListener }
                val button = dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
                button.isEnabled = false
                viewLifecycleOwner.lifecycleScope.launch {
                    val result = withContext(Dispatchers.IO) {
                        PosApi.createLoanAccount(lender.text.toString(), paise!!, rateBps!!, months!!, date.text.toString(), mode.selectedItem.toString().lowercase(), clientRef)
                    }
                    if (!isAdded) return@launch
                    button.isEnabled = true
                    when (result) {
                        PosApi.WriteResult.Ok -> {
                            dialog.dismiss()
                            Sections.success(b.pageBody, getString(R.string.business_loan_created))
                            showLoanAccounts()
                        }
                        PosApi.WriteResult.NotSignedIn -> error.text = getString(R.string.finance_session_required)
                        PosApi.WriteResult.NetworkError -> error.text = getString(R.string.parties_network_error)
                        is PosApi.WriteResult.Rejected -> error.text = result.message
                    }
                }
            }
        }
        dialog.show()
    }

    private fun showCreateFixedAssetDialog() {
        if (!PosApi.signedIn || !PosApi.isAdmin) return
        val context = requireContext()
        val form = financeForm()
        val name = financeInput(form, getString(R.string.business_asset_field_name), InputType.TYPE_CLASS_TEXT)
        val category = financeInput(form, getString(R.string.business_asset_field_category), InputType.TYPE_CLASS_TEXT)
        val cost = financeInput(form, getString(R.string.business_asset_field_cost), InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        val life = financeInput(form, getString(R.string.business_asset_field_life), InputType.TYPE_CLASS_NUMBER)
        val date = financeInput(form, getString(R.string.business_asset_field_date), InputType.TYPE_CLASS_DATETIME or InputType.TYPE_DATETIME_VARIATION_DATE)
            .apply { setText(java.time.LocalDate.now().toString()) }
        val mode = financeModeSpinner(form)
        val error = financeError(form)
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.business_asset_add)
            .setView(androidx.core.widget.NestedScrollView(context).apply { addView(form) })
            .setNegativeButton(R.string.close, null)
            .setPositiveButton(R.string.finance_create_transaction, null)
            .create()
        val clientRef = java.util.UUID.randomUUID().toString()
        dialog.setOnShowListener {
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val paise = parseFinancePaise(cost.text?.toString().orEmpty())
                val lifeYears = life.text?.toString()?.toIntOrNull()
                val issue = when {
                    name.text.isNullOrBlank() -> getString(R.string.finance_error_asset_name)
                    category.text.isNullOrBlank() -> getString(R.string.finance_error_category)
                    paise == null -> getString(R.string.finance_error_amount)
                    lifeYears == null || lifeYears !in 1..100 -> getString(R.string.finance_error_asset_life)
                    !isIsoDate(date.text?.toString().orEmpty()) -> getString(R.string.finance_error_date)
                    else -> null
                }
                if (issue != null) { error.text = issue; return@setOnClickListener }
                val button = dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
                button.isEnabled = false
                viewLifecycleOwner.lifecycleScope.launch {
                    val result = withContext(Dispatchers.IO) {
                        PosApi.createFixedAsset(name.text.toString(), category.text.toString(), paise!!, lifeYears!!, date.text.toString(), mode.selectedItem.toString().lowercase(), clientRef)
                    }
                    if (!isAdded) return@launch
                    button.isEnabled = true
                    when (result) {
                        PosApi.WriteResult.Ok -> {
                            dialog.dismiss()
                            Sections.success(b.pageBody, getString(R.string.business_asset_created))
                            showFixedAssets()
                        }
                        PosApi.WriteResult.NotSignedIn -> error.text = getString(R.string.finance_session_required)
                        PosApi.WriteResult.NetworkError -> error.text = getString(R.string.parties_network_error)
                        is PosApi.WriteResult.Rejected -> error.text = result.message
                    }
                }
            }
        }
        dialog.show()
    }

    private fun financeForm() = LinearLayout(requireContext()).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(8), dp(20), 0)
    }

    private fun financeInput(parent: LinearLayout, hint: String, inputType: Int): TextInputEditText {
        val layout = TextInputLayout(requireContext()).apply {
            this.hint = hint
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
        }
        val edit = TextInputEditText(requireContext()).apply { this.inputType = inputType }
        layout.addView(edit)
        parent.addView(layout, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(8)
        })
        return edit
    }

    private fun financeModeSpinner(parent: LinearLayout): Spinner = Spinner(requireContext()).apply {
        adapter = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_dropdown_item, listOf("Bank", "Cash"))
        parent.addView(this, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(48)))
    }

    private fun financeError(parent: LinearLayout) = TextView(requireContext()).also { parent.addView(it) }

    private fun parseFinancePaise(text: String): Long? = runCatching {
        java.math.BigDecimal(text.trim()).movePointRight(2)
            .setScale(0, java.math.RoundingMode.UNNECESSARY).longValueExact()
    }.getOrNull()?.takeIf { it > 0 }

    private fun isIsoDate(text: String): Boolean = runCatching {
        java.time.LocalDate.parse(text).toString() == text
    }.getOrDefault(false)

    private fun showOtherIncomeTransactions() {
        if (!PosApi.signedIn || !PosApi.isAdmin) return
        val context = requireContext()
        val rows = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(12))
        }
        val scroll = androidx.core.widget.NestedScrollView(context).apply { addView(rows) }
        val refresh = SwipeRefreshLayout(context).apply {
            addView(scroll)
            setColorSchemeColors(MaterialColors.getColor(this, com.google.android.material.R.attr.colorPrimary))
        }
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.report_other_income)
            .setView(refresh)
            .setPositiveButton(R.string.close, null)
            .create()
        val requestCompanyId = PosApi.currentCompanyId
        val requestSessionId = PosApi.customerLookupSessionId
        var generation = 0L
        lateinit var loadTransactions: () -> Unit

        fun showMessage(message: Int, retry: Boolean = false) {
            rows.removeAllViews()
            Sections.empty(rows, R.drawable.ic_cloud, getString(R.string.report_other_income), getString(message))
            if (retry) {
                Sections.row(
                    rows,
                    R.drawable.ic_cloud,
                    getString(R.string.company_users_retry),
                    onClick = { loadTransactions.invoke() },
                )
            }
        }

        fun renderTransactions(transactions: List<PosApi.OtherIncomeTransaction>) {
            rows.removeAllViews()
            if (transactions.isEmpty()) {
                Sections.empty(
                    rows,
                    R.drawable.ic_nav_books,
                    getString(R.string.business_other_income_empty_title),
                    getString(R.string.business_other_income_empty_body),
                )
                return
            }
            transactions.forEach { transaction ->
                val subtitle = transaction.narration.ifBlank { transaction.clientRef }
                Sections.row(
                    rows,
                    R.drawable.ic_nav_books,
                    "${IndianDatePolicy.display(transaction.date)} · ${displayName(transaction.mode)}",
                    subtitle,
                    IndianNumberPolicy.currencyFromPaise(transaction.amountPaise),
                )
            }
        }

        loadTransactions = {
            val request = ++generation
            showMessage(R.string.business_other_income_loading)
            refresh.isRefreshing = true
            viewLifecycleOwner.lifecycleScope.launch {
                try {
                    val transactions = withContext(Dispatchers.IO) {
                        PosApi.fetchOtherIncomeTransactions()
                    }
                    if (!isAdded || !dialog.isShowing || request != generation) return@launch
                    if (requestCompanyId != PosApi.currentCompanyId ||
                        requestSessionId != PosApi.customerLookupSessionId || !PosApi.isAdmin
                    ) {
                        dialog.dismiss()
                    } else if (transactions == null) {
                        showMessage(R.string.business_other_income_error, retry = true)
                    } else {
                        renderTransactions(transactions)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    if (isAdded && dialog.isShowing && request == generation) {
                        showMessage(R.string.business_other_income_error, retry = true)
                    }
                } finally {
                    if (request == generation) refresh.isRefreshing = false
                }
            }
        }

        refresh.setOnRefreshListener { loadTransactions() }
        dialog.show()
        loadTransactions()
    }

    private fun showExpenseCategories() {
        if (!PosApi.signedIn || !PosApi.isAdmin) return
        showAdminReadOnlyList(
            titleRes = R.string.expense_categories_title,
            loadingRes = R.string.expense_categories_loading,
            errorRes = R.string.expense_categories_error,
            emptyTitleRes = R.string.expense_categories_empty_title,
            emptyBodyRes = R.string.expense_categories_empty_body,
            fetch = { PosApi.fetchExpenseCategories() },
        ) { parent, category ->
            val details = getString(
                if (category.active) R.string.expense_category_active else R.string.expense_category_inactive,
            ) + " · ${category.accountCode}"
            Sections.row(parent, R.drawable.ic_nav_books, displayName(category.name), details) {
                showAdminReadOnlyList(
                    titleRes = R.string.expense_category_transactions_title,
                    loadingRes = R.string.expense_category_transactions_loading,
                    errorRes = R.string.expense_category_transactions_error,
                    emptyTitleRes = R.string.expense_category_transactions_empty_title,
                    emptyBodyRes = R.string.expense_category_transactions_empty_body,
                    fetch = { PosApi.fetchExpenseTransactions(category.id) },
                ) { transactionRows, transaction ->
                    val subtitle = transaction.narration.ifBlank { transaction.clientRef }
                    Sections.row(
                        transactionRows,
                        R.drawable.ic_nav_books,
                        "${IndianDatePolicy.display(transaction.date)} · ${displayName(transaction.mode)}",
                        subtitle,
                        IndianNumberPolicy.currencyFromPaise(transaction.amountPaise),
                    )
                }
            }
        }
    }

    private fun showStockLocations() {
        if (!PosApi.signedIn) return
        val context = requireContext()
        val rows = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(12))
        }
        val scroll = androidx.core.widget.NestedScrollView(context).apply { addView(rows) }
        val refresh = SwipeRefreshLayout(context).apply {
            addView(scroll)
            setColorSchemeColors(MaterialColors.getColor(this, com.google.android.material.R.attr.colorPrimary))
        }
        val canAdd = PosApi.canWriteInventory
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.godown_management_title)
            .setView(refresh)
            .setPositiveButton(if (canAdd) R.string.godown_add_action else R.string.close, null)
            .setNegativeButton(if (canAdd) R.string.close else 0, null)
            .create()
        val requestCompanyId = PosApi.currentCompanyId
        val requestSessionId = PosApi.customerLookupSessionId
        var generation = 0L
        lateinit var loadLocations: () -> Unit

        fun showMessage(message: Int, retry: Boolean = false) {
            rows.removeAllViews()
            rows.addView(TextView(context).apply {
                setText(message)
                setPadding(dp(4), dp(16), dp(4), dp(16))
                setTextAppearance(R.style.TextAppearance_Hisab_Body)
            })
            if (retry) rows.addView(android.widget.Button(context).apply {
                setText(R.string.company_users_retry)
                setOnClickListener { loadLocations.invoke() }
            })
        }

        fun renderLocations(locations: List<PosApi.StockLocation>) {
            rows.removeAllViews()
            if (locations.isEmpty()) {
                showMessage(R.string.godown_management_empty)
                return
            }
            locations.forEach { location ->
                Sections.row(
                    rows,
                    R.drawable.ic_nav_stock,
                    displayName(location.name),
                    getString(if (location.active) R.string.godown_active else R.string.godown_inactive),
                )
            }
        }

        loadLocations = {
            val request = ++generation
            showMessage(R.string.godown_management_loading)
            refresh.isRefreshing = true
            viewLifecycleOwner.lifecycleScope.launch {
                try {
                    val locations = withContext(Dispatchers.IO) { PosApi.fetchStockLocations() }
                    if (!isAdded || !dialog.isShowing || request != generation) return@launch
                    if (requestCompanyId != PosApi.currentCompanyId ||
                        requestSessionId != PosApi.customerLookupSessionId || !PosApi.signedIn
                    ) {
                        showMessage(R.string.godown_management_error, retry = true)
                    } else if (locations == null) {
                        showMessage(R.string.godown_management_error, retry = true)
                    } else {
                        renderLocations(locations)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    if (isAdded && dialog.isShowing && request == generation) {
                        showMessage(R.string.godown_management_error, retry = true)
                    }
                } finally {
                    if (request == generation) refresh.isRefreshing = false
                }
            }
        }

        refresh.setOnRefreshListener { loadLocations() }
        dialog.setOnShowListener {
            if (canAdd) dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val fieldLayout = TextInputLayout(context).apply { hint = getString(R.string.godown_name_hint) }
                val field = TextInputEditText(context).apply {
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
                    setSingleLine(true)
                }
                field.titleCaseOnBlur()
                fieldLayout.addView(field)
                val editor = MaterialAlertDialogBuilder(context)
                    .setTitle(R.string.godown_add_action)
                    .setView(fieldLayout)
                    .setPositiveButton(R.string.save, null)
                    .setNegativeButton(R.string.cancel, null)
                    .create()
                editor.setOnShowListener {
                    editor.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                        val name = displayName(field.text?.toString().orEmpty()).trim()
                        if (name.isBlank()) {
                            fieldLayout.error = getString(R.string.godown_name_required)
                            return@setOnClickListener
                        }
                        fieldLayout.error = null
                        editor.getButton(android.app.AlertDialog.BUTTON_POSITIVE).isEnabled = false
                        viewLifecycleOwner.lifecycleScope.launch {
                            when (val result = withContext(Dispatchers.IO) {
                                PosApi.createStockLocation(name)
                            }) {
                                PosApi.WriteResult.Ok -> {
                                    editor.dismiss()
                                    Sections.success(b.root, getString(R.string.godown_added))
                                    loadLocations()
                                }
                                PosApi.WriteResult.NotSignedIn -> {
                                    editor.getButton(android.app.AlertDialog.BUTTON_POSITIVE).isEnabled = true
                                    fieldLayout.error = getString(R.string.parties_not_signed_in)
                                }
                                PosApi.WriteResult.NetworkError -> {
                                    editor.getButton(android.app.AlertDialog.BUTTON_POSITIVE).isEnabled = true
                                    fieldLayout.error = getString(R.string.parties_network_error)
                                }
                                is PosApi.WriteResult.Rejected -> {
                                    editor.getButton(android.app.AlertDialog.BUTTON_POSITIVE).isEnabled = true
                                    fieldLayout.error = result.message
                                }
                            }
                        }
                    }
                }
                editor.show()
            }
        }
        dialog.show()
        loadLocations()
    }

    private fun showFirmSwitcher() {
        val context = requireContext()
        val rows = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(12))
        }
        val scroll = androidx.core.widget.NestedScrollView(context).apply { addView(rows) }
        val refresh = SwipeRefreshLayout(context).apply {
            addView(scroll)
            setColorSchemeColors(MaterialColors.getColor(this, com.google.android.material.R.attr.colorPrimary))
        }
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.firm_switch_dialog_title)
            .setView(refresh)
            .setPositiveButton(R.string.firm_link_action, null)
            .setNegativeButton(R.string.close, null)
            .create()
        var generation = 0L
        val requestSessionId = PosApi.customerLookupSessionId
        lateinit var loadCompanies: () -> Unit
        fun showMessage(message: Int, retry: Boolean = false) {
            rows.removeAllViews()
            rows.addView(TextView(context).apply {
                setText(message)
                setPadding(dp(4), dp(16), dp(4), dp(16))
                setTextAppearance(R.style.TextAppearance_Hisab_Body)
            })
            if (retry) rows.addView(android.widget.Button(context).apply {
                setText(R.string.company_users_retry)
                setOnClickListener { loadCompanies.invoke() }
            })
        }
        fun renderCompanies(companies: List<PosApi.LinkedCompany>) {
            rows.removeAllViews()
            if (companies.isEmpty()) {
                showMessage(R.string.firm_switch_no_companies)
                return
            }
            companies.forEach { company ->
                val companyLabel = company.companyName?.takeIf(String::isNotBlank)?.let(::displayName)
                    ?: company.companyCode ?: company.companyId
                val title = if (company.current) {
                    "$companyLabel · ${getString(R.string.firm_switch_current)}"
                } else {
                    companyLabel
                }
                val subtitle = listOfNotNull(
                    company.companyCode?.takeIf(String::isNotBlank),
                    company.username.takeIf(String::isNotBlank),
                ).joinToString(" · ")
                Sections.row(
                    rows,
                    R.drawable.ic_people,
                    title,
                    subtitle,
                    onClick = if (company.current) null else ({
                        dialog.dismiss()
                        doSwitchCompany(company)
                    }),
                )
            }
        }
        loadCompanies = {
            val request = ++generation
            showMessage(R.string.firm_switch_loading)
            refresh.isRefreshing = true
            viewLifecycleOwner.lifecycleScope.launch {
                try {
                    val companies = withContext(Dispatchers.IO) { PosApi.fetchLinkedCompanies() }
                    if (!isAdded || !dialog.isShowing || request != generation) return@launch
                    if (requestSessionId != PosApi.customerLookupSessionId) {
                        showMessage(R.string.firm_switch_load_failed, retry = true)
                    } else if (companies == null) {
                        showMessage(R.string.firm_switch_load_failed, retry = true)
                    } else {
                        renderCompanies(companies)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    if (isAdded && dialog.isShowing && request == generation) {
                        showMessage(R.string.firm_switch_load_failed, retry = true)
                    }
                } finally {
                    if (request == generation) refresh.isRefreshing = false
                }
            }
        }
        refresh.setOnRefreshListener { loadCompanies.invoke() }
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                dialog.dismiss()
                showLinkCompany()
            }
        }
        dialog.show()
        loadCompanies.invoke()
    }

    private fun doSwitchCompany(target: PosApi.LinkedCompany) {
        val progress = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.firm_switch_dialog_title)
            .setMessage(R.string.firm_switch_switching)
            .create()
        progress.show()
        viewLifecycleOwner.lifecycleScope.launch {
            val session = withContext(Dispatchers.IO) { PosApi.switchCompany(target.companyId) }
            if (!isAdded) return@launch
            progress.dismiss()
            if (session != null) {
                Sections.success(b.root, getString(R.string.login_success, session.username))
                onCompanyChanged(session.companyId)
            } else {
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.firm_switch_dialog_title)
                    .setMessage(getString(R.string.firm_switch_failed, "server rejected the switch"))
                    .setPositiveButton(R.string.close, null)
                    .show()
            }
        }
    }

    private fun showLinkCompany() {
        val content = DialogLoginBinding.inflate(layoutInflater)
        content.loginCompanyCode.hint = getString(R.string.firm_link_company_code_hint)
        content.loginUsername.hint = getString(R.string.firm_link_username_hint)
        content.loginPassword.hint = getString(R.string.firm_link_password_hint)
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.firm_link_dialog_title)
            .setMessage(R.string.firm_link_help)
            .setView(content.root)
            .setPositiveButton(R.string.firm_link_action, null)
            .setNegativeButton(R.string.close, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val code = content.loginCompanyCode.text?.toString()?.trim().orEmpty()
                val username = content.loginUsername.text?.toString()?.trim().orEmpty()
                val password = content.loginPassword.text?.toString().orEmpty()
                if (code.isBlank() || username.isBlank() || password.isBlank()) {
                    content.loginStatus.visibility = View.VISIBLE
                    content.loginStatus.setText(R.string.firm_link_invalid)
                    return@setOnClickListener
                }
                content.loginStatus.visibility = View.VISIBLE
                content.loginStatus.setText(R.string.firm_link_linking)
                viewLifecycleOwner.lifecycleScope.launch {
                    val result = withContext(Dispatchers.IO) { PosApi.linkCompany(code, username, password) }
                    when (result) {
                        is PosApi.WriteResult.Ok -> {
                            Sections.success(b.root, getString(R.string.firm_link_success))
                            dialog.dismiss()
                        }
                        is PosApi.WriteResult.NotSignedIn ->
                            content.loginStatus.setText(R.string.login_signed_out)
                        is PosApi.WriteResult.NetworkError ->
                            content.loginStatus.setText(R.string.more_connection_not_configured_body)
                        is PosApi.WriteResult.Rejected ->
                            content.loginStatus.text = getString(R.string.firm_link_failed, result.message)
                    }
                }
            }
        }
        dialog.show()
    }

    // --- F36: invoice numbering --------------------------------------------

    fun openTransactionSettings() {
        val content = DialogCompanyCreateBinding.inflate(layoutInflater)
        // Reuse this simple two-field layout's text inputs by relabeling them,
        // same trick as showLinkCompany reusing DialogLoginBinding — no new
        // layout file for one settings dialog with two short text fields.
        content.companyLegalName.hint = getString(R.string.invoice_series_hint)
        content.companyUsername.hint = getString(R.string.service_invoice_series_hint)
        content.companyCode.visibility = View.GONE
        content.companyPassword.visibility = View.GONE
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.invoice_numbering_dialog_title)
            .setView(content.root)
            .setPositiveButton(R.string.save, null)
            .setNegativeButton(R.string.close, null)
            .create()
        dialog.show()
        viewLifecycleOwner.lifecycleScope.launch {
            val current = withContext(Dispatchers.IO) { PosApi.fetchInvoiceNumbering() }
            if (!isAdded || !dialog.isShowing) return@launch
            if (current != null) {
                content.companyLegalName.setText(current.invoiceSeries)
                content.companyUsername.setText(current.serviceInvoiceSeries)
            }
        }
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val series = content.companyLegalName.text?.toString()?.trim().orEmpty()
                val serviceSeries = content.companyUsername.text?.toString()?.trim().orEmpty()
                content.companyStatus.visibility = View.VISIBLE
                content.companyStatus.setText(R.string.invoice_numbering_saving)
                viewLifecycleOwner.lifecycleScope.launch {
                    val result = withContext(Dispatchers.IO) { PosApi.updateInvoiceNumbering(series, serviceSeries) }
                    when (result) {
                        is PosApi.WriteResult.Ok -> {
                            Sections.success(b.root, getString(R.string.invoice_numbering_saved))
                            dialog.dismiss()
                        }
                        is PosApi.WriteResult.NotSignedIn ->
                            content.companyStatus.setText(R.string.login_signed_out)
                        is PosApi.WriteResult.NetworkError ->
                            content.companyStatus.setText(R.string.more_connection_not_configured_body)
                        is PosApi.WriteResult.Rejected ->
                            content.companyStatus.text = getString(R.string.invoice_numbering_failed, result.message)
                    }
                }
            }
        }
    }

    private fun showBillFormatSettings() {
        if (!PosApi.isAdmin) return
        val context = requireContext()
        val formats = listOf("58mm", "80mm", "a4")
        val labels = listOf(
            getString(R.string.bill_format_58mm),
            getString(R.string.bill_format_80mm),
            getString(R.string.bill_format_a4),
        )
        var selectedFormat: String? = null
        val options = android.widget.RadioGroup(context).apply {
            orientation = android.widget.RadioGroup.VERTICAL
            formats.zip(labels).forEach { (format, label) ->
                addView(com.google.android.material.radiobutton.MaterialRadioButton(context).apply {
                    id = View.generateViewId()
                    text = label
                    tag = format
                })
            }
        }
        val status = TextView(context).apply {
            setText(R.string.settings_invoice_print_loading)
            setPadding(dp(8), dp(8), dp(8), dp(4))
        }
        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(4), dp(20), 0)
            addView(options)
            addView(status)
        }
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.settings_invoice_print)
            .setView(body)
            .setPositiveButton(R.string.save, null)
            .setNegativeButton(R.string.cancel, null)
            .create()
        options.setOnCheckedChangeListener { group, checkedId ->
            selectedFormat = group.findViewById<View>(checkedId)?.tag as? String
        }
        dialog.setOnShowListener {
            val save = dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE)
            save.isEnabled = false
            save.setOnClickListener {
                val format = selectedFormat ?: return@setOnClickListener
                save.isEnabled = false
                status.setText(R.string.settings_invoice_print_saving)
                viewLifecycleOwner.lifecycleScope.launch {
                    val result = withContext(Dispatchers.IO) { PosApi.updateBillFormat(format) }
                    if (!isAdded || !dialog.isShowing) return@launch
                    when (result) {
                        is PosApi.WriteResult.Ok -> {
                            Sections.success(b.root, getString(R.string.settings_invoice_print_saved))
                            dialog.dismiss()
                        }
                        is PosApi.WriteResult.NotSignedIn -> {
                            status.setText(R.string.login_signed_out)
                            save.isEnabled = true
                        }
                        is PosApi.WriteResult.NetworkError -> {
                            status.setText(R.string.settings_invoice_print_error)
                            save.isEnabled = true
                        }
                        is PosApi.WriteResult.Rejected -> {
                            status.text = getString(R.string.settings_invoice_print_failed, result.message)
                            save.isEnabled = true
                        }
                    }
                }
            }
            viewLifecycleOwner.lifecycleScope.launch {
                val shop = withContext(Dispatchers.IO) { PosApi.fetchShop() }
                if (!isAdded || !dialog.isShowing) return@launch
                if (shop == null) {
                    status.setText(R.string.settings_invoice_print_error)
                    return@launch
                }
                val index = formats.indexOf(shop.billFormat).takeIf { it >= 0 } ?: 0
                options.check(options.getChildAt(index).id)
                status.setText(R.string.settings_invoice_print_description)
                save.isEnabled = true
            }
        }
        dialog.show()
    }

    fun openBillFormatSettings() = showBillFormatSettings()

    // --- F35: recycle bin (deactivated parties) -----------------------------

    private fun showRecycleBin() {
        val context = requireContext()
        val rows = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(12))
        }
        val scroll = androidx.core.widget.NestedScrollView(context).apply { addView(rows) }
        val refresh = SwipeRefreshLayout(context).apply {
            addView(scroll)
            setColorSchemeColors(MaterialColors.getColor(this, com.google.android.material.R.attr.colorPrimary))
        }
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.recycle_bin_dialog_title)
            .setView(refresh)
            .setPositiveButton(R.string.close, null)
            .create()

        fun showMessage(message: Int, retry: Boolean = false, onRetry: (() -> Unit)? = null) {
            rows.removeAllViews()
            rows.addView(TextView(context).apply {
                setText(message)
                setPadding(dp(4), dp(16), dp(4), dp(16))
                setTextAppearance(R.style.TextAppearance_Hisab_Body)
            })
            if (retry) {
                rows.addView(android.widget.Button(context).apply {
                    setText(R.string.company_users_retry)
                    setOnClickListener { onRetry?.invoke() }
                })
            }
        }

        var generation = 0L
        fun loadInactiveParties() {
            val request = ++generation
            showMessage(R.string.recycle_bin_loading)
            viewLifecycleOwner.lifecycleScope.launch {
                try {
                    val inactive = withContext(Dispatchers.IO) { PosApi.fetchInactiveParties() }
                    if (!isAdded || !dialog.isShowing || request != generation) return@launch
                    rows.removeAllViews()
                    when {
                        inactive == null -> showMessage(
                            R.string.recycle_bin_load_failed,
                            retry = true,
                            onRetry = { loadInactiveParties() },
                        )
                        inactive.isEmpty() -> showMessage(R.string.recycle_bin_empty)
                        else -> inactive.forEach { party ->
                            Sections.row(rows, R.drawable.ic_people, displayName(party.name), party.code) {
                                confirmRestoreParty(party) { loadInactiveParties() }
                            }
                        }
                    }
                } finally {
                    if (request == generation) refresh.isRefreshing = false
                }
            }
        }
        refresh.setOnRefreshListener { loadInactiveParties() }
        dialog.show()
        loadInactiveParties()
    }

    fun openRecycleBin() = showRecycleBin()

    private fun confirmRestoreParty(party: PosApi.Party, onRestored: () -> Unit = {}) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(displayName(party.name))
            .setPositiveButton(R.string.recycle_bin_restore_action) { _, _ ->
                viewLifecycleOwner.lifecycleScope.launch {
                    val result = withContext(Dispatchers.IO) { PosApi.restoreParty(party.id) }
                    when (result) {
                        is PosApi.WriteResult.Ok -> {
                            Sections.success(b.root, getString(R.string.recycle_bin_restored))
                            onRestored()
                        }
                        is PosApi.WriteResult.NotSignedIn ->
                            Toast.makeText(requireContext(), R.string.login_signed_out, Toast.LENGTH_SHORT).show()
                        is PosApi.WriteResult.NetworkError ->
                            Toast.makeText(requireContext(), R.string.more_connection_not_configured_body, Toast.LENGTH_SHORT).show()
                        is PosApi.WriteResult.Rejected ->
                            Toast.makeText(requireContext(), getString(R.string.recycle_bin_restore_failed, result.message), Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun showPartyAccess() {
        val content = DialogPartyAccessBinding.inflate(layoutInflater)
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.parties_dialog_title)
            .setView(content.root)
            .setPositiveButton(R.string.close, null)
            .show()
    }

    private fun showConnectionDetails() {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.more_server)
            .setMessage(
                getString(
                    if (PosApi.configured) {
                        R.string.more_connection_configured_body
                    } else {
                        R.string.more_connection_not_configured_body
                    },
                ),
            )
            .setPositiveButton(R.string.close, null)
            .show()
    }
}
