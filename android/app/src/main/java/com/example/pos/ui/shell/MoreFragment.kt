package com.example.pos.ui.shell

import android.os.Bundle
import android.net.Uri
import android.text.InputFilter
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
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
import com.example.pos.ui.displayName
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.card.MaterialCardView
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
        Sections.row(
            business,
            R.drawable.ic_nav_stock,
            getString(R.string.report_stock_summary),
            getString(R.string.report_stock_summary_hint),
        ) { shell.openBookReport(BookReportKind.STOCK_SUMMARY) }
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
                Toast.makeText(requireContext(), R.string.company_export_saved, Toast.LENGTH_LONG).show()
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
                            Toast.makeText(
                                requireContext(),
                                getString(R.string.login_success, result.session.username),
                                Toast.LENGTH_SHORT,
                            ).show()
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
                        Toast.makeText(
                            requireContext(),
                            getString(R.string.login_success, session.username),
                            Toast.LENGTH_SHORT,
                        ).show()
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
                        Toast.makeText(requireContext(), R.string.two_factor_enabled, Toast.LENGTH_SHORT).show()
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
                        MaterialAlertDialogBuilder(recoveryContext)
                            .setTitle(R.string.two_factor_recovery_title)
                            .setView(dialogSecurityTile(
                                recoveryContext,
                                getString(R.string.two_factor_recovery_tile_heading),
                                getString(R.string.two_factor_recovery_tile_description),
                                recoveryCodes,
                            ))
                            .setPositiveButton(R.string.close, null)
                            .show()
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
                        Toast.makeText(
                            requireContext(),
                            getString(R.string.login_success, session.username),
                            Toast.LENGTH_SHORT,
                        ).show()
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
                        Toast.makeText(
                            requireContext(),
                            getString(R.string.login_success, session.username),
                            Toast.LENGTH_SHORT,
                        ).show()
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
                    Toast.makeText(requireContext(), R.string.login_signed_out_toast, Toast.LENGTH_SHORT).show()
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
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.company_title)
            .setMessage(R.string.company_loading)
            .setPositiveButton(R.string.close, null)
            .create()
        dialog.show()
        viewLifecycleOwner.lifecycleScope.launch {
            val profile = withContext(Dispatchers.IO) { PosApi.fetchCompanyProfile() }
            if (!isAdded || !dialog.isShowing) return@launch
            dialog.setMessage(
                profile?.let {
                    getString(
                        R.string.company_details,
                        displayName(it.legalName.ifBlank { "Unnamed company" }),
                        it.companyCode ?: "—",
                        PosApi.currentUsername?.let(::displayName) ?: "—",
                    )
                } ?: getString(R.string.company_unavailable),
            )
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
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.company_users_title)
            .setView(usersScroll)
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

        fun loadUsers() {
            loading()
            viewLifecycleOwner.lifecycleScope.launch {
                val users = withContext(Dispatchers.IO) { PosApi.fetchCompanyUsers() }
                if (!isAdded || !dialog.isShowing) return@launch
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
            }
        }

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
                            Toast.makeText(requireContext(), R.string.company_user_created, Toast.LENGTH_SHORT).show()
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
                        Toast.makeText(
                            requireContext(),
                            if (result.imageCleanupPending) R.string.company_delete_success_images_pending
                            else R.string.company_delete_success,
                            Toast.LENGTH_LONG,
                        ).show()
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
                val name = content.upiName.text?.toString()?.trim().orEmpty()
                if (!vpaShape.matches(vpa)) {
                    content.upiStatus.visibility = View.VISIBLE
                    content.upiStatus.setText(R.string.business_upi_invalid)
                    return@setOnClickListener
                }
                viewLifecycleOwner.lifecycleScope.launch {
                    val ok = withContext(Dispatchers.IO) { PosApi.updateMerchantUpi(vpa, name) }
                    if (ok) {
                        merchantUpiVpa = vpa
                        Toast.makeText(requireContext(), R.string.business_upi_saved, Toast.LENGTH_SHORT).show()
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

    private fun showFirmSwitcher() {
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.firm_switch_dialog_title)
            .setMessage(R.string.firm_switch_loading)
            .setPositiveButton(R.string.firm_link_action, null) // set below to keep open
            .setNegativeButton(R.string.close, null)
            .create()
        dialog.show()
        dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            dialog.dismiss()
            showLinkCompany()
        }
        viewLifecycleOwner.lifecycleScope.launch {
            val companies = withContext(Dispatchers.IO) { PosApi.fetchLinkedCompanies() }
            if (!isAdded || !dialog.isShowing) return@launch
            if (companies == null) {
                dialog.setMessage(getString(R.string.firm_switch_load_failed))
                return@launch
            }
            dialog.setMessage(
                if (companies.isEmpty()) getString(R.string.firm_switch_load_failed)
                else companies.joinToString("\n\n") { c ->
                    val tag = if (c.current) " (${getString(R.string.firm_switch_current)})" else ""
                    "${c.companyName ?: c.companyCode ?: c.companyId}$tag\n${c.companyCode ?: ""} · ${c.username}"
                },
            )
            // A simple picker, consistent with StockFragment.showAdjustPicker: a
            // row-per-item list rather than a second custom layout for one dialog.
            val switchable = companies.filterNot { it.current }
            if (switchable.isNotEmpty()) {
                dialog.setOnShowListener { } // no-op; button already wired above
                dialog.dismiss()
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.firm_switch_dialog_title)
                    .setItems(
                        switchable.map { "${it.companyName ?: it.companyCode ?: it.companyId} · ${it.username}" }.toTypedArray(),
                    ) { _, which -> doSwitchCompany(switchable[which]) }
                    .setNeutralButton(R.string.firm_link_action) { _, _ -> showLinkCompany() }
                    .setNegativeButton(R.string.close, null)
                    .show()
            }
        }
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
                Toast.makeText(requireContext(), getString(R.string.login_success, session.username), Toast.LENGTH_SHORT).show()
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
                            Toast.makeText(requireContext(), R.string.firm_link_success, Toast.LENGTH_SHORT).show()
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
                            Toast.makeText(requireContext(), R.string.invoice_numbering_saved, Toast.LENGTH_SHORT).show()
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
                            Toast.makeText(requireContext(), R.string.settings_invoice_print_saved, Toast.LENGTH_SHORT).show()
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
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.recycle_bin_dialog_title)
            .setMessage(R.string.recycle_bin_loading)
            .setPositiveButton(R.string.close, null)
            .create()
        dialog.show()
        viewLifecycleOwner.lifecycleScope.launch {
            val inactive = withContext(Dispatchers.IO) { PosApi.fetchInactiveParties() }
            if (!isAdded || !dialog.isShowing) return@launch
            if (inactive == null) {
                dialog.setMessage(getString(R.string.recycle_bin_load_failed))
                return@launch
            }
            if (inactive.isEmpty()) {
                dialog.setMessage(getString(R.string.recycle_bin_empty))
                return@launch
            }
            dialog.dismiss()
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.recycle_bin_dialog_title)
            .setItems(inactive.map { "${displayName(it.name)} · ${it.code}" }.toTypedArray()) { _, which ->
                    confirmRestoreParty(inactive[which])
                }
                .setNegativeButton(R.string.close, null)
                .show()
        }
    }

    fun openRecycleBin() = showRecycleBin()

    private fun confirmRestoreParty(party: PosApi.Party) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(displayName(party.name))
            .setPositiveButton(R.string.recycle_bin_restore_action) { _, _ ->
                viewLifecycleOwner.lifecycleScope.launch {
                    val result = withContext(Dispatchers.IO) { PosApi.restoreParty(party.id) }
                    when (result) {
                        is PosApi.WriteResult.Ok ->
                            Toast.makeText(requireContext(), R.string.recycle_bin_restored, Toast.LENGTH_SHORT).show()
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
