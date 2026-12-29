package com.example.pos.ui.shell

import android.os.Bundle
import android.net.Uri
import android.content.Intent
import android.content.ActivityNotFoundException
import android.graphics.drawable.GradientDrawable
import android.text.InputFilter
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ImageView
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Spinner
import android.widget.ArrayAdapter
import android.widget.Toast
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import androidx.core.view.isVisible
import androidx.core.view.isGone
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import androidx.room.withTransaction
import androidx.activity.result.contract.ActivityResultContracts
import com.example.pos.BuildConfig
import com.example.pos.AppStoreListingPolicy
import com.example.pos.R
import com.example.pos.auth.SessionAuthPolicy
import com.example.pos.databinding.DialogLoginBinding
import com.example.pos.databinding.DialogCompanyCreateBinding
import com.example.pos.databinding.DialogInvoiceNumberingBinding
import com.example.pos.databinding.DialogPartyAccessBinding
import com.example.pos.databinding.DialogUpiSettingsBinding
import com.example.pos.databinding.FragmentPageBinding
import com.example.pos.databinding.ViewDashboardSnapshotBinding
import com.example.pos.data.PosDb
import com.example.pos.data.ReportSnapshotStore
import com.example.pos.data.LocalLedgerAccountEntity
import com.example.pos.data.LocalPurchaseOrderEntity
import com.example.pos.data.CompanyBackupPdf
import com.example.pos.data.CompanyExportBlockReason
import com.example.pos.data.companyExportBlockReason
import com.example.pos.net.PosApi
import com.example.pos.loan.LoanPaymentEntryPolicy
import com.example.pos.party.CustomerLookupPolicy
import com.example.pos.sync.OfflineDeviceKeyStore
import com.example.pos.sync.SyncWorker
import com.example.pos.ledger.LocalJournalLine
import com.example.pos.ledger.LocalJournalVoucherDraft
import com.example.pos.ledger.LocalManualJournalPolicy
import com.example.pos.ledger.LocalInvoiceNumberPolicy
import com.example.pos.ledger.LocalLedgerRepository
import com.example.pos.ledger.VoucherReferenceDisplayPolicy
import com.example.pos.ledger.LocalOtherIncomeDraft
import com.example.pos.ledger.LocalExpenseDraft
import com.example.pos.ledger.LocalCreditNoteLineRequest
import com.example.pos.ledger.LocalCreditNotePolicy
import com.example.pos.ledger.LocalCreditNotePostingDraft
import com.example.pos.ledger.LocalCreditNotePostingRepository
import com.example.pos.ledger.LocalGrnLineDraft
import com.example.pos.ledger.LocalGrnPostingDraft
import com.example.pos.ledger.LocalGrnPostingRepository
import com.example.pos.ledger.LocalPurchaseInvoiceDraft
import com.example.pos.ledger.LocalPurchaseInvoiceLineDraft
import com.example.pos.ledger.LocalPurchaseInvoiceMatchDraft
import com.example.pos.ledger.LocalPurchaseInvoicePostingRepository
import com.example.pos.ledger.LocalPurchaseInvoiceReceipt
import com.example.pos.ledger.LocalPurchaseDebitNoteAllocation
import com.example.pos.ledger.LocalPurchaseDebitNoteDraft
import com.example.pos.ledger.LocalPurchaseDebitNoteLineDraft
import com.example.pos.ledger.LocalPurchaseDebitNotePostingRepository
import com.example.pos.ledger.LocalPurchaseDebitNoteReceipt
import com.example.pos.ledger.LocalPurchaseDebitNoteReturnedLine
import com.example.pos.ui.ThemeDialog
import com.example.pos.ui.IndianDatePolicy
import com.example.pos.ui.IndianNumberPolicy
import com.example.pos.ui.SignaturePadView
import com.example.pos.ui.displayName
import com.example.pos.ui.serverErrorDisplayName
import com.example.pos.ui.masterRecordName
import com.example.pos.ui.titleCaseOnBlur
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.card.MaterialCardView
import com.google.android.material.tabs.TabLayout
import com.google.android.material.color.MaterialColors
import com.google.android.material.snackbar.Snackbar
import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.math.BigDecimal
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun companyProfileReadNeedsRetry(
    profile: Result<PosApi.CompanyProfile?>,
    phone: Result<String?>,
): Boolean = profile.isFailure || profile.getOrNull() == null || phone.isFailure

internal fun merchantUpiReadNeedsRetry(result: Result<PosApi.MerchantUpi?>): Boolean =
    result.isFailure || result.getOrNull() == null

/** Menu hub for company, reports, utilities, settings, and app information. */
class MoreFragment : BindingFragment<FragmentPageBinding>(FragmentPageBinding::inflate) {
    private data class PurchaseInvoiceLineDraft(
        val productId: String,
        val itemName: String,
        val quantity: Int,
        val taxablePaise: Long,
        val grnLineId: Long,
        val grnClientRef: String,
        val grnLineNumber: Int,
        val invoicePriceApprovalReason: String?,
    )

    private data class PurchaseInvoiceSaveOutcome(
        val write: PosApi.PurchaseWriteResult,
        val mirror: com.example.pos.ledger.LocalPurchaseInvoicePostResult?,
    )
    private data class PurchaseReturnableLine(val id: Int, val name: String, val returnableQty: Int)
    private data class PurchaseReturnableRecord(
        val id: Int,
        val clientRef: String?,
        val invoiceDate: String,
        val supplierName: String,
        val supplierInvoiceNo: String?,
        val lines: List<PurchaseReturnableLine>,
    )


    private val gstStateOptions = listOf(
        "01" to "Jammu and Kashmir", "02" to "Himachal Pradesh", "03" to "Punjab",
        "04" to "Chandigarh", "05" to "Uttarakhand", "06" to "Haryana",
        "07" to "Delhi", "08" to "Rajasthan", "09" to "Uttar Pradesh",
        "10" to "Bihar", "11" to "Sikkim", "12" to "Arunachal Pradesh",
        "13" to "Nagaland", "14" to "Manipur", "15" to "Mizoram",
        "16" to "Tripura", "17" to "Meghalaya", "18" to "Assam",
        "19" to "West Bengal", "20" to "Jharkhand", "21" to "Odisha",
        "22" to "Chhattisgarh", "23" to "Madhya Pradesh", "24" to "Gujarat",
        "25" to "Daman and Diu (legacy)", "26" to "Dadra and Nagar Haveli and Daman and Diu",
        "27" to "Maharashtra", "28" to "Andhra Pradesh (before division)",
        "29" to "Karnataka", "30" to "Goa", "31" to "Lakshadweep",
        "32" to "Kerala", "33" to "Tamil Nadu", "34" to "Puducherry",
        "35" to "Andaman and Nicobar Islands", "36" to "Telangana",
        "37" to "Andhra Pradesh", "38" to "Ladakh",
        "97" to "Other Territory", "99" to "Centre Jurisdiction",
    )

    private var merchantUpiVpa: String? = null
    private var companyProfile: PosApi.CompanyProfile? = null
    private var companyPhone: String? = null
    private var companyProfileLoadGeneration = 0L
    private var deviceSnapshotBinding: ViewDashboardSnapshotBinding? = null
    private var deviceSnapshotGeneration = 0L
    private var pendingCompanyExport: ByteArray? = null
    private var pendingCompanyRestore: String? = null
    private var signatureUploadHandler: ((Uri) -> Unit)? = null
    private val signatureImagePicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) signatureUploadHandler?.invoke(uri)
        signatureUploadHandler = null
    }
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
    private val companyRestoreLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) prepareCompanyRestore(uri)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        b.header.root.isGone = true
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
                it.companyCode?.let { code -> "Company code Â· $code" }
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
        if (PosApi.signedIn && PosApi.isAdmin) {
            Sections.row(
                business,
                R.drawable.ic_nav_books,
                getString(R.string.order_register_title),
                getString(R.string.order_register_subtitle),
            ) { showBusinessOrderRegister() }
            Sections.row(
                business,
                R.drawable.ic_nav_books,
                getString(R.string.grn_register_title),
                getString(R.string.grn_register_subtitle),
            ) { showLocalGrnRegister() }
            Sections.row(
                business,
                R.drawable.ic_nav_books,
                getString(R.string.order_create_title),
                getString(R.string.order_create_subtitle),
            ) { showOrderCreation() }
        }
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
        if (PosApi.signedIn && PosApi.isAdmin) {
            Sections.row(
                cash,
                R.drawable.ic_nav_books,
                getString(R.string.more_cash_in_hand_title),
                getString(R.string.report_cash_book_hint),
            ) { shell.openBookReport(BookReportKind.CASH_BOOK) }
            Sections.row(
                cash,
                R.drawable.ic_nav_books,
                getString(R.string.bank_accounts_title),
                getString(R.string.bank_accounts_subtitle),
            ) { shell.openBankAccounts() }
            Sections.row(
                cash,
                R.drawable.ic_nav_books,
                getString(R.string.cheques_title),
                getString(R.string.cheques_subtitle),
            ) { shell.openCheques() }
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

        val data = Sections.section(b.pageBody, getString(R.string.more_group_important_utilities))
        if (PosApi.signedIn) {
            Sections.row(
                data,
                R.drawable.ic_cloud,
                getString(R.string.firm_switch_title),
                getString(R.string.firm_switch_subtitle),
            ) { showFirmSwitcher() }
            val syncEnabled = SyncSharePresentationPolicy.isEnabled(
                signedIn = PosApi.signedIn,
                apiConfigured = PosApi.configured,
            )
            val syncStateLabel = getString(
                if (syncEnabled) R.string.more_sync_share_on else R.string.more_sync_share_off,
            )
            val syncPhone = companyPhone
            val syncShareRow = Sections.row(
                data,
                R.drawable.ic_cloud,
                getString(R.string.more_sync_share_title),
                SyncSharePresentationPolicy.phoneSubtitle(
                    syncPhone,
                    getString(R.string.more_sync_share_phone_missing),
                ),
                syncStateLabel,
            ) { showSyncAndShare(syncEnabled, syncPhone) }
            if (syncEnabled) {
                val density = resources.displayMetrics.density
                syncShareRow.rowTrailing.apply {
                    setTextAppearance(R.style.TextAppearance_Hisab_Label)
                    setPadding((8 * density).toInt(), (4 * density).toInt(), (8 * density).toInt(), (4 * density).toInt())
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = 20 * density
                        setColor(MaterialColors.getColor(syncShareRow.root, R.attr.hisabCreditText))
                    }
                    setTextColor(ContextCompat.getColor(context, R.color.feedback_success_text))
                }
            }
            if (syncEnabled && PosApi.isAdmin) {
                Sections.row(
                    data,
                    R.drawable.ic_cloud,
                    getString(R.string.offline_sync_devices_title),
                    getString(R.string.offline_sync_devices_subtitle),
                ) { showOfflineSyncDevices() }
            }
        }
        if (PosApi.signedIn && PosApi.isAdmin) {
            Sections.expandableGroup(
                container = data,
                icon = R.drawable.ic_cloud,
                title = getString(R.string.more_group_backup_restore),
                subtitle = getString(R.string.more_group_backup_restore_subtitle),
            ) { backupActions ->
                Sections.row(
                    backupActions,
                    R.drawable.ic_cloud,
                    getString(R.string.company_export_title),
                    getString(R.string.company_export_subtitle),
                ) { prepareCompanyExport() }
                Sections.row(
                    backupActions,
                    R.drawable.ic_cloud,
                    getString(R.string.company_restore_title),
                    getString(R.string.company_restore_subtitle),
                ) { chooseCompanyRestore() }
            }
        }

        Sections.expandableGroup(
            container = data,
            icon = R.drawable.ic_cloud,
            title = getString(R.string.more_group_utilities),
            subtitle = getString(R.string.more_group_utilities_subtitle),
        ) { utilityActions ->
            Sections.row(
                utilityActions,
                R.drawable.ic_cloud,
                getString(R.string.more_server),
                getString(
                    if (PosApi.configured) R.string.more_server_configured
                    else R.string.more_server_not_configured
                ),
            ) { showConnectionDetails() }

            val snapshot = ViewDashboardSnapshotBinding.inflate(layoutInflater, b.pageBody, false)
            deviceSnapshotBinding = snapshot
            utilityActions.addView(snapshot.root)
            snapshot.snapshotCachedMetric.setOnClickListener { shell.navigateTo(ShellDestination.STOCK) }
            snapshot.snapshotPendingMetric.setOnClickListener { shell.openSalesQueue() }
            snapshot.snapshotRejectedMetric.setOnClickListener { shell.openSalesQueue() }
            loadDeviceSnapshot(snapshot)
        }

        val others = Sections.section(b.pageBody, getString(R.string.more_group_others))
        Sections.row(
            others,
            R.drawable.ic_info,
            getString(R.string.app_name),
            getString(R.string.more_version, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE),
        )
        Sections.row(
            others,
            R.drawable.ic_info,
            getString(R.string.more_rate_app),
            getString(R.string.more_rate_app_subtitle),
        ) { openStoreListing() }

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
            addSearchableSetting(
                R.drawable.ic_cloud,
                R.string.settings_tax_gst,
                getString(R.string.settings_tax_gst_description),
            ) { showCompanyProfile() }
            if (PosApi.isAdmin) {
                addSearchableSetting(
                    R.drawable.ic_nav_books,
                    R.string.settings_invoice_print,
                    getString(R.string.settings_invoice_print_description),
                ) { showBillFormatSettings() }
                addSearchableSetting(
                    R.drawable.ic_cloud,
                    R.string.party_reminder_settings_title,
                    getString(R.string.party_reminder_search_description),
                ) { shell.openPartyReminderSettings() }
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

    private fun isCurrentDeviceSnapshotScope(companyId: String?, sessionId: String?): Boolean =
        CustomerLookupPolicy.isUnchangedScope(
            companyId,
            sessionId,
            PosApi.currentCompanyId,
            PosApi.currentSessionScopeId,
        )

    private fun loadDeviceSnapshot(snapshot: ViewDashboardSnapshotBinding) {
        val requestCompanyId = PosApi.currentCompanyId
        val requestSessionId = PosApi.currentSessionScopeId
        val request = ++deviceSnapshotGeneration
        with(snapshot) {
            snapshotProgress.isVisible = true
            snapshotLoading.isVisible = true
            snapshotMetrics.isVisible = false
            snapshotEmpty.root.isVisible = false
            snapshotRetry.isVisible = false
        }
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val context = requireContext()
                val result = withContext(Dispatchers.IO) {
                    PosDb.switchCatalogScope(context, requestCompanyId)
                    val db = PosDb.get(context)
                    db.withTransaction {
                        val dao = db.dao()
                        Triple(dao.products().size, dao.pendingCount(), dao.failedCount())
                    }
                }
                if (!isAdded || deviceSnapshotBinding !== snapshot || request != deviceSnapshotGeneration) return@launch
                if (!isCurrentDeviceSnapshotScope(requestCompanyId, requestSessionId)) {
                    loadDeviceSnapshot(snapshot)
                    return@launch
                }
                with(snapshot) {
                    snapshotProgress.isVisible = false
                    snapshotLoading.isVisible = false
                    snapshotEmpty.root.isVisible = false
                    snapshotMetrics.isVisible = true
                    snapshotRetry.isVisible = false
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
                if (!isCurrentDeviceSnapshotScope(requestCompanyId, requestSessionId)) {
                    loadDeviceSnapshot(snapshot)
                    return@launch
                }
                with(snapshot) {
                    snapshotProgress.isVisible = false
                    snapshotLoading.isVisible = false
                    snapshotMetrics.isVisible = false
                    snapshotEmpty.emptyIcon.setImageResource(R.drawable.ic_info)
                    snapshotEmpty.emptyTitle.setText(R.string.home_snapshot_error_title)
                    snapshotEmpty.emptyBody.setText(R.string.home_snapshot_error_body)
                    snapshotEmpty.root.isVisible = true
                    snapshotRetry.isVisible = true
                    snapshotRetry.setOnClickListener { loadDeviceSnapshot(snapshot) }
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
        val requestCompany = PosApi.currentCompanyId
        val requestSession = PosApi.customerLookupSessionId
        viewLifecycleOwner.lifecycleScope.launch {
            val queueState = withContext(Dispatchers.IO) {
                SuspendFallbackPolicy.capture {
                    val dao = PosDb.get(context).dao()
                    dao.pendingCount() to dao.failedCount()
                }
            }.getOrNull()
            if (!isAdded) return@launch
            if (requestCompany != PosApi.currentCompanyId || requestSession != PosApi.customerLookupSessionId) {
                prepareCompanyExport()
                return@launch
            }
            when (companyExportBlockReason(
                signedIn = PosApi.signedIn,
                isAdmin = PosApi.isAdmin,
                pendingSales = queueState?.first,
                failedSales = queueState?.second,
            )) {
                CompanyExportBlockReason.SIGN_IN_REQUIRED -> showCompanyExportMessage(R.string.company_export_signin_required)
                CompanyExportBlockReason.ADMIN_REQUIRED -> showCompanyExportMessage(R.string.company_export_admin_required)
                CompanyExportBlockReason.QUEUE_STATUS_UNAVAILABLE -> showCompanyExportQueueReadError()
                CompanyExportBlockReason.PENDING_SALES -> showCompanyExportMessage(R.string.company_export_pending_sales)
                CompanyExportBlockReason.FAILED_SALES -> showCompanyExportMessage(R.string.company_export_failed_sales)
                null -> chooseCompanyExportFormat()
            }
        }
    }

    private fun showCompanyExportQueueReadError() {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.company_export_title)
            .setMessage(R.string.company_export_queue_check_failed)
            .setNegativeButton(R.string.close, null)
            .setPositiveButton(R.string.company_users_retry) { _, _ -> prepareCompanyExport() }
            .show()
    }

    private fun chooseCompanyRestore() {
        if (!PosApi.signedIn) {
            showCompanyExportMessage(R.string.login_signed_out)
            return
        }
        if (!PosApi.isAdmin) {
            showCompanyExportMessage(R.string.company_export_admin_required)
            return
        }
        companyRestoreLauncher.launch(arrayOf("application/json", "text/json"))
    }

    private fun prepareCompanyRestore(uri: Uri) {
        val context = requireContext()
        val requestCompany = PosApi.currentCompanyId
        val requestSession = PosApi.customerLookupSessionId
        viewLifecycleOwner.lifecycleScope.launch {
            val payload = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        val output = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(8 * 1024)
                        var total = 0
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            total += count
                            require(total <= 50 * 1024 * 1024) { "Backup file exceeds 50 MB" }
                            output.write(buffer, 0, count)
                        }
                        require(total > 0) { "Backup file is empty" }
                        output.toByteArray().toString(Charsets.UTF_8)
                    } ?: error("Could not open the selected backup")
                }.getOrElse { error -> error.message ?: "Could not read the selected backup" }
            }
            if (!isAdded) return@launch
            if (requestCompany != PosApi.currentCompanyId || requestSession != PosApi.customerLookupSessionId ||
                !PosApi.signedIn || !PosApi.isAdmin
            ) return@launch
            if (payload.startsWith("Could not ") || payload.startsWith("Backup file ")) {
                showCompanyRestoreMessage(payload)
                return@launch
            }
            val preview = runCatching {
                val root = org.json.JSONObject(payload)
                require(root.getString("format") == "hisab-company-backup" && root.getInt("schema_version") == 1)
                require(root.getString("company_id") == requestCompany)
                val companies = root.getJSONObject("datasets").getJSONArray("companies")
                require(companies.length() == 1)
                val name = companies.getJSONObject(0).optString("legal_name").ifBlank {
                    companies.getJSONObject(0).optString("name", requestCompany)
                }
                "$name\n${root.optString("exported_at")}".trimEnd()
            }.getOrElse {
                showCompanyRestoreMessage(getString(R.string.company_restore_invalid))
                return@launch
            }
            pendingCompanyRestore = payload
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.company_restore_title)
                .setMessage(getString(R.string.company_restore_confirm, preview))
                .setNegativeButton(R.string.cancel) { _, _ -> pendingCompanyRestore = null }
                .setPositiveButton(R.string.company_restore_action) { _, _ -> submitCompanyRestore(requestCompany, requestSession) }
                .setOnCancelListener { pendingCompanyRestore = null }
                .show()
        }
    }

    private fun submitCompanyRestore(companyId: String?, sessionId: String?) {
        val payload = pendingCompanyRestore ?: return
        pendingCompanyRestore = null
        val progress = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.company_restore_title)
            .setMessage(R.string.company_restore_loading)
            .setCancelable(false)
            .create()
        progress.show()
        viewLifecycleOwner.lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { PosApi.restoreCompanyBackup(payload) }
            if (!isAdded) return@launch
            progress.dismiss()
            if (companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId ||
                !PosApi.signedIn || !PosApi.isAdmin
            ) return@launch
            if (result == null) showCompanyRestoreMessage(getString(R.string.company_restore_conflict_or_failed))
            else Sections.success(b.root, getString(R.string.company_restore_success, result))
        }
    }

    private fun showCompanyRestoreMessage(message: String) {
        if (!isAdded) return
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.company_restore_title)
            .setMessage(message)
            .setPositiveButton(R.string.close, null)
            .show()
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
        val dialog = android.app.Dialog(requireContext()).apply {
            setContentView(content.root)
            setCancelable(true)
        }
        content.loginSubmit.setOnClickListener {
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
            content.loginSubmit.isEnabled = false
            content.loginStatus.visibility = View.VISIBLE
            content.loginStatus.setText(R.string.login_in_progress)
            viewLifecycleOwner.lifecycleScope.launch {
                when (val result = withContext(Dispatchers.IO) {
                    PosApi.login(companyCode, username, password)
                }) {
                    is PosApi.LoginResult.SignedIn -> {
                        Sections.success(b.root, getString(R.string.login_success, result.session.username))
                        dialog.dismiss()
                        onCompanyChanged(result.session.companyId, navigateHomeOnCompletion = true)
                    }
                    is PosApi.LoginResult.Challenge -> {
                        dialog.dismiss()
                        showSecondFactor(result)
                    }
                    PosApi.LoginResult.Failed -> {
                        val message = PosApi.lastLoginError?.let(::serverErrorDisplayName)
                            ?: getString(R.string.login_failed)
                        content.loginStatus.setText(message)
                        content.loginSubmit.isEnabled = true
                    }
                }
            }
        }
        // Company creation remains the existing, separate signup flow.
        content.loginRegister.setOnClickListener {
            dialog.dismiss()
            showSignupChoice()
        }
        showAuthScreen(dialog)
    }

    /**
     * Second step of a person-level login. No session exists until the server
     * accepts the authenticator code, an emailed code, or a recovery code.
     */
    private fun showSecondFactor(challenge: PosApi.LoginResult.Challenge) {
        val context = requireContext()
        val binding = com.example.pos.databinding.ScreenSecondFactorBinding.inflate(layoutInflater)
        var current = challenge
        var recoveryMode = false
        val codeFrame = binding.secondFactorCodeFrame
        val codeField = TextInputEditText(context).apply {
            hint = getString(R.string.second_factor_totp_hint)
            inputType = InputType.TYPE_CLASS_NUMBER
            filters = arrayOf(InputFilter { source, start, end, dest, dstart, dend ->
                if (start == end) return@InputFilter null
                val digits = buildString {
                    for (index in start until end) {
                        val character = source[index]
                        if (character in '0'..'9') append(character)
                    }
                }
                val retained = dest.length - (dend - dstart)
                digits.take((6 - retained).coerceAtLeast(0))
            })
            isSingleLine = true
            isCursorVisible = false
            gravity = android.view.Gravity.CENTER
            setAutofillHints("smsOTPCode")
            minHeight = context.dp(52)
            contentDescription = getString(R.string.second_factor_hint)
        }
        val codeCells = (0 until 6).map { index ->
            TextView(context).apply {
                gravity = android.view.Gravity.CENTER
                textSize = 20f
                typeface = androidx.core.content.res.ResourcesCompat.getFont(context, R.font.navi_body_demibold)
                setTextColor(MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnSurface, "colorOnSurface"))
                contentDescription = getString(R.string.second_factor_hint)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = context.dp(12).toFloat()
                    setColor(MaterialColors.getColor(context, com.google.android.material.R.attr.colorSurface, "colorSurface"))
                    setStroke(context.dp(1), MaterialColors.getColor(context, com.google.android.material.R.attr.colorOutline, "colorOutline"))
                }
                layoutParams = LinearLayout.LayoutParams(0, context.dp(52), 1f).apply {
                    if (index > 0) marginStart = context.dp(6)
                }
            }
        }
        val cellRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER
            codeCells.forEach { addView(it) }
            contentDescription = getString(R.string.second_factor_hint)
        }
        codeFrame.addView(cellRow, FrameLayout.LayoutParams(-1, context.dp(52)))
        codeFrame.addView(codeField, FrameLayout.LayoutParams(-1, context.dp(52)))
        val successStamp = TextView(context).apply {
            setText(R.string.second_factor_verified)
            gravity = android.view.Gravity.CENTER
            textSize = 17f
            typeface = androidx.core.content.res.ResourcesCompat.getFont(context, R.font.navi_body_demibold)
            setTextColor(MaterialColors.getColor(context, com.google.android.material.R.attr.colorPrimary, "colorPrimary"))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = context.dp(14).toFloat()
                setColor(MaterialColors.getColor(context, com.google.android.material.R.attr.colorPrimaryContainer, "colorPrimaryContainer"))
                setStroke(context.dp(1), MaterialColors.getColor(context, com.google.android.material.R.attr.colorPrimary, "colorPrimary"))
            }
            visibility = View.GONE
            contentDescription = getString(R.string.second_factor_verified)
        }
        codeFrame.addView(successStamp, FrameLayout.LayoutParams(-1, -1))
        codeField.setTextColor(android.graphics.Color.TRANSPARENT)
        codeField.setHintTextColor(android.graphics.Color.TRANSPARENT)
        codeField.background = null
        codeField.doAfterTextChanged { editable ->
            val digits = editable?.toString().orEmpty().filter(Char::isDigit).take(6)
            codeCells.forEachIndexed { index, cell -> cell.text = digits.getOrNull(index)?.toString().orEmpty() }
        }
        val recoveryInput = binding.secondFactorRecoveryLayout
        val recoveryField = binding.secondFactorRecoveryField
        val modeButton = binding.secondFactorMode
        val status = binding.secondFactorStatus
        val submit = binding.secondFactorSubmit
        val dialog = android.app.Dialog(context).apply {
            setContentView(binding.root)
            setCancelable(true)
        }
        if (current.factor == SessionAuthPolicy.LoginFactor.EMAIL) {
            binding.secondFactorCodeLabel.setText(R.string.second_factor_email_hint)
        } else {
            binding.secondFactorEmailAction.visibility = View.VISIBLE
        }
        binding.secondFactorBack.setOnClickListener { dialog.dismiss() }
        modeButton.setOnClickListener {
            recoveryMode = !recoveryMode
            codeFrame.visibility = if (recoveryMode) View.GONE else View.VISIBLE
            recoveryInput.visibility = if (recoveryMode) View.VISIBLE else View.GONE
            binding.secondFactorCodeLabel.visibility = if (recoveryMode) View.GONE else View.VISIBLE
            binding.secondFactorCodeHelp.visibility = if (recoveryMode) View.GONE else View.VISIBLE
            codeField.text?.clear()
            recoveryField.text?.clear()
            modeButton.setText(if (recoveryMode) R.string.second_factor_use_code else R.string.second_factor_use_recovery)
            if (recoveryMode) recoveryField.requestFocus() else codeField.requestFocus()
        }
        if (challenge.factor == SessionAuthPolicy.LoginFactor.TOTP) {
            binding.secondFactorEmailAction.setOnClickListener {
                viewLifecycleOwner.lifecycleScope.launch {
                    val next = withContext(Dispatchers.IO) { PosApi.requestEmailCode(current.challengeId) }
                    if (next != null) {
                        current = PosApi.LoginResult.Challenge(
                            next, SessionAuthPolicy.LoginFactor.EMAIL, listOf("email_otp"),
                        )
                        codeField.text?.clear()
                        binding.secondFactorCodeLabel.setText(R.string.second_factor_email_hint)
                        status.visibility = View.VISIBLE
                        status.setText(R.string.second_factor_email_sent)
                    } else {
                        status.visibility = View.VISIBLE
                        status.setText(PosApi.lastLoginError?.let(::serverErrorDisplayName) ?: getString(R.string.login_failed))
                    }
                }
            }
        }
        fun revealVerificationStamp() {
            successStamp.visibility = View.VISIBLE
            successStamp.alpha = 0f
            successStamp.scaleX = 0.45f
            successStamp.scaleY = 0.45f
            successStamp.rotation = -12f
            successStamp.translationY = context.dp(10).toFloat()
            successStamp.announceForAccessibility(getString(R.string.second_factor_verified))
            successStamp.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .rotation(0f)
                .translationY(0f)
                .setInterpolator(android.view.animation.OvershootInterpolator(1.35f))
                .setDuration(460)
                .start()
        }
        submit.setOnClickListener {
            val raw = if (recoveryMode) recoveryField.text?.toString()?.trim().orEmpty()
                else codeField.text?.toString()?.trim().orEmpty()
            val sixDigit = if (recoveryMode) null else SessionAuthPolicy.verificationCode(raw)
            if ((!recoveryMode && sixDigit == null) || (recoveryMode && raw.isBlank())) {
                status.visibility = View.VISIBLE
                status.setText(
                    if (current.factor == SessionAuthPolicy.LoginFactor.EMAIL) R.string.second_factor_email_invalid
                    else R.string.second_factor_totp_invalid,
                )
                if (!recoveryMode) codeCells.forEachIndexed { index, cell ->
                    cell.animate().setStartDelay(index * 45L).rotation(-7f).translationY(context.dp(7).toFloat())
                        .setDuration(105).withEndAction {
                            cell.animate().rotation(0f).translationY(0f).setStartDelay(0).setDuration(130).start()
                        }.start()
                }
                return@setOnClickListener
            }
            submit.isEnabled = false
            status.visibility = View.VISIBLE
            status.setText(R.string.login_in_progress)
            val animating = if (recoveryMode) recoveryInput else codeFrame
            animating.animate().scaleX(0.82f).scaleY(0.88f).setDuration(150).withEndAction {
                viewLifecycleOwner.lifecycleScope.launch {
                    val session = withContext(Dispatchers.IO) {
                        if (sixDigit != null) PosApi.verifyLogin(current.challengeId, sixDigit)
                        else PosApi.verifyRecovery(current.challengeId, raw)
                    }
                    if (!isAdded || !dialog.isShowing) return@launch
                    if (session == null) {
                        animating.animate().scaleX(1f).scaleY(1f).setDuration(140).start()
                        submit.isEnabled = true
                        status.setText(
                            if (current.factor == SessionAuthPolicy.LoginFactor.EMAIL) R.string.second_factor_email_invalid
                            else R.string.second_factor_totp_invalid,
                        )
                        if (!recoveryMode) codeCells.forEachIndexed { index, cell ->
                            cell.animate().setStartDelay(index * 45L).rotation(-7f).translationY(context.dp(7).toFloat())
                                .setDuration(105).withEndAction {
                                    cell.animate().rotation(0f).translationY(0f).setStartDelay(0).setDuration(130).start()
                                }.start()
                        }
                    } else {
                        submit.text = getString(R.string.second_factor_verified)
                        submit.isEnabled = false
                        status.visibility = View.GONE
                        submit.animate().scaleX(1.04f).scaleY(1.04f).setDuration(150).withEndAction {
                            submit.animate().scaleX(1f).scaleY(1f).setDuration(140).start()
                        }.start()
                        if (recoveryMode) {
                            recoveryInput.visibility = View.GONE
                            codeFrame.visibility = View.VISIBLE
                            cellRow.visibility = View.GONE
                            revealVerificationStamp()
                        } else {
                            val rowCenter = cellRow.width / 2f
                            codeCells.forEachIndexed { index, cell ->
                                val convergeBy = rowCenter - (cell.left + cell.width / 2f)
                                cell.animate()
                                    .translationX(convergeBy)
                                    .scaleX(0.18f)
                                    .scaleY(0.18f)
                                    .alpha(0f)
                                    .setStartDelay(index * 42L)
                                    .setDuration(240)
                                    .withEndAction {
                                        if (index == codeCells.lastIndex) {
                                            cellRow.visibility = View.GONE
                                            codeField.visibility = View.GONE
                                            revealVerificationStamp()
                                        }
                                    }
                                    .start()
                            }
                        }
                        kotlinx.coroutines.delay(1_050)
                        if (!isAdded || !dialog.isShowing) return@launch
                        dialog.dismiss()
                        onCompanyChanged(session.companyId, navigateHomeOnCompletion = true)
                    }
                }
            }.start()
        }
        showAuthScreen(dialog)
    }

    /** Enroll an authenticator app; the recovery codes are shown exactly once. */
    private fun showTotpSetup() {
        val context = requireContext()
        val input = TextInputLayout(context).apply { hint = getString(R.string.login_password_hint) }
        val password = TextInputEditText(context).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            minHeight = context.dp(52)
            typeface = androidx.core.content.res.ResourcesCompat.getFont(context, R.font.navi_body_regular)
        }
        input.addView(password)
        val status = securityStatus(context).apply { visibility = View.GONE }
        val continueButton = MaterialButton(context).apply {
            setText(R.string.auth_continue)
            isAllCaps = false
            minHeight = context.dp(54)
        }
        val close = authLink(context, R.string.close)
        val page = authPage(
            context,
            getString(R.string.auth_protect_eyebrow),
            getString(R.string.two_factor_setup_tile_heading),
            getString(R.string.two_factor_tile_description),
            TextView(context).apply {
                setText(R.string.two_factor_password_prompt)
                setTextAppearance(R.style.TextAppearance_Hisab_Body)
            },
            input,
            status,
            continueButton,
            close,
        )
        val dialog = android.app.Dialog(context).apply {
            setContentView(page)
            setCancelable(true)
        }
        close.setOnClickListener { dialog.dismiss() }
        continueButton.setOnClickListener {
            val enteredPassword = password.text?.toString().orEmpty()
            if (enteredPassword.isBlank()) {
                input.error = getString(R.string.login_password_hint)
                return@setOnClickListener
            }
            input.error = null
            continueButton.isEnabled = false
            status.visibility = View.VISIBLE
            status.setText(R.string.login_in_progress)
            viewLifecycleOwner.lifecycleScope.launch {
                val enrollment = withContext(Dispatchers.IO) {
                    PosApi.startTotp(enteredPassword)
                }
                if (!isAdded || !dialog.isShowing) return@launch
                if (enrollment.enrollment == null) {
                    status.text = enrollment.error ?: getString(R.string.login_failed)
                    continueButton.isEnabled = true
                } else {
                    dialog.dismiss()
                    showTotpConfirm(enrollment.enrollment)
                }
            }
        }
        showAuthScreen(dialog)
    }

    private fun showTotpConfirm(enrollment: PosApi.TotpEnrollment) {
        val context = requireContext()
        val input = TextInputLayout(context).apply { hint = getString(R.string.second_factor_totp_hint) }
        val field = TextInputEditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            filters = arrayOf(InputFilter.LengthFilter(6))
            typeface = androidx.core.content.res.ResourcesCompat.getFont(context, R.font.navi_body_regular)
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
        val continueButton = MaterialButton(context).apply {
            setText(R.string.auth_confirm_continue)
            isAllCaps = false
            minHeight = context.dp(54)
        }
        val close = authLink(context, R.string.close)
        val page = authPage(
            context,
            getString(R.string.auth_protect_eyebrow),
            getString(R.string.two_factor_confirm_tile_heading),
            getString(R.string.two_factor_secret_caption),
            secret,
            input,
            status,
            continueButton,
            close,
        )
        val dialog = android.app.Dialog(context).apply {
            setContentView(page)
            setCancelable(true)
        }
        close.setOnClickListener { dialog.dismiss() }
        continueButton.setOnClickListener {
            val code = SessionAuthPolicy.verificationCode(field.text?.toString().orEmpty())
            if (code == null) {
                status.visibility = View.VISIBLE
                status.setText(R.string.second_factor_totp_invalid)
                return@setOnClickListener
            }
            continueButton.isEnabled = false
            status.visibility = View.VISIBLE
            status.setText(R.string.login_in_progress)
            viewLifecycleOwner.lifecycleScope.launch {
                val codes = withContext(Dispatchers.IO) { PosApi.confirmTotp(code) }
                if (!isAdded || !dialog.isShowing) return@launch
                if (codes == null) {
                    status.setText(PosApi.lastLoginError?.let(::serverErrorDisplayName) ?: getString(R.string.second_factor_totp_invalid))
                    continueButton.isEnabled = true
                } else {
                    dialog.dismiss()
                    showTotpRecovery(codes)
                }
            }
        }
        showAuthScreen(dialog)
    }

    private fun showTotpRecovery(codes: List<String>) {
        val context = requireContext()
        val recoveryCodes = TextView(context).apply {
            text = codes.joinToString("\n")
            typeface = android.graphics.Typeface.MONOSPACE
            textSize = 16f
            setTextColor(context.getColor(R.color.color_text_primary))
            setTextIsSelectable(true)
            setPadding(context.dp(16), context.dp(16), context.dp(16), context.dp(16))
            background = context.getDrawable(R.drawable.panel_background)
        }
        val close = MaterialButton(context).apply {
            setText(R.string.close)
            isAllCaps = false
            minHeight = context.dp(54)
        }
        val page = authPage(
            context,
            getString(R.string.auth_recovery_eyebrow),
            getString(R.string.two_factor_recovery_title),
            getString(R.string.two_factor_recovery_tile_description),
            recoveryCodes,
            close,
        )
        val dialog = android.app.Dialog(context).apply {
            setContentView(page)
            setCancelable(true)
            setOnDismissListener {
                view?.let { Sections.success(it, getString(R.string.two_factor_enabled)) }
            }
        }
        close.setOnClickListener { dialog.dismiss() }
        showAuthScreen(dialog)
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
        val context = requireContext()
        val (page, content) = authStepPage(
            getString(R.string.auth_create_eyebrow),
            getString(R.string.signup_choice_title),
            getString(R.string.auth_create_lead),
        )
        val dialog = android.app.Dialog(context).apply { setContentView(page) }
        content.addView(authPrimaryButton(context, R.string.signup_choice_email).apply {
            setOnClickListener { dialog.dismiss(); showEmailSignup() }
        }, authButtonParams())
        content.addView(authSecondaryButton(context, R.string.signup_choice_direct).apply {
            setOnClickListener { dialog.dismiss(); showCreateCompany() }
        }, authButtonParams(top = 8))
        content.addView(authSecondaryButton(context, R.string.auth_back_to_sign_in).apply {
            setOnClickListener { dialog.dismiss(); showLogin() }
        }, authButtonParams(top = 8))
        showAuthScreen(dialog)
    }

    private fun authStepPage(
        eyebrow: CharSequence,
        title: CharSequence,
        lead: CharSequence,
    ): Pair<androidx.core.widget.NestedScrollView, LinearLayout> {
        val context = requireContext()
        val page = authPage(context, eyebrow.toString(), title.toString(), lead.toString())
            as androidx.core.widget.NestedScrollView
        val content = page.getChildAt(0) as LinearLayout
        return page to content
    }

    private fun authSpacingParams(top: Int) = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
    ).apply { topMargin = dp(top) }

    private fun authButtonParams(top: Int = 0) = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, dp(54),
    ).apply { topMargin = dp(top) }

    private fun authPrimaryButton(context: android.content.Context, label: Int) =
        com.google.android.material.button.MaterialButton(context).apply {
            setText(label)
            isAllCaps = false
            textSize = 16f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            cornerRadius = dp(14)
        }

    private fun authSecondaryButton(context: android.content.Context, label: Int) = authLink(context, label)

    private fun authStatusView(context: android.content.Context) = TextView(context).apply {
        setTextAppearance(R.style.TextAppearance_Hisab_Label)
        setTextColor(com.google.android.material.color.MaterialColors.getColor(
            context, com.google.android.material.R.attr.colorError, "colorError",
        ))
        visibility = View.GONE
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }

    /** Step 1 of the Vyapar-style onboarding: prove the email first. */
    private fun showEmailSignup() {
        val context = requireContext()
        val input = TextInputLayout(context).apply {
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
            hint = getString(R.string.signup_email_hint)
        }
        val email = TextInputEditText(context).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            setSingleLine(true)
        }
        input.addView(email)
        val status = authStatusView(context)
        val (page, content) = authStepPage(
            getString(R.string.auth_create_eyebrow),
            getString(R.string.signup_choice_title),
            getString(R.string.signup_email_prompt),
        )
        content.addView(input, authSpacingParams(24))
        content.addView(status, authSpacingParams(8))
        val submit = authPrimaryButton(context, R.string.login_action)
        content.addView(submit, authButtonParams(18))
        val dialog = android.app.Dialog(context).apply { setContentView(page) }
        content.addView(authSecondaryButton(context, R.string.close).apply {
            setOnClickListener { dialog.dismiss() }
        }, authButtonParams(8))
        submit.setOnClickListener signupSubmit@{
            val address = email.text?.toString()?.trim().orEmpty()
            if (!address.contains('@') || address.length < 5) {
                status.visibility = View.VISIBLE
                status.setText(R.string.signup_failed)
                return@signupSubmit
            }
            status.visibility = View.VISIBLE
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
        showAuthScreen(dialog)
    }

    /** Step 2: the emailed 6-digit code. */
    private fun showSignupVerify(emailAddress: String, challengeId: String) {
        val context = requireContext()
        val input = TextInputLayout(context).apply {
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
            hint = getString(R.string.second_factor_email_hint)
        }
        val codeField = TextInputEditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            filters = arrayOf(InputFilter { source, start, end, dest, dstart, dend ->
                if (start == end) return@InputFilter null
                val digits = buildString {
                    for (index in start until end) if (source[index] in '0'..'9') append(source[index])
                }
                digits.take((6 - (dest.length - (dend - dstart))).coerceAtLeast(0))
            })
            setSingleLine(true)
            setAutofillHints("smsOTPCode")
        }
        input.addView(codeField)
        val status = authStatusView(context).apply {
            visibility = View.VISIBLE
            setText(R.string.signup_email_sent)
        }
        val (page, pageContent) = authStepPage(
            getString(R.string.auth_create_verify_eyebrow),
            getString(R.string.auth_verify_title),
            getString(R.string.signup_otp_prompt, emailAddress),
        )
        pageContent.addView(input, authSpacingParams(24))
        pageContent.addView(status, authSpacingParams(8))
        val submit = authPrimaryButton(context, R.string.login_action)
        pageContent.addView(submit, authButtonParams(18))
        val dialog = android.app.Dialog(context).apply { setContentView(page) }
        pageContent.addView(authSecondaryButton(context, R.string.close).apply {
            setOnClickListener { dialog.dismiss() }
        }, authButtonParams(8))
        submit.setOnClickListener signupVerify@{
            val code = SessionAuthPolicy.verificationCode(codeField.text?.toString().orEmpty())
            if (code == null) {
                status.setText(R.string.second_factor_email_invalid)
                return@signupVerify
            }
            status.setText(R.string.login_in_progress)
            viewLifecycleOwner.lifecycleScope.launch {
                val token = withContext(Dispatchers.IO) { PosApi.signupVerify(challengeId, code) }
                if (token == null) {
                    status.setText(PosApi.lastLoginError?.let(::serverErrorDisplayName) ?: getString(R.string.second_factor_email_invalid))
                } else {
                    dialog.dismiss()
                    showSignupIdentity(token)
                }
            }
        }
        showAuthScreen(dialog)
    }

    /** Step 3: global username/password and the first company profile. */
    private fun showSignupIdentity(signupToken: String) {
        val context = requireContext()
        fun field(
            hint: String,
            kind: Int = InputType.TYPE_CLASS_TEXT,
        ): Pair<TextInputLayout, TextInputEditText> {
            val layout = TextInputLayout(context).apply {
                boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
                this.hint = hint
            }
            val edit = TextInputEditText(context).apply {
                inputType = kind
                setSingleLine(true)
            }
            layout.addView(edit)
            return layout to edit
        }
        val usernameField = field(getString(R.string.login_username_hint))
        val username = usernameField.second
        val passwordField = field(
            getString(R.string.login_password_hint),
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
        ).also { it.first.endIconMode = TextInputLayout.END_ICON_PASSWORD_TOGGLE }
        val password = passwordField.second
        val companyCodeField = field(getString(R.string.login_company_code_hint))
        val companyCode = companyCodeField.second
        val legalNameField = field(getString(R.string.company_legal_name_hint))
        val legalName = legalNameField.second
        legalName.titleCaseOnBlur()
        val gstinField = field(getString(R.string.signup_gstin_hint))
        val gstin = gstinField.second
        val stateCodeField = field(
            getString(R.string.signup_state_hint),
            InputType.TYPE_CLASS_NUMBER,
        )
        val stateCode = stateCodeField.second
        val addressField = field(getString(R.string.signup_address_hint))
        val address = addressField.second
        val status = authStatusView(context)
        val (page, pageContent) = authStepPage(
            getString(R.string.auth_create_eyebrow),
            getString(R.string.signup_choice_title),
            getString(R.string.signup_identity_prompt),
        )
        listOf(usernameField, passwordField, companyCodeField, legalNameField, gstinField, stateCodeField, addressField)
            .forEach { (layout, _) -> pageContent.addView(layout, authSpacingParams(12)) }
        pageContent.addView(status, authSpacingParams(8))
        val submit = authPrimaryButton(context, R.string.login_action)
        pageContent.addView(submit, authButtonParams(18))
        val dialog = android.app.Dialog(context).apply { setContentView(page) }
        pageContent.addView(authSecondaryButton(context, R.string.close).apply {
            setOnClickListener { dialog.dismiss() }
        }, authButtonParams(8))
        submit.setOnClickListener signupComplete@{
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
                status.visibility = View.VISIBLE
                status.text = problem
                return@signupComplete
            }
            status.visibility = View.VISIBLE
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
                    status.setText(PosApi.lastLoginError?.let(::serverErrorDisplayName) ?: getString(R.string.signup_failed))
                } else {
                    Sections.success(b.root, getString(R.string.login_success, session.username))
                    dialog.dismiss()
                    onCompanyChanged(session.companyId)
                }
            }
        }
        showAuthScreen(dialog)
    }

    private fun showCreateCompany() {
        val content = DialogCompanyCreateBinding.inflate(layoutInflater)
        content.companyLegalName.titleCaseOnBlur()
        val context = requireContext()
        val (page, pageContent) = authStepPage(
            getString(R.string.auth_create_eyebrow),
            getString(R.string.company_create_title),
            getString(R.string.auth_create_lead),
        )
        pageContent.addView(content.root, authSpacingParams(20))
        val submit = authPrimaryButton(context, R.string.company_create_action)
        pageContent.addView(submit, authButtonParams(18))
        val dialog = android.app.Dialog(context).apply { setContentView(page) }
        pageContent.addView(authSecondaryButton(context, R.string.close).apply {
            setOnClickListener { dialog.dismiss() }
        }, authButtonParams(8))
        submit.setOnClickListener createCompany@{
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
                return@createCompany
            }
            content.companyStatus.visibility = View.VISIBLE
            content.companyStatus.setText(R.string.company_create_in_progress)
            submit.isEnabled = false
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
                    submit.isEnabled = true
                }
            }
        }
        showAuthScreen(dialog)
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
                    companyPhone = null
                    Sections.success(b.root, getString(R.string.login_signed_out_toast))
                    render()
                }
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun signatureDataUrl(bitmap: android.graphics.Bitmap): String? = runCatching {
        val output = android.graphics.Bitmap.createBitmap(512, 192, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(output)
        canvas.drawColor(android.graphics.Color.WHITE)
        val scale = minOf(512f / bitmap.width.coerceAtLeast(1), 192f / bitmap.height.coerceAtLeast(1))
        val left = (512f - bitmap.width * scale) / 2f
        val top = (192f - bitmap.height * scale) / 2f
        val target = android.graphics.RectF(left, top, left + bitmap.width * scale, top + bitmap.height * scale)
        canvas.drawBitmap(bitmap, null, target, android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG))
        val bytes = java.io.ByteArrayOutputStream().use { stream ->
            output.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, stream)
            stream.toByteArray()
        }
        output.recycle()
        bitmap.recycle()
        "data:image/png;base64," + android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
    }.getOrNull()

    private fun readSignatureBitmap(uri: Uri): android.graphics.Bitmap? = runCatching {
        val resolver = requireContext().contentResolver
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (bounds.outWidth / sample > 1024 || bounds.outHeight / sample > 384) sample *= 2
        val options = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
        resolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, options) }
    }.getOrNull()

    private fun signatureDataUrlFromPad(pad: SignaturePadView): String? = runCatching {
        val output = android.graphics.Bitmap.createBitmap(512, 192, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(output)
        canvas.drawColor(android.graphics.Color.WHITE)
        pad.drawSignature(canvas, output.width, output.height)
        val bytes = java.io.ByteArrayOutputStream().use { stream ->
            output.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, stream)
            stream.toByteArray()
        }
        output.recycle()
        "data:image/png;base64," + android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
    }.getOrNull()

    private fun showCreateSignatureDialog(onSave: (String) -> Unit) {
        val context = requireContext()
        val pad = SignaturePadView(context).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(180))
        }
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
            addView(pad)
        }
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.business_signature_create)
            .setMessage(R.string.business_signature_draw_hint)
            .setView(content)
            .setNeutralButton(R.string.business_signature_clear, null)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.save, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_NEUTRAL).setOnClickListener { pad.clear() }
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (!pad.hasSignature) {
                    com.google.android.material.snackbar.Snackbar.make(content, R.string.business_signature_required, com.google.android.material.snackbar.Snackbar.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                val dataUrl = signatureDataUrlFromPad(pad)
                if (dataUrl == null) {
                    com.google.android.material.snackbar.Snackbar.make(content, R.string.business_signature_save_failed, com.google.android.material.snackbar.Snackbar.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                onSave(dataUrl)
                dialog.dismiss()
            }
        }
        dialog.show()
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
            val expectedSession = PosApi.customerLookupSessionId
            val dialog = MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.company_title)
                .setMessage(R.string.company_loading)
                .setPositiveButton(R.string.close, null)
                .create()
            var retryAvailable = false
            var requestGeneration = 0L
            lateinit var loadCompanyProfile: () -> Unit
            dialog.setOnShowListener {
                dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                    if (retryAvailable) loadCompanyProfile() else dialog.dismiss()
                }
            }
            dialog.show()
            loadCompanyProfile = {
                val request = ++requestGeneration
                retryAvailable = false
                dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setText(R.string.close)
                dialog.setMessage(getString(R.string.company_loading))
                viewLifecycleOwner.lifecycleScope.launch {
                    val profile = SuspendFallbackPolicy.capture {
                        withContext(Dispatchers.IO) { PosApi.fetchCompanyProfile() }
                    }.getOrNull()
                    if (!isAdded || !dialog.isShowing || request != requestGeneration) return@launch
                    val currentSession = expectedSession == PosApi.customerLookupSessionId
                    if (profile == null || !currentSession) {
                        dialog.setMessage(getString(R.string.company_unavailable))
                        retryAvailable = currentSession
                        dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setText(
                            if (retryAvailable) R.string.company_users_retry else R.string.close,
                        )
                    } else {
                        dialog.setMessage(getString(
                            R.string.company_details,
                            displayName(profile.legalName.ifBlank { "Unnamed company" }),
                            profile.companyCode ?: "â€”",
                            PosApi.currentUsername?.let(::displayName) ?: "â€”",
                        ))
                    }
                }
            }
            loadCompanyProfile()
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
        val signaturePreview = ImageView(context).apply {
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(android.graphics.Color.WHITE)
            visibility = View.GONE
            contentDescription = getString(R.string.business_signature_saved)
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
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setTextAppearance(R.style.TextAppearance_Hisab_Body)
            setTextColor(ContextCompat.getColor(context, R.color.color_text_secondary))
        }
        val tipCard = MaterialCardView(context).apply {
            radius = dp(14).toFloat()
            cardElevation = 0f
            setCardBackgroundColor(ContextCompat.getColorStateList(context, R.color.color_surface_container))
            addView(cardTip)
        }
        cardBody.addView(details)
        cardBody.addView(signaturePreview, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(60)).apply {
            topMargin = dp(10)
        })
        card.addView(cardBody)
        basicDetails.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        lateinit var loadProfile: () -> Unit
        val retryProfile = com.google.android.material.button.MaterialButton(context).apply {
            setText(R.string.company_users_retry)
            visibility = View.GONE
            setOnClickListener { loadProfile() }
        }
        basicDetails.addView(retryProfile)
        basicDetails.addView(cardReadiness)
        basicDetails.addView(cardReadinessProgress, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(8)))
        basicDetails.addView(tipCard, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(10)
        })
        val showGstin = CheckBox(context).apply {
            setText(R.string.business_card_show_gstin)
            isEnabled = false
            setPadding(0, dp(8), 0, 0)
        }
        basicDetails.addView(showGstin)
        lateinit var saveSignature: (String) -> Unit
        val signatureActions = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        val createSignature = com.google.android.material.button.MaterialButton(context).apply {
            setText(R.string.business_signature_create)
            setOnClickListener { showCreateSignatureDialog { saveSignature.invoke(it) } }
        }
        val uploadSignature = com.google.android.material.button.MaterialButton(context).apply {
            setText(R.string.business_signature_upload)
            setOnClickListener {
                signatureUploadHandler = { uri ->
                    viewLifecycleOwner.lifecycleScope.launch {
                        val dataUrl = withContext(Dispatchers.IO) {
                            readSignatureBitmap(uri)?.let(::signatureDataUrl)
                        }
                        if (!isAdded) return@launch
                        if (dataUrl == null) {
                            Snackbar.make(b.root, R.string.business_signature_load_failed, Snackbar.LENGTH_LONG).show()
                        } else saveSignature.invoke(dataUrl)
                    }
                }
                signatureImagePicker.launch("image/*")
            }
        }
        signatureActions.addView(createSignature, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        signatureActions.addView(uploadSignature, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = dp(8)
        })
        basicDetails.addView(TextView(context).apply {
            setText(R.string.business_signature_title)
            setTextAppearance(R.style.TextAppearance_Hisab_Label)
            setTextColor(ContextCompat.getColor(context, R.color.color_text_secondary))
            setPadding(0, dp(12), 0, 0)
        })
        basicDetails.addView(signatureActions)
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
        val stateValue = TextView(context).apply {
            setTextAppearance(R.style.TextAppearance_Hisab_Body)
            setTextColor(ContextCompat.getColor(context, R.color.color_text_primary))
        }
        val registrationValue = TextView(context).apply {
            setTextAppearance(R.style.TextAppearance_Hisab_Body)
            setTextColor(ContextCompat.getColor(context, R.color.color_text_primary))
        }
        val businessTypeValue = TextView(context).apply {
            setTextAppearance(R.style.TextAppearance_Hisab_Body)
            setTextColor(ContextCompat.getColor(context, R.color.color_text_primary))
        }
        val businessCategoryValue = TextView(context).apply {
            setTextAppearance(R.style.TextAppearance_Hisab_Body)
            setTextColor(ContextCompat.getColor(context, R.color.color_text_primary))
        }
        var profile: PosApi.BusinessCardProfile? = null
        lateinit var renderCard: () -> Unit
        var profileLoadGeneration = 0L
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
        addBusinessFact(R.string.company_profile_state, stateValue)
        addBusinessFact(R.string.company_profile_gst_registration, registrationValue)
        addBusinessFact(R.string.business_card_business_type, businessTypeValue)
        addBusinessFact(R.string.business_card_business_category, businessCategoryValue)
        if (PosApi.signedIn && PosApi.isAdmin) {
            businessDetails.addView(com.google.android.material.button.MaterialButton(context).apply {
                setText(R.string.company_tax_profile_edit)
                setOnClickListener {
                    val current = profile ?: return@setOnClickListener
                    showCompanyTaxSettings(current) { updated ->
                        profile = updated
                        showGstin.isChecked = updated.showGstin
                        renderCard()
                    }
                }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            })
        }

        renderCard = fun() {
            val data = profile
            if (data == null) {
                title.setText(R.string.company_title)
                code.text = ""
                logo.text = "H"
                details.setText(R.string.company_unavailable)
                signaturePreview.setImageDrawable(null)
                signaturePreview.visibility = View.GONE
                companyCodeValue.setText(R.string.company_unavailable)
                gstinValue.setText(R.string.company_unavailable)
                stateValue.setText(R.string.company_unavailable)
                registrationValue.setText(R.string.company_unavailable)
                businessTypeValue.setText(R.string.company_unavailable)
                businessCategoryValue.setText(R.string.company_unavailable)
                showGstin.isEnabled = false
                cardReadiness.setText(R.string.business_card_readiness_loading)
                cardReadinessProgress.progress = 0
                cardTip.setText(R.string.business_card_readiness_unavailable)
                loading.visibility = View.GONE
                retryProfile.visibility = View.VISIBLE
                return
            }
            retryProfile.visibility = View.GONE
            val name = displayName(data.legalName.ifBlank { "Unnamed company" })
            title.text = name
            logo.text = name.firstOrNull()?.uppercaseChar()?.toString() ?: "H"
            code.text = data.companyCode?.let { getString(R.string.company_code_label, it) }.orEmpty()
            companyCodeValue.text = data.companyCode?.takeIf(String::isNotBlank)
                ?: getString(R.string.company_profile_not_set)
            gstinValue.text = data.gstin?.takeIf(String::isNotBlank)
                ?: getString(R.string.company_profile_not_set)
            stateValue.text = data.stateCode?.let(::gstStateLabel)
                ?: getString(R.string.company_profile_not_set)
            registrationValue.text = getString(gstRegistrationLabel(data.gstRegistration))
            businessTypeValue.text = data.businessType?.let(::businessTypeLabel)
                ?: getString(R.string.company_profile_not_set)
            businessCategoryValue.text = data.businessCategory?.let(::businessCategoryLabel)
                ?: getString(R.string.company_profile_not_set)
            details.text = listOfNotNull(
                data.phone?.let { getString(R.string.business_card_phone, it) },
                data.phone2?.let { getString(R.string.business_card_phone2, it) },
                data.email?.let { getString(R.string.business_card_email, it) },
                data.address?.let { getString(R.string.business_card_address, it) },
                data.pincode?.let { getString(R.string.business_card_pincode, it) },
                data.description,
                data.gstin?.takeIf { showGstin.isChecked }?.let { getString(R.string.business_card_gstin, it) },
                data.businessType?.takeIf { data.showBusinessType }?.let { getString(R.string.business_card_business_type) + ": " + businessTypeLabel(it) },
                data.businessCategory?.takeIf { data.showBusinessCategory }?.let { getString(R.string.business_card_business_category) + ": " + businessCategoryLabel(it) },
            ).joinToString("\n").ifBlank { getString(R.string.business_card_no_contact_details) }
            val signature = data.signaturePngDataUrl?.substringAfter(',', "")?.let { encoded ->
                runCatching {
                    val bytes = android.util.Base64.decode(encoded, android.util.Base64.DEFAULT)
                    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                }.getOrNull()
            }
            signaturePreview.setImageBitmap(signature)
            signaturePreview.visibility = if (signature == null) View.GONE else View.VISIBLE
            showGstin.isEnabled = !data.gstin.isNullOrBlank()
            val profileContactFields = listOf(
                data.legalName,
                data.phone.orEmpty(),
                data.email.orEmpty(),
                data.address.orEmpty(),
                data.pincode.orEmpty(),
            )
            val completion = profileContactFields.count(String::isNotBlank) * 100 / profileContactFields.size
            cardReadiness.text = getString(R.string.business_card_readiness, completion)
            cardReadiness.contentDescription = cardReadiness.text
            cardReadinessProgress.progress = completion
            cardTip.setText(
                if (completion == 100) R.string.business_card_ready_tip
                else R.string.business_card_incomplete_tip,
            )
            loading.visibility = View.GONE
        }
        saveSignature = { dataUrl ->
            viewLifecycleOwner.lifecycleScope.launch {
                val result = withContext(Dispatchers.IO) { PosApi.updateBusinessSignature(dataUrl) }
                if (!isAdded) return@launch
                when (result) {
                    PosApi.WriteResult.Ok -> {
                        profile = withContext(Dispatchers.IO) { PosApi.fetchBusinessCardProfile() }
                        renderCard()
                        Sections.success(b.root, getString(R.string.business_signature_saved))
                    }
                    PosApi.WriteResult.NotSignedIn -> Snackbar.make(b.root, R.string.finance_session_required, Snackbar.LENGTH_LONG).show()
                    PosApi.WriteResult.NetworkError -> Snackbar.make(b.root, R.string.parties_network_error, Snackbar.LENGTH_LONG).show()
                    is PosApi.WriteResult.Rejected -> Snackbar.make(b.root, result.message, Snackbar.LENGTH_LONG).show()
                }
            }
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
                    val phone2 = addField(R.string.business_card_phone2_field, data.phone2.orEmpty(), android.text.InputType.TYPE_CLASS_PHONE)
                    val email = addField(
                        R.string.business_card_email_field,
                        data.email.orEmpty(),
                        android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
                    )
                    val gstin = addField(
                        R.string.business_card_gstin_field,
                        data.gstin.orEmpty(),
                        android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS,
                    ).apply { filters = arrayOf(InputFilter.LengthFilter(15)) }
                    val address = addField(R.string.business_card_address_field, data.address.orEmpty())
                    val pincode = addField(R.string.business_card_pincode_field, data.pincode.orEmpty(), android.text.InputType.TYPE_CLASS_NUMBER)
                    val description = addField(R.string.business_card_description_field, data.description.orEmpty())
                    fun addChoice(
                        label: Int,
                        current: String?,
                        options: List<Pair<String, Int>>,
                    ): Spinner {
                        fields.addView(TextView(context).apply {
                            setText(label)
                            setTextAppearance(R.style.TextAppearance_Hisab_Label)
                            setTextColor(ContextCompat.getColor(context, R.color.color_text_secondary))
                        })
                        return Spinner(context).apply {
                            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_item,
                                options.map { getString(it.second) }).also {
                                it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
                            }
                            setSelection(options.indexOfFirst { it.first == current }.takeIf { it >= 0 } ?: 0)
                            fields.addView(this, LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                            ).apply { bottomMargin = dp(8) })
                        }
                    }
                    val businessTypes = listOf(
                        "" to R.string.company_profile_not_set,
                        "individual" to R.string.business_type_individual,
                        "proprietorship" to R.string.business_type_proprietorship,
                        "partnership" to R.string.business_type_partnership,
                        "llp" to R.string.business_type_llp,
                        "company" to R.string.business_type_company,
                        "other" to R.string.business_type_other,
                    )
                    val businessCategories = listOf(
                        "" to R.string.company_profile_not_set,
                        "trading" to R.string.business_category_trading,
                        "manufacturing" to R.string.business_category_manufacturing,
                        "services" to R.string.business_category_services,
                        "other" to R.string.business_category_other,
                    )
                    val businessType = addChoice(R.string.business_card_business_type, data.businessType, businessTypes)
                    val businessCategory = addChoice(R.string.business_card_business_category, data.businessCategory, businessCategories)
                    val showBusinessType = CheckBox(context).apply {
                        setText(R.string.business_card_show_business_type)
                        isChecked = data.showBusinessType
                        isEnabled = data.businessType != null
                    }
                    val showBusinessCategory = CheckBox(context).apply {
                        setText(R.string.business_card_show_business_category)
                        isChecked = data.showBusinessCategory
                        isEnabled = data.businessCategory != null
                    }
                    fields.addView(showBusinessType)
                    fields.addView(showBusinessCategory)
                    businessType.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                        override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                            showBusinessType.isEnabled = position > 0
                            if (position == 0) showBusinessType.isChecked = false
                        }
                        override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {
                            showBusinessType.isEnabled = false
                            showBusinessType.isChecked = false
                        }
                    }
                    businessCategory.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                        override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                            showBusinessCategory.isEnabled = position > 0
                            if (position == 0) showBusinessCategory.isChecked = false
                        }
                        override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {
                            showBusinessCategory.isEnabled = false
                            showBusinessCategory.isChecked = false
                        }
                    }
                    val includeGstin = CheckBox(context).apply {
                        setText(R.string.business_card_show_gstin)
                        isChecked = data.showGstin
                        isEnabled = !data.gstin.isNullOrBlank()
                    }
                    fields.addView(includeGstin)
                    gstin.doAfterTextChanged { value ->
                        includeGstin.isEnabled = !value.isNullOrBlank()
                        if (value.isNullOrBlank()) includeGstin.isChecked = false
                    }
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
                                        phone2.text?.toString().orEmpty(),
                                        email.text?.toString().orEmpty(),
                                        address.text?.toString().orEmpty(),
                                        pincode.text?.toString().orEmpty(),
                                        description.text?.toString().orEmpty(),
                                        gstin.text?.toString().orEmpty(),
                                        includeGstin.isChecked,
                                        businessTypes[businessType.selectedItemPosition].first,
                                        showBusinessType.isChecked,
                                        businessCategories[businessCategory.selectedItemPosition].first,
                                        showBusinessCategory.isChecked,
                                    )
                                }
                                if (!isAdded || !editor.isShowing) return@launch
                                when (result) {
                                    PosApi.WriteResult.Ok -> {
                                        profile = withContext(Dispatchers.IO) { PosApi.fetchBusinessCardProfile() }
                                        (activity as? ShellActivity)?.updateShellCompanyNameAfterProfileSave(profile?.legalName ?: newName)
                                        if (isAdded && dialog.isShowing) {
                                            showGstin.isChecked = profile?.showGstin == true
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
        loadProfile = {
            val request = ++profileLoadGeneration
            loading.visibility = View.VISIBLE
            retryProfile.visibility = View.GONE
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).isEnabled = false
            dialog.getButton(android.app.AlertDialog.BUTTON_NEUTRAL).isEnabled = false
            viewLifecycleOwner.lifecycleScope.launch {
                val loaded = SuspendFallbackPolicy.capture {
                    withContext(Dispatchers.IO) { PosApi.fetchBusinessCardProfile() }
                }.getOrNull()
                if (!isAdded || !dialog.isShowing || request != profileLoadGeneration) return@launch
                profile = loaded
                showGstin.isChecked = profile?.showGstin == true
                renderCard()
                dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).isEnabled = profile != null
                dialog.getButton(android.app.AlertDialog.BUTTON_NEUTRAL).isEnabled = profile != null
            }
        }
        loadProfile()
    }

    private fun showCompanyTaxSettings(
        current: PosApi.BusinessCardProfile,
        onSaved: (PosApi.BusinessCardProfile) -> Unit,
    ) {
        if (!PosApi.signedIn || !PosApi.isAdmin) return
        val context = requireContext()
        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
        }
        body.addView(TextView(context).apply {
            setText(R.string.company_tax_profile_warning)
            setTextAppearance(R.style.TextAppearance_Hisab_Body)
            setTextColor(ContextCompat.getColor(context, R.color.color_text_secondary))
            setPadding(0, 0, 0, dp(12))
        })
        val stateLabels = listOf(getString(R.string.company_tax_profile_select_state)) + gstStateOptions.map { (code, name) ->
            getString(R.string.company_gst_state_option, code, displayName(name))
        }
        val stateSpinner = Spinner(context).apply {
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, stateLabels)
            val selected = gstStateOptions.indexOfFirst { it.first == current.stateCode }
            setSelection(if (selected >= 0) selected + 1 else 0)
        }
        val stateField = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(context).apply {
                setText(R.string.company_profile_state)
                setTextAppearance(R.style.TextAppearance_Hisab_Label)
            })
            addView(stateSpinner)
        }
        body.addView(stateField, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(8)
        })
        val registrations = listOf(
            R.string.company_gst_regular to "regular",
            R.string.company_gst_composition to "composition",
            R.string.company_gst_unregistered to "unregistered",
        )
        val registrationSpinner = Spinner(context).apply {
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, registrations.map { getString(it.first) })
            val selected = registrations.indexOfFirst { it.second == current.gstRegistration }
            if (selected >= 0) setSelection(selected)
        }
        val registrationField = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(context).apply {
                setText(R.string.company_profile_gst_registration)
                setTextAppearance(R.style.TextAppearance_Hisab_Label)
            })
            addView(registrationSpinner)
        }
        body.addView(registrationField)
        val error = TextView(context).apply {
            setTextColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorError))
            setPadding(0, dp(8), 0, 0)
        }
        body.addView(error)
        val editor = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.company_tax_profile_edit)
            .setView(body)
            .setPositiveButton(R.string.save, null)
            .setNegativeButton(R.string.cancel, null)
            .create()
        editor.setOnShowListener {
            editor.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener { saveButton ->
                val stateCode = gstStateOptions.getOrNull(stateSpinner.selectedItemPosition - 1)?.first
                val registration = registrations.getOrNull(registrationSpinner.selectedItemPosition)?.second
                if (stateCode == null || registration == null) {
                    error.setText(R.string.company_tax_profile_select_required)
                    return@setOnClickListener
                }
                saveButton.isEnabled = false
                viewLifecycleOwner.lifecycleScope.launch {
                    val result = withContext(Dispatchers.IO) {
                        PosApi.updateCompanyTaxProfile(stateCode, registration)
                    }
                    if (!isAdded || !editor.isShowing) return@launch
                    when (result) {
                        PosApi.WriteResult.Ok -> {
                            val updated = withContext(Dispatchers.IO) { PosApi.fetchBusinessCardProfile() }
                            if (updated == null) {
                                saveButton.isEnabled = true
                                error.setText(R.string.company_tax_profile_save_failed)
                            } else {
                                onSaved(updated)
                                editor.dismiss()
                                Sections.success(requireView(), getString(R.string.company_tax_profile_saved))
                            }
                        }
                        else -> {
                            saveButton.isEnabled = true
                            error.text = (result as? PosApi.WriteResult.Rejected)?.message
                                ?: getString(R.string.company_tax_profile_save_failed)
                        }
                    }
                }
            }
        }
        editor.show()
    }

    private fun gstStateLabel(code: String): String {
        val name = gstStateOptions.firstOrNull { it.first == code }?.second ?: return code
        return getString(R.string.company_gst_state_option, code, displayName(name))
    }

    private fun gstRegistrationLabel(value: String): Int = when (value) {
        "composition" -> R.string.company_gst_composition
        "unregistered" -> R.string.company_gst_unregistered
        else -> R.string.company_gst_regular
    }

    private fun businessTypeLabel(value: String): String = getString(when (value) {
        "individual" -> R.string.business_type_individual
        "proprietorship" -> R.string.business_type_proprietorship
        "partnership" -> R.string.business_type_partnership
        "llp" -> R.string.business_type_llp
        "company" -> R.string.business_type_company
        else -> R.string.business_type_other
    })

    private fun businessCategoryLabel(value: String): String = getString(when (value) {
        "trading" -> R.string.business_category_trading
        "manufacturing" -> R.string.business_category_manufacturing
        "services" -> R.string.business_category_services
        else -> R.string.business_category_other
    })

    private fun showCompanyUsers() {
        if (!PosApi.isAdmin) return
        val context = requireContext()
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(4), dp(20), dp(8))
        }
        val usersScroll = androidx.core.widget.NestedScrollView(context).apply {
            configureThinVerticalScrollbar(this)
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
            Sections.loading(
                content,
                getString(R.string.company_users_title),
                getString(R.string.company_users_loading),
            )
        }

        var loadGeneration = 0L
        fun loadUsers() {
            val generation = ++loadGeneration
            val requestCompanyId = PosApi.currentCompanyId
            val requestSessionId = PosApi.customerLookupSessionId
            loading()
            viewLifecycleOwner.lifecycleScope.launch {
                try {
                    val users = withContext(Dispatchers.IO) { PosApi.fetchCompanyUsers() }
                    if (!isAdded || !dialog.isShowing || generation != loadGeneration) return@launch
                    if (requestCompanyId != PosApi.currentCompanyId ||
                        requestSessionId != PosApi.customerLookupSessionId || !PosApi.signedIn || !PosApi.isAdmin
                    ) {
                        dialog.dismiss()
                        return@launch
                    }
                    content.removeAllViews()
                    if (users == null) {
                        Sections.empty(
                            content,
                            R.drawable.ic_cloud,
                            getString(R.string.company_users_title),
                            getString(R.string.company_users_error),
                        )
                        Sections.row(content, R.drawable.ic_cloud, getString(R.string.company_users_retry)) {
                            loadUsers()
                        }
                        return@launch
                    }
                    if (users.isEmpty()) {
                        Sections.empty(
                            content,
                            R.drawable.ic_people,
                            getString(R.string.company_users_title),
                            getString(R.string.company_users_empty),
                        )
                        return@launch
                    }
                    users.forEach { companyUser ->
                        val title = displayName(companyUser.displayName.ifBlank { companyUser.username })
                        val role = displayName(companyUser.role)
                        val state = getString(if (companyUser.active) R.string.company_users_active else R.string.company_users_inactive)
                        val subtitle = "${companyUser.username} Â· $role Â· $state"
                        Sections.row(content, R.drawable.ic_people, title, subtitle)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    if (isAdded && dialog.isShowing && generation == loadGeneration) {
                        if (requestCompanyId != PosApi.currentCompanyId ||
                            requestSessionId != PosApi.customerLookupSessionId || !PosApi.signedIn || !PosApi.isAdmin
                        ) {
                            dialog.dismiss()
                        } else {
                            content.removeAllViews()
                            Sections.empty(
                                content,
                                R.drawable.ic_cloud,
                                getString(R.string.company_users_title),
                                getString(R.string.company_users_error),
                            )
                            Sections.row(content, R.drawable.ic_cloud, getString(R.string.company_users_retry)) {
                                loadUsers()
                            }
                        }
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

    /** Shared full-page A1 frame for authenticator enrollment and recovery. */
    private fun authPage(
        context: android.content.Context,
        eyebrow: String,
        title: String,
        description: String,
        vararg content: View,
    ): View {
        val scroll = androidx.core.widget.NestedScrollView(context).apply {
            isFillViewport = true
            setBackgroundColor(context.getColor(R.color.color_surface_base))
            isVerticalScrollBarEnabled = false
        }
        val page = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(24), context.dp(28), context.dp(24), context.dp(28))
        }
        val brand = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        val brandMark = com.google.android.material.card.MaterialCardView(context).apply {
            radius = context.dp(14).toFloat()
            cardElevation = 0f
            setCardBackgroundColor(
                com.google.android.material.color.MaterialColors.getColor(
                    context,
                    com.google.android.material.R.attr.colorPrimaryContainer,
                    "colorPrimaryContainer",
                ),
            )
            strokeWidth = 0
            addView(TextView(context).apply {
                text = "H"
                gravity = android.view.Gravity.CENTER
                textSize = 21f
                typeface = androidx.core.content.res.ResourcesCompat.getFont(context, R.font.navi_body_demibold)
                setTextColor(
                    com.google.android.material.color.MaterialColors.getColor(
                        context,
                        com.google.android.material.R.attr.colorOnPrimaryContainer,
                        "colorOnPrimaryContainer",
                    ),
                )
            }, FrameLayout.LayoutParams(context.dp(44), context.dp(44)))
        }
        brand.addView(brandMark, LinearLayout.LayoutParams(context.dp(44), context.dp(44)))
        brand.addView(TextView(context).apply {
            text = "Hisab"
            setTextAppearance(R.style.TextAppearance_Hisab_Title)
            textSize = 20f
            setPadding(context.dp(10), 0, 0, 0)
        })
        page.addView(brand)
        page.addView(TextView(context).apply {
            text = eyebrow
            setTextAppearance(R.style.TextAppearance_Hisab_Overline)
            setTextColor(
                com.google.android.material.color.MaterialColors.getColor(
                    context,
                    com.google.android.material.R.attr.colorPrimary,
                    "colorPrimary",
                ),
            )
            setPadding(0, context.dp(34), 0, 0)
        })
        page.addView(TextView(context).apply {
            text = title
            setTextAppearance(R.style.TextAppearance_Hisab_PageTitle)
            textSize = 30f
            setPadding(0, context.dp(8), 0, 0)
        })
        page.addView(TextView(context).apply {
            text = description
            setTextAppearance(R.style.TextAppearance_Hisab_Body)
            setTextColor(
                com.google.android.material.color.MaterialColors.getColor(
                    context,
                    com.google.android.material.R.attr.colorOnSurfaceVariant,
                    "colorOnSurfaceVariant",
                ),
            )
            setPadding(0, context.dp(8), 0, 0)
        })
        content.forEach { child ->
            page.addView(child, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = context.dp(18) })
        }
        scroll.addView(page)
        return scroll
    }

    private fun authLink(context: android.content.Context, label: Int): TextView = TextView(context).apply {
        setText(label)
        setTextAppearance(R.style.TextAppearance_Hisab_Label)
        setTextColor(
            com.google.android.material.color.MaterialColors.getColor(
                context,
                com.google.android.material.R.attr.colorPrimary,
                "colorPrimary",
            ),
        )
        gravity = android.view.Gravity.CENTER
        minHeight = context.dp(48)
        isClickable = true
        isFocusable = true
    }

    /** The approved A1 auth screens use a full, theme-aware app surface. */
    private fun showAuthScreen(dialog: android.app.Dialog) {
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
            val authScroll = decorView.findViewById<ViewGroup>(android.R.id.content)?.getChildAt(0) as? ViewGroup
            val authPage = authScroll?.getChildAt(0)
            if (authPage != null) {
                val pageParams = authPage.layoutParams
                pageParams.width = minOf(dp(420), resources.displayMetrics.widthPixels)
                if (pageParams is FrameLayout.LayoutParams) {
                    pageParams.gravity = android.view.Gravity.TOP or android.view.Gravity.CENTER_HORIZONTAL
                }
                authPage.layoutParams = pageParams
            }
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(surface))
            setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            decorView.alpha = 0f
            decorView.translationY = dp(10).toFloat()
            decorView.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(260)
                .start()
        }
    }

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
                        companyPhone = null
                        dialog.dismiss()
                        if (!isAdded) return@launch
                        Sections.success(b.root, getString(if (result.imageCleanupPending) R.string.company_delete_success_images_pending else R.string.company_delete_success))
                        render()
                    } else {
                        if (!isAdded) return@launch
                        dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).isEnabled = true
                        MaterialAlertDialogBuilder(requireContext())
                            .setTitle(R.string.company_delete_title)
                            .setMessage(result.message?.let(::serverErrorDisplayName) ?: getString(R.string.company_delete_failed))
                            .setPositiveButton(R.string.close, null)
                            .show()
                    }
                }
            }
        }
        dialog.show()
    }

    private fun loadCompanyProfile() {
        if (!PosApi.signedIn) {
            companyProfile = null
            companyPhone = null
            return
        }
        val request = ++companyProfileLoadGeneration
        val requestedCompanyId = PosApi.currentCompanyId
        val requestedUsername = PosApi.currentUsername
        val requestedSessionId = PosApi.currentSessionScopeId
        viewLifecycleOwner.lifecycleScope.launch {
            val (profileResult, phoneResult) = SuspendFallbackPolicy.captureBoth(
                first = { withContext(Dispatchers.IO) { PosApi.fetchCompanyProfile() } },
                second = { withContext(Dispatchers.IO) { PosApi.fetchCompanyContactPhone() } },
            )
            if (!isAdded || !PosApi.signedIn || requestedCompanyId != PosApi.currentCompanyId ||
                requestedUsername != PosApi.currentUsername || requestedSessionId != PosApi.currentSessionScopeId ||
                request != companyProfileLoadGeneration
            ) return@launch
            companyProfile = profileResult.getOrNull()
            companyPhone = phoneResult.getOrNull()
            render()
            if (companyProfileReadNeedsRetry(profileResult, phoneResult)) {
                Snackbar.make(b.root, R.string.company_unavailable, Snackbar.LENGTH_INDEFINITE)
                    .setAction(R.string.company_users_retry) { loadCompanyProfile() }
                    .show()
            }
        }
    }

    private fun onCompanyChanged(companyId: String, navigateHomeOnCompletion: Boolean = false) {
        companyProfile = null
        companyPhone = null
        (activity as? ShellActivity)?.refreshShellCompanyHeader()
        viewLifecycleOwner.lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                PosDb.switchCatalogScope(requireContext(), companyId)
            }
            if (!isAdded) return@launch
            loadCompanyProfile()
            render()
            if (navigateHomeOnCompletion) {
                (activity as? ShellActivity)?.navigateTo(ShellDestination.HOME)
            }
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
        val requestedCompanyId = PosApi.currentCompanyId
        val requestedSessionId = PosApi.currentSessionScopeId
        var loadGeneration = 0L
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.business_upi_dialog_title)
            .setView(content.root)
            .setPositiveButton(R.string.save, null) // set below to keep open on error
            .setNegativeButton(R.string.close, null)
            .create()
        lateinit var loadMerchantUpi: () -> Unit
        loadMerchantUpi = {
            val request = ++loadGeneration
            content.upiRetry.isEnabled = false
            content.upiRetry.visibility = View.GONE
            content.upiStatus.visibility = View.GONE
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE)?.isEnabled = false
            viewLifecycleOwner.lifecycleScope.launch {
                val result = SuspendFallbackPolicy.capture {
                    withContext(Dispatchers.IO) { PosApi.fetchMerchantUpi() }
                }
                if (!isAdded || !dialog.isShowing || request != loadGeneration) return@launch
                if (requestedCompanyId != PosApi.currentCompanyId ||
                    requestedSessionId != PosApi.currentSessionScopeId || !PosApi.signedIn || !PosApi.isAdmin
                ) {
                    dialog.dismiss()
                    return@launch
                }
                if (merchantUpiReadNeedsRetry(result)) {
                    content.upiStatus.setText(R.string.business_upi_load_failed)
                    content.upiStatus.visibility = View.VISIBLE
                    content.upiRetry.visibility = View.VISIBLE
                    content.upiRetry.isEnabled = true
                } else {
                    result.getOrNull()?.let { current ->
                        content.upiVpa.setText(current.vpa)
                        content.upiName.setText(displayName(current.name))
                    }
                    dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).isEnabled = true
                }
            }
        }
        content.upiRetry.setOnClickListener { loadMerchantUpi() }
        dialog.setOnShowListener {
            val saveButton = dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE)
            saveButton.isEnabled = false
            saveButton.setOnClickListener {
                if (requestedCompanyId != PosApi.currentCompanyId ||
                    requestedSessionId != PosApi.currentSessionScopeId || !PosApi.signedIn || !PosApi.isAdmin
                ) {
                    dialog.dismiss()
                    return@setOnClickListener
                }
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
        loadMerchantUpi()
    }

    // --- F44: firm switching ---------------------------------------------

    private fun <T> showAdminReadOnlyList(
        titleRes: Int,
        loadingRes: Int,
        errorRes: Int,
        emptyTitleRes: Int,
        emptyBodyRes: Int,
        fetch: suspend () -> List<T>?,
        addActionRes: Int? = null,
        onAddAction: (() -> Unit)? = null,
        actionRow: ((LinearLayout, T, () -> Unit) -> Unit)? = null,
        renderRow: (LinearLayout, T) -> Unit,
    ) {
        if (!PosApi.signedIn || !PosApi.isAdmin) return
        val context = requireContext()
        val rows = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(12))
        }
        val scroll = androidx.core.widget.NestedScrollView(context).apply {
            configureThinVerticalScrollbar(this)
            addView(rows)
        }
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
            if (message == loadingRes) {
                Sections.loading(rows, getString(loadingRes), getString(message))
            } else {
                Sections.empty(rows, R.drawable.ic_cloud, getString(titleRes), getString(message))
            }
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
                    if (!CustomerLookupPolicy.isCurrentScope(
                            requestCompanyId,
                            requestSessionId,
                            PosApi.currentCompanyId,
                            PosApi.customerLookupSessionId,
                        ) || !PosApi.isAdmin
                    ) {
                        dialog.dismiss()
                    } else if (result == null) {
                        showMessage(errorRes, retry = true)
                    } else {
                        rows.removeAllViews()
                        if (result.isEmpty()) {
                            Sections.empty(rows, R.drawable.ic_nav_books, getString(emptyTitleRes), getString(emptyBodyRes))
                        } else {
                            result.forEach { item ->
                                renderRow(rows, item)
                                actionRow?.invoke(rows, item, { load.invoke() })
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    if (isAdded && dialog.isShowing && request == generation) {
                        if (requestCompanyId != PosApi.currentCompanyId ||
                            requestSessionId != PosApi.customerLookupSessionId || !PosApi.isAdmin
                        ) {
                            dialog.dismiss()
                        } else {
                            showMessage(errorRes, retry = true)
                        }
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
            actionRow = { parent, loan, refreshLoans ->
                if (loan.active && loan.outstandingPrincipalPaise > 0) {
                    Sections.row(
                        parent,
                        R.drawable.ic_nav_books,
                        getString(R.string.business_loan_payment_action),
                        onClick = { showRecordLoanPaymentDialog(loan, refreshLoans) },
                    )
                }
            },
        ) { parent, loan ->
            val rate = java.math.BigDecimal.valueOf(loan.annualRateBps.toLong(), 2)
                .stripTrailingZeros().toPlainString() + "%"
            val facts = listOfNotNull(
                getString(R.string.business_loan_principal, IndianNumberPolicy.currencyFromPaise(loan.principalPaise)),
                getString(R.string.business_loan_emi, IndianNumberPolicy.currencyFromPaise(loan.emiPaise)),
                getString(R.string.business_loan_terms, rate, loan.tenureMonths),
                loan.startedOn.takeIf(String::isNotBlank)?.let { IndianDatePolicy.display(it) },
                getString(if (loan.active) R.string.company_users_active else R.string.company_users_inactive),
            ).joinToString(" Â· ")
            Sections.row(
                parent,
                R.drawable.ic_nav_books,
                displayName(loan.lenderName),
                facts,
                IndianNumberPolicy.currencyFromPaise(loan.outstandingPrincipalPaise),
            )
        }
    }

    private fun showRecordLoanPaymentDialog(
        loan: PosApi.LoanAccountRecord,
        onSaved: () -> Unit,
    ) {
        if (!PosApi.signedIn || !PosApi.isAdmin || !loan.active || loan.outstandingPrincipalPaise <= 0) return
        val context = requireContext()
        val companyId = PosApi.currentCompanyId
        val sessionId = PosApi.customerLookupSessionId
        val form = financeForm()
        val amount = financeInput(
            form,
            getString(R.string.business_loan_payment_amount),
            InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL,
        )
        val date = financeInput(
            form,
            getString(R.string.business_loan_payment_date),
            InputType.TYPE_CLASS_DATETIME or InputType.TYPE_DATETIME_VARIATION_DATE,
        ).apply { setText(currentIsoDate()) }
        val mode = financeModeSpinner(form)
        val chequeFields = financeChequeFields(form, mode)
        form.addView(TextView(context).apply {
            setText(R.string.business_loan_payment_note)
            setTextAppearance(R.style.TextAppearance_Hisab_Body)
            setTextColor(ContextCompat.getColor(context, R.color.color_text_secondary))
            setPadding(dp(12), dp(8), dp(12), dp(8))
        })
        val error = financeError(form)
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.business_loan_payment_title)
            .setView(androidx.core.widget.NestedScrollView(context).apply { addView(form) })
            .setNegativeButton(R.string.close, null)
            .setPositiveButton(R.string.finance_create_transaction, null)
            .create()
        var clientFingerprint = ""
        var clientRef = ""
        dialog.setOnShowListener {
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId ||
                    !PosApi.signedIn || !PosApi.isAdmin
                ) {
                    dialog.dismiss()
                    return@setOnClickListener
                }
                val amountPaise = parseFinancePaise(amount.text?.toString().orEmpty())
                val txnDate = date.text?.toString().orEmpty()
                val wireMode = financeModeWire(mode)
                val cheque = financeChequeDetails(mode, chequeFields)
                val chequeError = financeChequeError(mode, chequeFields)
                val policyError = LoanPaymentEntryPolicy.validate(amountPaise, txnDate, wireMode, cheque != null)
                val issue = when {
                    chequeError != null -> getString(chequeError)
                    policyError == LoanPaymentEntryPolicy.Error.AMOUNT -> getString(R.string.finance_error_amount)
                    policyError == LoanPaymentEntryPolicy.Error.DATE -> getString(R.string.finance_error_date)
                    policyError == LoanPaymentEntryPolicy.Error.MODE -> getString(R.string.finance_error_payment_mode)
                    policyError == LoanPaymentEntryPolicy.Error.CHEQUE_REQUIRED -> getString(R.string.pos_cheque_error_number)
                    policyError == LoanPaymentEntryPolicy.Error.CHEQUE_NOT_ALLOWED -> getString(R.string.finance_error_payment_mode)
                    else -> null
                }
                if (issue != null) {
                    error.text = issue
                    return@setOnClickListener
                }
                val fingerprint = LoanPaymentEntryPolicy.requestFingerprint(
                    amountPaise!!,
                    txnDate,
                    wireMode,
                    cheque?.instrumentNumber,
                    cheque?.instrumentDate,
                    cheque?.bankName,
                )
                if (fingerprint != clientFingerprint) {
                    clientFingerprint = fingerprint
                    clientRef = java.util.UUID.randomUUID().toString()
                }
                val requestClientRef = clientRef
                val button = dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
                button.isEnabled = false
                viewLifecycleOwner.lifecycleScope.launch {
                    val result = withContext(Dispatchers.IO) {
                        PosApi.recordLoanPayment(loan.id, amountPaise!!, txnDate, wireMode, requestClientRef, cheque)
                    }
                    if (!isAdded) return@launch
                    button.isEnabled = true
                    if (companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId ||
                        !PosApi.signedIn || !PosApi.isAdmin
                    ) {
                        dialog.dismiss()
                        return@launch
                    }
                    when (result) {
                        PosApi.WriteResult.Ok -> {
                            dialog.dismiss()
                            Sections.success(b.pageBody, getString(R.string.business_loan_payment_recorded))
                            onSaved()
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

    private fun showSaleAssetDisposal() {
        if (!PosApi.signedIn || !PosApi.isAdmin) return
        val loading = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.home_add_transaction_sale_asset)
            .setMessage(R.string.business_asset_disposal_loading)
            .setNegativeButton(R.string.close, null)
            .create()
        loading.show()
        viewLifecycleOwner.lifecycleScope.launch {
            val assets = withContext(Dispatchers.IO) { PosApi.fetchFixedAssets() }
            val parties = withContext(Dispatchers.IO) { PosApi.fetchParties(activeOnly = true) }
            if (!isAdded) return@launch
            loading.dismiss()
            if (assets == null || parties == null) {
                Snackbar.make(b.root, R.string.business_asset_disposal_load_failed, Snackbar.LENGTH_LONG).show()
                return@launch
            }
            val active = assets.filter { it.active }
            if (active.isEmpty()) {
                Snackbar.make(b.root, R.string.business_asset_disposal_no_assets, Snackbar.LENGTH_LONG).show()
                return@launch
            }
            val labels = active.map { asset ->
                "${displayName(asset.assetName)} Â· ${getString(R.string.business_asset_disposal_book_value, IndianNumberPolicy.currencyFromPaise((asset.costPaise - asset.accumulatedDepreciationPaise).coerceAtLeast(0)))}"
            }.toTypedArray()
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.business_asset_disposal_choose_asset)
                .setItems(labels) { _, index -> showFixedAssetDisposalDialog(active[index], parties.filter { it.partyType == "customer" }) }
                .setNegativeButton(R.string.close, null)
                .show()
        }
    }

    private fun showFixedAssetDisposalDialog(asset: PosApi.FixedAssetRecord, customers: List<PosApi.Party>) {
        val form = financeForm()
        form.addView(TextView(requireContext()).apply {
            setText(getString(R.string.business_asset_disposal_book_value,
                IndianNumberPolicy.currencyFromPaise((asset.costPaise - asset.accumulatedDepreciationPaise).coerceAtLeast(0))))
            setTextAppearance(R.style.TextAppearance_Hisab_Body)
        })
        val proceeds = financeInput(form, getString(R.string.business_asset_disposal_proceeds), InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        val date = financeInput(form, getString(R.string.business_asset_disposal_date), InputType.TYPE_CLASS_DATETIME or InputType.TYPE_DATETIME_VARIATION_DATE)
            .apply { setText(currentIsoDate()) }
        val mode = Spinner(requireContext()).apply {
            adapter = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_dropdown_item, listOf(
                getString(R.string.party_mode_bank), getString(R.string.party_mode_cash), getString(R.string.party_mode_cheque),
                getString(R.string.business_asset_disposal_upi), getString(R.string.business_asset_disposal_card),
                getString(R.string.business_asset_disposal_credit),
            ))
        }
        form.addView(mode, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(48)))
        val partySpinner = Spinner(requireContext()).apply {
            adapter = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_dropdown_item,
                listOf(getString(R.string.business_asset_disposal_choose_customer)) + customers.map { displayName(it.name) })
            visibility = View.GONE
        }
        form.addView(partySpinner, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(48)))
        val chequeFields = financeChequeFields(form, mode)
        fun chequesEnabled() = mode.selectedItemPosition == 2
        // This dedicated mode selector keeps existing cheque detail validation intact.
        mode.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, rowId: Long) {
                partySpinner.visibility = if (position == 5) View.VISIBLE else View.GONE
                chequeFields.number.parent.parent.let { container ->
                    (container as? View)?.visibility = if (position == 2) View.VISIBLE else View.GONE
                }
            }
        }
        val taxNote = TextView(requireContext()).apply {
            setText(R.string.business_asset_disposal_tax_note)
            setTextAppearance(R.style.TextAppearance_Hisab_Body)
            setPadding(0, dp(10), 0, dp(4))
        }
        form.addView(taxNote)
        val saleCgst = financeInput(form, getString(R.string.business_asset_disposal_cgst), InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL).apply { setText("0") }
        val saleSgst = financeInput(form, getString(R.string.business_asset_disposal_sgst), InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL).apply { setText("0") }
        val saleIgst = financeInput(form, getString(R.string.business_asset_disposal_igst), InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL).apply { setText("0") }
        val itcCheck = CheckBox(requireContext()).apply { setText(R.string.business_asset_disposal_itc_claimed) }
        form.addView(itcCheck)
        val itcPanel = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        form.addView(itcPanel)
        val itcDate = financeInput(itcPanel, getString(R.string.business_asset_disposal_itc_date), InputType.TYPE_CLASS_DATETIME or InputType.TYPE_DATETIME_VARIATION_DATE)
            .apply { setText(asset.purchasedOn) }
        val itcOriginal = financeInput(itcPanel, getString(R.string.business_asset_disposal_itc_original), InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL).apply { setText("0") }
        val itcReduced = financeInput(itcPanel, getString(R.string.business_asset_disposal_itc_reduced), InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL).apply { setText("0") }
        val additionalCgst = financeInput(itcPanel, getString(R.string.business_asset_disposal_additional_cgst), InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL).apply { setText("0") }
        val additionalSgst = financeInput(itcPanel, getString(R.string.business_asset_disposal_additional_sgst), InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL).apply { setText("0") }
        val additionalIgst = financeInput(itcPanel, getString(R.string.business_asset_disposal_additional_igst), InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL).apply { setText("0") }
        itcCheck.setOnCheckedChangeListener { _, checked -> itcPanel.visibility = if (checked) View.VISIBLE else View.GONE }
        val error = financeError(form)
        val clientRef = java.util.UUID.randomUUID().toString()
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.home_add_transaction_sale_asset)
            .setView(androidx.core.widget.NestedScrollView(requireContext()).apply { addView(form) })
            .setNegativeButton(R.string.close, null)
            .setPositiveButton(R.string.finance_create_transaction, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val proceedsPaise = parseFinancePaise(proceeds.text?.toString().orEmpty())
                fun optionalPaise(field: TextInputEditText): Long? {
                    val raw = field.text?.toString()?.trim().orEmpty()
                    if (raw.isEmpty() || raw == "0" || raw == "0.0" || raw == "0.00") return 0L
                    return parseFinancePaise(raw)
                }
                val saleTax = listOf(saleCgst, saleSgst, saleIgst).map(::optionalPaise)
                val itcAmounts = listOf(itcOriginal, itcReduced, additionalCgst, additionalSgst, additionalIgst).map(::optionalPaise)
                val modeWire = when (mode.selectedItemPosition) {
                    1 -> "cash"
                    2 -> "cheque"
                    3 -> "upi"
                    4 -> "card"
                    5 -> "credit"
                    else -> "bank"
                }
                val chequeError = if (chequesEnabled()) financeChequeError(mode, chequeFields) else null
                val selectedParty = customers.getOrNull(partySpinner.selectedItemPosition - 1)
                val issue = when {
                    proceedsPaise == null -> getString(R.string.finance_error_amount)
                    !isIsoDate(date.text?.toString().orEmpty()) -> getString(R.string.finance_error_date)
                    saleTax.any { it == null } || itcAmounts.any { it == null } -> getString(R.string.business_asset_disposal_invalid_amounts)
                    modeWire == "credit" && selectedParty == null -> getString(R.string.business_asset_disposal_choose_customer)
                    itcCheck.isChecked && (!isIsoDate(itcDate.text?.toString().orEmpty()) || itcDate.text?.toString() != asset.purchasedOn) -> getString(R.string.business_asset_disposal_itc_date_error)
                    chequeError != null -> getString(chequeError)
                    else -> null
                }
                if (issue != null) { error.text = issue; return@setOnClickListener }
                val draft = PosApi.FixedAssetDisposalDraft(
                    mode = modeWire, proceedsPaise = proceedsPaise!!, disposalDate = date.text.toString(),
                    clientRef = clientRef, partyId = if (modeWire == "credit") selectedParty?.id else null,
                    saleCgstPaise = saleTax[0]!!, saleSgstPaise = saleTax[1]!!, saleIgstPaise = saleTax[2]!!,
                    itcClaimed = itcCheck.isChecked, itcInvoiceDate = if (itcCheck.isChecked) itcDate.text.toString() else null,
                    itcOriginalPaise = if (itcCheck.isChecked) itcAmounts[0]!! else 0,
                    itcReducedPaise = if (itcCheck.isChecked) itcAmounts[1]!! else 0,
                    additionalCgstPaise = if (itcCheck.isChecked) itcAmounts[2]!! else 0,
                    additionalSgstPaise = if (itcCheck.isChecked) itcAmounts[3]!! else 0,
                    additionalIgstPaise = if (itcCheck.isChecked) itcAmounts[4]!! else 0,
                )
                val button = dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
                button.isEnabled = false
                viewLifecycleOwner.lifecycleScope.launch {
                    val result = withContext(Dispatchers.IO) {
                        PosApi.disposeFixedAsset(asset.id.toString(), draft, if (chequesEnabled()) financeChequeDetails(mode, chequeFields) else null)
                    }
                    if (!isAdded) return@launch
                    button.isEnabled = true
                    when (result) {
                        PosApi.WriteResult.Ok -> {
                            dialog.dismiss()
                            Sections.success(b.pageBody, getString(R.string.business_asset_disposed))
                            showFixedAssets()
                        }
                        PosApi.WriteResult.NotSignedIn -> error.text = getString(R.string.finance_session_required)
                        PosApi.WriteResult.NetworkError -> error.text = getString(R.string.parties_network_error)
                        is PosApi.WriteResult.Rejected -> error.text = serverErrorDisplayName(result.message)
                    }
                }
            }
        }
        dialog.show()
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
            ).joinToString(" Â· ")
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
            .apply { titleCaseOnBlur() }
        val principal = financeInput(form, getString(R.string.business_loan_field_principal), InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        val rate = financeInput(form, getString(R.string.business_loan_field_rate), InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        val tenure = financeInput(form, getString(R.string.business_loan_field_tenure), InputType.TYPE_CLASS_NUMBER)
        val date = financeInput(form, getString(R.string.business_loan_field_date), InputType.TYPE_CLASS_DATETIME or InputType.TYPE_DATETIME_VARIATION_DATE)
            .apply { setText(currentIsoDate()) }
        val mode = financeModeSpinner(form)
        val chequeFields = financeChequeFields(form, mode)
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
                val chequeIssue = financeChequeError(mode, chequeFields)
                val issue = when {
                    lender.text.isNullOrBlank() -> getString(R.string.finance_error_lender)
                    paise == null -> getString(R.string.finance_error_amount)
                    rateBps == null || rateBps < 0 -> getString(R.string.finance_error_rate)
                    months == null || months <= 0 -> getString(R.string.finance_error_tenure)
                    !isIsoDate(date.text?.toString().orEmpty()) -> getString(R.string.finance_error_date)
                    chequeIssue != null -> getString(chequeIssue)
                    else -> null
                }
                if (issue != null) { error.text = issue; return@setOnClickListener }
                val button = dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
                button.isEnabled = false
                viewLifecycleOwner.lifecycleScope.launch {
                    val result = withContext(Dispatchers.IO) {
                        PosApi.createLoanAccount(displayName(lender.text?.toString().orEmpty()).trim(), paise!!, rateBps!!, months!!, date.text.toString(), financeModeWire(mode), clientRef, financeChequeDetails(mode, chequeFields))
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
            .apply { titleCaseOnBlur() }
        val category = financeInput(form, getString(R.string.business_asset_field_category), InputType.TYPE_CLASS_TEXT)
            .apply { titleCaseOnBlur() }
        val cost = financeInput(form, getString(R.string.business_asset_field_cost), InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        val life = financeInput(form, getString(R.string.business_asset_field_life), InputType.TYPE_CLASS_NUMBER)
        val date = financeInput(form, getString(R.string.business_asset_field_date), InputType.TYPE_CLASS_DATETIME or InputType.TYPE_DATETIME_VARIATION_DATE)
            .apply { setText(currentIsoDate()) }
        val mode = financeModeSpinner(form)
        val chequeFields = financeChequeFields(form, mode)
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
                val chequeIssue = financeChequeError(mode, chequeFields)
                val issue = when {
                    name.text.isNullOrBlank() -> getString(R.string.finance_error_asset_name)
                    category.text.isNullOrBlank() -> getString(R.string.finance_error_category)
                    paise == null -> getString(R.string.finance_error_amount)
                    lifeYears == null || lifeYears !in 1..100 -> getString(R.string.finance_error_asset_life)
                    !isIsoDate(date.text?.toString().orEmpty()) -> getString(R.string.finance_error_date)
                    chequeIssue != null -> getString(chequeIssue)
                    else -> null
                }
                if (issue != null) { error.text = issue; return@setOnClickListener }
                val button = dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
                button.isEnabled = false
                viewLifecycleOwner.lifecycleScope.launch {
                    val result = withContext(Dispatchers.IO) {
                        PosApi.createFixedAsset(displayName(name.text?.toString().orEmpty()).trim(), displayName(category.text?.toString().orEmpty()).trim(), paise!!, lifeYears!!, date.text.toString(), financeModeWire(mode), clientRef, financeChequeDetails(mode, chequeFields))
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
        adapter = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_dropdown_item, listOf(
            getString(R.string.party_mode_bank), getString(R.string.party_mode_cash), getString(R.string.party_mode_cheque),
        ))
        parent.addView(this, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(48)))
    }

    private data class FinanceChequeFields(
        val number: TextInputEditText,
        val bank: TextInputEditText,
        val date: TextInputEditText,
    )

    private fun financeChequeFields(parent: LinearLayout, mode: Spinner): FinanceChequeFields {
        val container = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
        val number = financeInput(container, getString(R.string.pos_cheque_number), InputType.TYPE_CLASS_NUMBER)
        number.filters = arrayOf(InputFilter.LengthFilter(20))
        val bank = financeInput(container, getString(R.string.pos_cheque_bank), InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS)
        bank.titleCaseOnBlur()
        bank.filters = arrayOf(InputFilter.LengthFilter(100))
        val date = financeInput(container, getString(R.string.pos_cheque_date), InputType.TYPE_CLASS_DATETIME or InputType.TYPE_DATETIME_VARIATION_DATE)
            .apply { setText(currentIsoDate()) }
        parent.addView(container, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        fun updateVisibility() {
            container.visibility = if (mode.selectedItemPosition == 2) View.VISIBLE else View.GONE
        }
        mode.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parentView: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) = updateVisibility()
            override fun onNothingSelected(parentView: android.widget.AdapterView<*>?) = updateVisibility()
        }
        updateVisibility()
        return FinanceChequeFields(number, bank, date)
    }

    private fun financeChequeError(mode: Spinner, fields: FinanceChequeFields): Int? {
        if (mode.selectedItemPosition != 2) return null
        return when {
            !fields.number.text?.toString().orEmpty().trim().matches(Regex("^[0-9]{1,20}$")) -> R.string.pos_cheque_error_number
            !com.example.pos.party.PartyTransactionPolicy.isValidIsoDate(fields.date.text?.toString().orEmpty()) -> R.string.pos_cheque_error_date
            fields.bank.text?.toString().orEmpty().trim().isEmpty() -> R.string.pos_cheque_error_bank
            financeChequeDetails(mode, fields) == null -> R.string.pos_cheque_error_bank
            else -> null
        }
    }

    private fun financeChequeDetails(mode: Spinner, fields: FinanceChequeFields) =
        if (mode.selectedItemPosition == 2) {
            com.example.pos.party.PartyTransactionPolicy.chequeDetails(
                fields.number.text?.toString().orEmpty(),
                fields.date.text?.toString().orEmpty(),
                fields.bank.text?.toString().orEmpty(),
            )
        } else null

    private fun financeModeWire(mode: Spinner): String = when (mode.selectedItemPosition) {
        1 -> "cash"
        2 -> "cheque"
        else -> "bank"
    }

    private fun financeError(parent: LinearLayout) = TextView(requireContext()).also { parent.addView(it) }

    private fun loadOptionalFinanceItems(
        dialog: androidx.appcompat.app.AlertDialog,
        requestCompanyId: String?,
        requestSessionId: String?,
        itemPicker: Spinner,
        retryButton: com.google.android.material.button.MaterialButton,
        errorView: TextView,
        unavailableMessage: Int,
        emptyItemLabel: String,
        onLoaded: (List<com.example.pos.data.ProductEntity>) -> Unit,
    ) {
        retryButton.isEnabled = false
        viewLifecycleOwner.lifecycleScope.launch {
            val products = try {
                withContext(Dispatchers.IO) { PosApi.fetchProducts() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            if (!isAdded || !dialog.isShowing) return@launch
            if (requestCompanyId != PosApi.currentCompanyId ||
                requestSessionId != PosApi.customerLookupSessionId || !PosApi.signedIn || !PosApi.isAdmin
            ) {
                dialog.dismiss()
                return@launch
            }
            retryButton.isEnabled = true
            val presentation = OptionalItemPickerPolicy.present(products?.map { it.name }, emptyItemLabel)
            errorView.text = if (presentation.retryAvailable) getString(unavailableMessage) else ""
            retryButton.visibility = if (presentation.retryAvailable) View.VISIBLE else View.GONE
            itemPicker.adapter = ArrayAdapter(
                requireContext(),
                android.R.layout.simple_spinner_dropdown_item,
                presentation.options,
            )
            itemPicker.isEnabled = presentation.itemSelectionEnabled
            products?.let(onLoaded)
        }
    }

    private fun parseFinancePaise(text: String): Long? = runCatching {
        java.math.BigDecimal(text.trim()).movePointRight(2)
            .setScale(0, java.math.RoundingMode.UNNECESSARY).longValueExact()
    }.getOrNull()?.takeIf { it in 1..9_007_199_254_740_991L }

    private fun currentIsoDate(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    private fun isIsoDate(text: String): Boolean {
        if (!Regex("\\d{4}-\\d{2}-\\d{2}").matches(text)) return false
        val format = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { isLenient = false }
        val position = ParsePosition(0)
        val parsed = format.parse(text, position)
        return parsed != null && position.index == text.length && format.format(parsed) == text
    }

    private fun showBusinessOrderRegister() {
        if (!PosApi.signedIn || !PosApi.isAdmin) return
        val companyId = PosApi.currentCompanyId
        val sessionId = PosApi.customerLookupSessionId
        val loading = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.order_register_title)
            .setMessage(R.string.report_loading_body)
            .setCancelable(false)
            .create()
        loading.show()
        viewLifecycleOwner.lifecycleScope.launch {
            val orders = OrderCatalogLoadPolicy.load {
                withContext(Dispatchers.IO) { PosApi.fetchBusinessOrders() }
            }
            if (!isAdded) return@launch
            loading.dismiss()
            if (companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId ||
                !PosApi.signedIn || !PosApi.isAdmin
            ) return@launch
            if (orders == null) {
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.order_register_title)
                    .setMessage(R.string.order_load_failed)
                    .setNegativeButton(R.string.close, null)
                    .setPositiveButton(R.string.company_users_retry) { _, _ -> showBusinessOrderRegister() }
                    .show()
                return@launch
            }
            val labels = orders.map { order ->
                val kindLabel = when (order.documentKind) {
                    "estimate" -> getString(R.string.home_add_transaction_estimate)
                    "proforma_invoice" -> getString(R.string.home_add_transaction_proforma)
                    else -> getString(if (order.orderType == "purchase") R.string.order_purchase else R.string.order_sale)
                }
                val number = order.documentNumber?.let { "${getString(R.string.order_document_number)}: ${displayName(it)}" }
                    ?: VoucherReferenceDisplayPolicy.reference(order.clientRef).orEmpty()
                "$number Â· ${masterRecordName(order.partyName)} Â· $kindLabel Â· ${IndianNumberPolicy.currencyFromPaise(order.subtotalPaise)} Â· ${displayName(order.status)}"
            }.toTypedArray()
            val builder = MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.order_register_title)
                .setNegativeButton(R.string.close, null)
                .setNeutralButton(R.string.order_create_title) { _, _ -> showOrderCreation() }
            if (orders.isEmpty()) builder.setMessage(R.string.order_register_empty)
            else builder.setItems(labels) { _, index -> showBusinessOrderDetails(orders[index], companyId, sessionId) }
            builder.show()
        }
    }

    private fun showLocalGrnRegister() {
        val companyId = PosApi.currentCompanyId?.takeIf(String::isNotBlank) ?: return
        val sessionId = PosApi.customerLookupSessionId
        if (!PosApi.signedIn || !PosApi.isAdmin) return
        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val snapshot = withContext(Dispatchers.IO) {
                val dao = PosDb.get(appContext).dao()
                val receipts = dao.localGrns(companyId, "0000-01-01", "9999-12-31", 100)
                val orders = dao.openLocalPurchaseOrders(companyId).filter { order ->
                    dao.localPurchaseOrderLines(companyId, order.orderId).any { line ->
                        dao.localGrnReceivedQuantity(companyId, order.orderId, line.lineNumber) < line.quantityMilli
                    }
                }
                val history = receipts.map { receipt ->
                    val supplierName = dao.companyParty(companyId, receipt.supplierId)?.name ?: "Supplier ${receipt.supplierId}"
                    val outbox = dao.localGrnSyncOutbox(companyId, receipt.clientRef)
                    val syncLabel = when (outbox?.state) {
                        "verified" -> "Worker verified"
                        "failed" -> "Needs sync attention: ${outbox?.lastError.orEmpty().take(120)}"
                        "pending" -> "Sync pending"
                        else -> "Sync state unavailable"
                    }
                    "${receipt.documentNumber} Â· ${receipt.businessDate} Â· ${supplierName} Â· ${IndianNumberPolicy.currencyFromPaise(receipt.totalCostPaise)} Â· $syncLabel"
                }
                Triple(orders, history, dao.failedLocalGrnSyncOutbox(companyId))
            }
            if (!isAdded || companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId ||
                !PosApi.signedIn || !PosApi.isAdmin
            ) return@launch
            val orders = snapshot.first
            val history = snapshot.second
            val failedGrns = snapshot.third
            val canReceive = PosApi.currentSessionUserId?.let { userId ->
                OfflineDeviceKeyStore(appContext).isApprovedPrimaryWriter(companyId, userId)
            } == true
            val message = when {
                history.isEmpty() -> getString(R.string.grn_history_empty)
                else -> history.joinToString("\n")
            }
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.grn_register_title)
                .setMessage(message)
                .setNegativeButton(R.string.close, null)
                .setNeutralButton(R.string.grn_retry_failed) { _, _ ->
                    if (!canReceive) {
                        Toast.makeText(requireContext(), R.string.grn_primary_writer_required, Toast.LENGTH_SHORT).show()
                    } else if (failedGrns.isEmpty()) {
                        Toast.makeText(requireContext(), R.string.grn_no_failed_sync, Toast.LENGTH_SHORT).show()
                    } else {
                        viewLifecycleOwner.lifecycleScope.launch {
                            val retried = withContext(Dispatchers.IO) {
                                val dao = PosDb.get(appContext).dao()
                                if (companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId ||
                                    !PosApi.signedIn || !PosApi.isAdmin ||
                                    PosApi.currentSessionUserId?.let { OfflineDeviceKeyStore(appContext).isApprovedPrimaryWriter(companyId, it) } != true
                                ) return@withContext 0
                                var count = 0
                                for (failed in failedGrns) count += dao.retryLocalGrnSync(companyId, failed.grnClientRef)
                                count
                            }
                            if (!isAdded || companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId) return@launch
                            if (retried > 0) {
                                SyncWorker.enqueueNow(appContext)
                                Toast.makeText(requireContext(), R.string.grn_retry_queued, Toast.LENGTH_SHORT).show()
                            } else {
                                Toast.makeText(requireContext(), R.string.grn_primary_writer_required, Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
                .setPositiveButton(R.string.grn_receive) { _, _ ->
                    if (!canReceive) {
                        Toast.makeText(requireContext(), R.string.grn_primary_writer_required, Toast.LENGTH_SHORT).show()
                    } else if (orders.isEmpty()) {
                        Toast.makeText(requireContext(), R.string.grn_no_open_orders, Toast.LENGTH_SHORT).show()
                    } else {
                        chooseLocalGrnPurchaseOrder(orders, companyId, sessionId)
                    }
                }
                .show()
        }
    }

    private fun chooseLocalGrnPurchaseOrder(
        orders: List<LocalPurchaseOrderEntity>,
        companyId: String,
        sessionId: String?,
    ) {
        if (companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId ||
            !PosApi.signedIn || !PosApi.isAdmin
        ) return
        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val labels = withContext(Dispatchers.IO) {
                val dao = PosDb.get(appContext).dao()
                orders.map { order ->
                    val supplierName = dao.companyParty(companyId, order.supplierId)?.name ?: "Supplier ${order.supplierId}"
                    val number = order.documentNumber ?: order.orderId
                    "$number Â· $supplierName"
                }
            }
            if (!isAdded || companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId) return@launch
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.grn_choose_order)
                .setItems(labels.toTypedArray()) { _, index ->
                    showLocalGrnQuantityDialog(orders[index], companyId, sessionId)
                }
                .setNegativeButton(R.string.close, null)
                .setNeutralButton(R.string.grn_other_cost_source) { _, _ ->
                    chooseLocalGrnSupplierForNonPo(companyId, sessionId)
                }
                .show()
        }
    }

    private fun chooseLocalGrnSupplierForNonPo(companyId: String, sessionId: String?) {
        if (companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId ||
            !PosApi.signedIn || !PosApi.isAdmin
        ) return
        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val suppliers = withContext(Dispatchers.IO) {
                PosDb.get(appContext).dao().companyParties(companyId).filter { it.partyType == "supplier" }
            }
            if (!isAdded || companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId) return@launch
            if (suppliers.isEmpty()) {
                Toast.makeText(requireContext(), R.string.grn_no_suppliers, Toast.LENGTH_SHORT).show()
                return@launch
            }
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.grn_choose_supplier)
                .setItems(suppliers.map { masterRecordName(it.name) }.toTypedArray()) { _, index ->
                    suppliers.getOrNull(index)?.let { supplier ->
                        chooseLocalGrnProductWithoutPo(supplier.id, companyId, sessionId)
                    }
                }
                .setNegativeButton(R.string.close, null)
                .show()
        }
    }

    private fun chooseLocalGrnProductWithoutPo(supplierId: Int, companyId: String, sessionId: String?) {
        if (companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId ||
            !PosApi.signedIn || !PosApi.isAdmin
        ) return
        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val products = withContext(Dispatchers.IO) {
                PosDb.get(appContext).dao().products().filter { it.kind == "good" && it.stockMilli != null }
            }
            if (!isAdded || companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId) return@launch
            if (products.isEmpty()) {
                Toast.makeText(requireContext(), R.string.grn_no_stock_items, Toast.LENGTH_SHORT).show()
                return@launch
            }
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.grn_choose_item)
                .setItems(products.map { masterRecordName(it.name) }.toTypedArray()) { _, index ->
                    products.getOrNull(index)?.let { product ->
                        showLocalGrnNonPoSourceDialog(supplierId, product, companyId, sessionId)
                    }
                }
                .setNegativeButton(R.string.close, null)
                .show()
        }
    }

    private fun showLocalGrnNonPoSourceDialog(
        supplierId: Int,
        product: com.example.pos.data.ProductEntity,
        companyId: String,
        sessionId: String?,
    ) {
        if (companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId ||
            !PosApi.signedIn || !PosApi.isAdmin
        ) return
        val appContext = requireContext().applicationContext
        val root = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 8, 24, 4)
        }
        val sourceGroup = RadioGroup(requireContext()).apply { orientation = RadioGroup.VERTICAL }
        val deliverySource = RadioButton(requireContext()).apply { id = View.generateViewId(); text = getString(R.string.grn_cost_delivery) }
        val lastInvoiceSource = RadioButton(requireContext()).apply { id = View.generateViewId(); text = getString(R.string.grn_cost_last_invoice) }
        val pendingSource = RadioButton(requireContext()).apply { id = View.generateViewId(); text = getString(R.string.grn_cost_pending) }
        sourceGroup.addView(deliverySource)
        sourceGroup.addView(lastInvoiceSource)
        sourceGroup.addView(pendingSource)
        sourceGroup.check(deliverySource.id)
        root.addView(TextView(requireContext()).apply { text = product.name })
        root.addView(sourceGroup)

        val primaryUnit = product.primaryUnitLabel.ifBlank { product.unit }
        val units = buildList {
            add(primaryUnit)
            if (product.secondaryUnitLabel.isNotBlank() && (product.secondaryToPrimaryMilli ?: 0L) > 0L) {
                add(product.secondaryUnitLabel)
            }
        }
        val unitPicker = com.google.android.material.textfield.MaterialAutoCompleteTextView(requireContext()).apply {
            inputType = InputType.TYPE_NULL
            setAdapter(ArrayAdapter(requireContext(), android.R.layout.simple_list_item_1, units))
            setText(primaryUnit, false)
        }
        root.addView(TextInputLayout(requireContext()).apply {
            hint = getString(R.string.item_create_unit_hint)
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
            addView(unitPicker)
        })
        val quantity = EditText(requireContext()).apply {
            hint = getString(R.string.grn_receive_quantity_in_unit, primaryUnit)
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            filters = arrayOf(InputFilter.LengthFilter(18))
        }
        unitPicker.setOnItemClickListener { _, _, position, _ ->
            quantity.hint = getString(R.string.grn_receive_quantity_in_unit, units.getOrNull(position).orEmpty())
        }
        root.addView(quantity)
        val deliveryReference = EditText(requireContext()).apply {
            hint = getString(R.string.grn_delivery_document_reference)
            inputType = InputType.TYPE_CLASS_TEXT
            filters = arrayOf(InputFilter.LengthFilter(200))
        }
        root.addView(deliveryReference)
        val deliveryPrice = EditText(requireContext()).apply {
            hint = getString(R.string.grn_delivery_unit_cost)
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            filters = arrayOf(InputFilter.LengthFilter(20))
        }
        root.addView(deliveryPrice)
        val pendingSale = CheckBox(requireContext()).apply { text = getString(R.string.grn_allow_pending_cost_sale) }
        root.addView(pendingSale)
        val ownerReason = EditText(requireContext()).apply {
            hint = getString(R.string.grn_owner_approval_reason)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 2
            filters = arrayOf(InputFilter.LengthFilter(500))
        }
        root.addView(ownerReason)
        val error = TextView(requireContext()).apply { setPadding(0, 8, 0, 0) }
        root.addView(error)

        fun updateSourceFields() {
            val delivery = sourceGroup.checkedRadioButtonId == deliverySource.id
            val pending = sourceGroup.checkedRadioButtonId == pendingSource.id
            deliveryReference.visibility = if (delivery) View.VISIBLE else View.GONE
            deliveryPrice.visibility = if (delivery) View.VISIBLE else View.GONE
            pendingSale.visibility = if (pending) View.VISIBLE else View.GONE
            ownerReason.visibility = View.VISIBLE
        }
        sourceGroup.setOnCheckedChangeListener { _, _ -> updateSourceFields() }
        updateSourceFields()

        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.grn_other_cost_source)
            .setView(root)
            .setNegativeButton(R.string.close, null)
            .setPositiveButton(R.string.grn_post_receipt, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val userId = PosApi.currentSessionUserId
                if (userId == null || !OfflineDeviceKeyStore(appContext).isApprovedPrimaryWriter(companyId, userId)) {
                    error.text = getString(R.string.grn_primary_writer_required)
                    return@setOnClickListener
                }
                val enteredMilli = OrderDraftPolicy.quantityMilli(quantity.text?.toString()?.trim().orEmpty())
                val selectedUnit = unitPicker.text?.toString().orEmpty()
                val factor = if (selectedUnit.equals(primaryUnit, ignoreCase = true)) null
                    else product.secondaryToPrimaryMilli?.takeIf { product.secondaryUnitLabel.equals(selectedUnit, ignoreCase = true) }
                val quantityMilli = enteredMilli?.let {
                    runCatching { com.example.pos.stock.ItemUnitConversionPolicy.toPrimaryMilli(it, factor) }.getOrNull()
                }
                if (quantityMilli == null || quantityMilli <= 0L) {
                    error.text = getString(R.string.grn_invalid_quantity)
                    return@setOnClickListener
                }
                val delivery = sourceGroup.checkedRadioButtonId == deliverySource.id
                val lastInvoice = sourceGroup.checkedRadioButtonId == lastInvoiceSource.id
                val pending = sourceGroup.checkedRadioButtonId == pendingSource.id
                val reason = ownerReason.text?.toString()?.trim().orEmpty()
                if (reason.isBlank()) {
                    error.text = getString(R.string.grn_owner_approval_required)
                    return@setOnClickListener
                }
                val documentRef = deliveryReference.text?.toString()?.trim().orEmpty()
                val unitCost = if (delivery) parseFinancePaise(deliveryPrice.text?.toString().orEmpty()) else null
                if (delivery && (documentRef.isBlank() || unitCost == null || unitCost < 0L)) {
                    error.text = getString(R.string.grn_delivery_source_invalid)
                    return@setOnClickListener
                }
                val draft = LocalGrnPostingDraft(
                    scope = companyId,
                    clientRef = java.util.UUID.randomUUID().toString(),
                    supplierId = supplierId,
                    businessDate = LocalDate.now(ZoneId.of("Asia/Kolkata")).toString(),
                    createdAtMillis = System.currentTimeMillis(),
                    actorUserId = userId,
                    lines = listOf(
                        LocalGrnLineDraft(
                            quantityMilli = quantityMilli,
                            productId = product.id,
                            deliveryDocumentRef = documentRef.takeIf { delivery },
                            deliveryUnitCostPaise = unitCost,
                            deliveryPriceApproved = delivery,
                            lastInvoicePriceApproved = lastInvoice,
                            costPendingApproved = pending,
                            allowPendingCostSale = pending && pendingSale.isChecked,
                            ownerApprovalReason = reason,
                        ),
                    ),
                )
                val post = {
                    postLocalGrnFromDialog(draft, companyId, sessionId, userId, appContext, dialog, error)
                }
                if (lastInvoice) {
                    dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).isEnabled = false
                    viewLifecycleOwner.lifecycleScope.launch {
                        val cached = withContext(Dispatchers.IO) {
                            LocalGrnPostingRepository(PosDb.get(appContext)).cachedLastInvoiceCost(companyId, supplierId, product.id)
                        }
                        if (!isAdded || companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId) return@launch
                        if (cached == null) {
                            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).isEnabled = true
                            error.text = getString(R.string.grn_last_invoice_unavailable)
                            return@launch
                        }
                        MaterialAlertDialogBuilder(requireContext())
                            .setTitle(R.string.grn_cost_last_invoice)
                            .setMessage(getString(
                                R.string.grn_last_invoice_confirm,
                                cached.sourceDocumentRef,
                                IndianNumberPolicy.currencyFromPaise(cached.unitCostPaise),
                            ))
                            .setNegativeButton(R.string.close) { _, _ ->
                                if (dialog.isShowing) dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).isEnabled = true
                            }
                            .setPositiveButton(R.string.grn_confirm_estimated_cost) { _, _ -> post() }
                            .show()
                    }
                } else {
                    post()
                }
            }
        }
        dialog.show()
    }

    private fun postLocalGrnFromDialog(
        draft: LocalGrnPostingDraft,
        companyId: String,
        sessionId: String?,
        userId: Int,
        appContext: android.content.Context,
        dialog: androidx.appcompat.app.AlertDialog,
        error: TextView,
    ) {
        if (!dialog.isShowing) return
        dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).isEnabled = false
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    if (companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId ||
                        !PosApi.signedIn || !PosApi.isAdmin || PosApi.currentSessionUserId != userId ||
                        !OfflineDeviceKeyStore(appContext).isApprovedPrimaryWriter(companyId, userId)
                    ) throw SecurityException("This device is no longer the approved primary writer")
                    LocalGrnPostingRepository(PosDb.get(appContext)).post(draft)
                }
                if (!isAdded || companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId) return@launch
                dialog.dismiss()
                Toast.makeText(
                    requireContext(),
                    if (result == com.example.pos.ledger.LocalGrnPostResult.POSTED) R.string.grn_posted else R.string.grn_already_posted,
                    Toast.LENGTH_SHORT,
                ).show()
                SyncWorker.enqueueNow(appContext)
                showLocalGrnRegister()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (!isAdded || !dialog.isShowing) return@launch
                dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).isEnabled = true
                error.text = failure.message ?: getString(R.string.grn_post_failed)
            }
        }
    }

    private fun showLocalGrnQuantityDialog(order: LocalPurchaseOrderEntity, companyId: String, sessionId: String?) {
        if (companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId ||
            !PosApi.signedIn || !PosApi.isAdmin
        ) return
        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val sourceLines = withContext(Dispatchers.IO) {
                val dao = PosDb.get(appContext).dao()
                dao.localPurchaseOrderLines(companyId, order.orderId).mapNotNull { line ->
                    val received = dao.localGrnReceivedQuantity(companyId, order.orderId, line.lineNumber)
                    val remaining = line.quantityMilli - received
                    val product = dao.product(line.productId)
                    if (remaining <= 0L || product == null) null else Triple(line, remaining, product)
                }
            }
            if (!isAdded || companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId) return@launch
            if (sourceLines.isEmpty()) {
                Toast.makeText(requireContext(), R.string.grn_no_open_orders, Toast.LENGTH_SHORT).show()
                return@launch
            }

            val root = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(24, 8, 24, 4)
            }
            val fields = mutableMapOf<Int, Triple<EditText, com.google.android.material.textfield.MaterialAutoCompleteTextView, CheckBox>>()
            sourceLines.forEach { (line, remaining, product) ->
                val primaryLabel = product.primaryUnitLabel.ifBlank { product.unit }
                val availableUnits = buildList {
                    add(primaryLabel)
                    if (product.secondaryUnitLabel.isNotBlank() && (product.secondaryToPrimaryMilli ?: 0L) > 0L) {
                        add(product.secondaryUnitLabel)
                    }
                }
                root.addView(TextView(requireContext()).apply {
                    text = getString(
                        R.string.grn_line_available,
                        product.name,
                        BigDecimal.valueOf(line.quantityMilli, 3).stripTrailingZeros().toPlainString(),
                        BigDecimal.valueOf(remaining, 3).stripTrailingZeros().toPlainString(),
                        IndianNumberPolicy.currencyFromPaise(line.unitPricePaise),
                    )
                })
                val unitPicker = com.google.android.material.textfield.MaterialAutoCompleteTextView(requireContext()).apply {
                    inputType = InputType.TYPE_NULL
                    setAdapter(ArrayAdapter(requireContext(), android.R.layout.simple_list_item_1, availableUnits))
                    setText(primaryLabel, false)
                }
                root.addView(TextInputLayout(requireContext()).apply {
                    hint = getString(R.string.item_create_unit_hint)
                    boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
                    addView(unitPicker)
                })
                val input = EditText(requireContext()).apply {
                    hint = getString(R.string.grn_receive_quantity_in_unit, unitPicker.text.toString())
                    inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
                    filters = arrayOf(InputFilter.LengthFilter(18))
                }
                unitPicker.setOnItemClickListener { _, _, position, _ ->
                    input.hint = getString(R.string.grn_receive_quantity_in_unit, availableUnits.getOrNull(position).orEmpty())
                }
                root.addView(input)
                val overReceipt = CheckBox(requireContext()).apply { text = getString(R.string.grn_allow_over_receipt) }
                fields[line.lineNumber] = Triple(input, unitPicker, overReceipt)
                root.addView(overReceipt)
            }
            val overReceiptReason = EditText(requireContext()).apply {
                hint = getString(R.string.grn_over_receipt_reason)
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                minLines = 2
                filters = arrayOf(InputFilter.LengthFilter(500))
                visibility = View.GONE
            }
            root.addView(overReceiptReason)
            fields.values.forEach { row ->
                row.third.setOnCheckedChangeListener { _, checked ->
                    if (checked) overReceiptReason.visibility = View.VISIBLE
                    else if (fields.values.none { it.third.isChecked }) overReceiptReason.visibility = View.GONE
                }
            }
            val scroll = android.widget.ScrollView(requireContext()).apply { addView(root) }
            val dialog = MaterialAlertDialogBuilder(requireContext())
                .setTitle(order.documentNumber ?: order.orderId)
                .setView(scroll)
                .setNegativeButton(R.string.close, null)
                .setPositiveButton(R.string.grn_post_receipt, null)
                .create()
            dialog.setOnShowListener {
                dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                    val receiveLines = mutableListOf<LocalGrnLineDraft>()
                    var overReceiptUsed = false
                    sourceLines.forEach { (line, remaining, product) ->
                        val entry = fields[line.lineNumber]
                        val raw = entry?.first?.text?.toString()?.trim().orEmpty()
                        if (raw.isBlank()) return@forEach
                        val enteredQuantity = OrderDraftPolicy.quantityMilli(raw)
                        val selectedUnit = entry?.second?.text?.toString().orEmpty()
                        val primaryLabel = product.primaryUnitLabel.ifBlank { product.unit }
                        val factor = if (selectedUnit.equals(primaryLabel, ignoreCase = true)) null
                            else product.secondaryToPrimaryMilli?.takeIf {
                                product.secondaryUnitLabel.equals(selectedUnit, ignoreCase = true)
                            }
                        val quantity = enteredQuantity?.let {
                            runCatching { com.example.pos.stock.ItemUnitConversionPolicy.toPrimaryMilli(it, factor) }.getOrNull()
                        }
                        val isOverReceipt = quantity != null && quantity > remaining
                        if (quantity == null || (isOverReceipt && entry?.third?.isChecked != true)) {
                            Toast.makeText(requireContext(), R.string.grn_invalid_quantity, Toast.LENGTH_SHORT).show()
                            return@setOnClickListener
                        }
                        val approvedOverReceipt = isOverReceipt && entry?.third?.isChecked == true
                        overReceiptUsed = overReceiptUsed || approvedOverReceipt
                        receiveLines += LocalGrnLineDraft(
                            quantityMilli = quantity,
                            purchaseOrderId = order.orderId,
                            purchaseOrderLineNumber = line.lineNumber,
                            allowOverReceipt = approvedOverReceipt,
                            ownerApprovalReason = overReceiptReason.text?.toString()?.trim().takeIf { approvedOverReceipt },
                        )
                    }
                    if (receiveLines.isEmpty()) {
                        Toast.makeText(requireContext(), R.string.grn_invalid_quantity, Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    if (overReceiptUsed && overReceiptReason.text?.toString()?.trim().isNullOrBlank()) {
                        Toast.makeText(requireContext(), R.string.grn_over_receipt_reason_required, Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    val userId = PosApi.currentSessionUserId
                    if (userId == null || !OfflineDeviceKeyStore(appContext).isApprovedPrimaryWriter(companyId, userId)) {
                        Toast.makeText(requireContext(), R.string.grn_primary_writer_required, Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    val date = LocalDate.now(ZoneId.of("Asia/Kolkata")).toString()
                    val draft = LocalGrnPostingDraft(
                        scope = companyId,
                        clientRef = java.util.UUID.randomUUID().toString(),
                        supplierId = order.supplierId,
                        businessDate = date,
                        createdAtMillis = System.currentTimeMillis(),
                        actorUserId = userId,
                        lines = receiveLines,
                    )
                    dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).isEnabled = false
                    viewLifecycleOwner.lifecycleScope.launch {
                        try {
                            val result = withContext(Dispatchers.IO) {
                                if (companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId ||
                                    !PosApi.signedIn || !PosApi.isAdmin ||
                                    !OfflineDeviceKeyStore(appContext).isApprovedPrimaryWriter(companyId, userId)
                                ) throw SecurityException("This device is no longer the approved primary writer")
                                LocalGrnPostingRepository(PosDb.get(appContext)).post(draft)
                            }
                            if (!isAdded || companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId) return@launch
                            dialog.dismiss()
                            Toast.makeText(
                                requireContext(),
                                if (result == com.example.pos.ledger.LocalGrnPostResult.POSTED) R.string.grn_posted else R.string.grn_already_posted,
                                Toast.LENGTH_SHORT,
                            ).show()
                            SyncWorker.enqueueNow(appContext)
                            showLocalGrnRegister()
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: Exception) {
                            if (!isAdded) return@launch
                            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).isEnabled = true
                            Toast.makeText(
                                requireContext(),
                                error.message ?: getString(R.string.grn_post_failed),
                                Toast.LENGTH_LONG,
                            ).show()
                        }
                    }
                }
            }
            dialog.show()
        }
    }

    private fun showBusinessOrderDetails(
        order: PosApi.BusinessOrderRecord,
        companyId: String?,
        sessionId: String?,
    ) {
        val details = buildString {
            order.documentNumber?.let {
                append(getString(R.string.order_document_number))
                append(": ")
                append(displayName(it))
                append("\n")
            }
            append(getString(R.string.order_date))
            append(": ")
            append(order.orderDate)
            order.deliveryDate?.let {
                append("\n")
                append(getString(R.string.order_delivery_date))
                append(": ")
                append(it)
            }
            append("\n")
            append(getString(R.string.report_order_subtotal_pretax))
            append(": ")
            append(IndianNumberPolicy.currencyFromPaise(order.subtotalPaise))
            append("\n\n")
            append(getString(R.string.report_order_non_posting_notice))
        }
        val builder = MaterialAlertDialogBuilder(requireContext())
            .setTitle("${VoucherReferenceDisplayPolicy.reference(order.clientRef).orEmpty()} Â· ${displayName(order.orderType)} Â· ${masterRecordName(order.partyName)}")
            .setMessage(details)
            .setPositiveButton(R.string.close, null)
        if (order.status == "open") {
            builder.setNegativeButton(R.string.order_cancel) { _, _ ->
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.order_cancel)
                    .setMessage(R.string.order_cancel_confirm)
                    .setNegativeButton(R.string.close, null)
                    .setPositiveButton(R.string.order_cancel) { _, _ ->
                        if (companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId ||
                            !PosApi.signedIn || !PosApi.isAdmin
                        ) return@setPositiveButton
                        viewLifecycleOwner.lifecycleScope.launch {
                            val result = withContext(Dispatchers.IO) { PosApi.cancelBusinessOrder(order.id) }
                            if (!isAdded || companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId ||
                                !PosApi.signedIn || !PosApi.isAdmin
                            ) return@launch
                            when (result) {
                                PosApi.WriteResult.Ok -> {
                                    Sections.success(b.pageBody, getString(R.string.order_cancelled))
                                    showBusinessOrderRegister()
                                }
                                PosApi.WriteResult.NotSignedIn -> Toast.makeText(requireContext(), getString(R.string.finance_session_required), Toast.LENGTH_SHORT).show()
                                PosApi.WriteResult.NetworkError -> Toast.makeText(requireContext(), getString(R.string.parties_network_error), Toast.LENGTH_SHORT).show()
                                is PosApi.WriteResult.Rejected -> Toast.makeText(requireContext(), result.message, Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                    .show()
            }
        }
        builder.show()
    }

    internal fun openHomeTransactionShortcut(action: AddTransactionMenuPolicy.Action) {
        if (!PosApi.signedIn || !PosApi.isAdmin) return
        when (action) {
            AddTransactionMenuPolicy.Action.SALE_ORDER -> showOrderCreation("sale")
            AddTransactionMenuPolicy.Action.SALE_RETURN -> showSaleReturn()
            AddTransactionMenuPolicy.Action.DELIVERY_CHALLAN -> showDeliveryChallan()
            AddTransactionMenuPolicy.Action.ESTIMATE -> showOrderCreation("estimate")
            AddTransactionMenuPolicy.Action.PROFORMA_INVOICE -> showOrderCreation("proforma_invoice")
            AddTransactionMenuPolicy.Action.PURCHASE_ORDER -> showOrderCreation("purchase")
            AddTransactionMenuPolicy.Action.PURCHASE -> showPurchaseInvoice()
            AddTransactionMenuPolicy.Action.PURCHASE_RETURN -> showPurchaseReturn()
            AddTransactionMenuPolicy.Action.PURCHASE_ASSET -> showCreateFixedAssetDialog()
            AddTransactionMenuPolicy.Action.SALE_ASSET -> showSaleAssetDisposal()
            AddTransactionMenuPolicy.Action.JOURNAL -> startActivity(
                android.content.Intent(requireContext(), JournalEntryActivity::class.java),
            )
            AddTransactionMenuPolicy.Action.PARTY_TRANSFER -> showPartyTransfer()
            AddTransactionMenuPolicy.Action.EXPENSE -> showExpenseCategories()
            AddTransactionMenuPolicy.Action.OTHER_INCOME -> showOtherIncomeTransactions()
            else -> Unit
        }
    }

    private fun showPartyTransfer() {
        if (!PosApi.signedIn || !PosApi.isAdmin) {
            Snackbar.make(b.root, R.string.home_add_transaction_admin_required, Snackbar.LENGTH_LONG).show()
            return
        }
        val companyId = PosApi.currentCompanyId
        val sessionId = PosApi.customerLookupSessionId
        val loading = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.party_transfer_title)
            .setMessage(R.string.report_loading_body)
            .setCancelable(false)
            .create()
        loading.show()
        viewLifecycleOwner.lifecycleScope.launch {
            val parties = withContext(Dispatchers.IO) { PosApi.fetchParties(activeOnly = true) }
            if (!isAdded) { loading.dismiss(); return@launch }
            loading.dismiss()
            if (companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId ||
                !PosApi.signedIn || !PosApi.isAdmin
            ) return@launch
            if (parties == null || parties.size < 2) {
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.party_transfer_title)
                    .setMessage(R.string.party_transfer_load_failed)
                    .setNegativeButton(R.string.close, null)
                    .setPositiveButton(R.string.company_users_retry) { _, _ -> showPartyTransfer() }
                    .show()
                return@launch
            }

            val form = financeForm()
            form.addView(TextView(requireContext()).apply {
                setText(R.string.party_transfer_scope_note)
                setTextAppearance(R.style.TextAppearance_Hisab_Label)
                setPadding(dp(12), dp(4), dp(12), dp(12))
            })
            val types = arrayOf("customer", "supplier")
            val typeLabels = arrayOf(
                getString(R.string.party_transfer_customer),
                getString(R.string.party_transfer_supplier),
            )
            val type = android.widget.Spinner(requireContext()).apply {
                adapter = android.widget.ArrayAdapter(requireContext(), android.R.layout.simple_spinner_item, typeLabels)
                    .also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
                minimumHeight = dp(52)
            }
            val from = android.widget.Spinner(requireContext()).apply { minimumHeight = dp(52) }
            val to = android.widget.Spinner(requireContext()).apply { minimumHeight = dp(52) }
            form.addView(type)
            form.addView(TextView(requireContext()).apply { setText(R.string.party_transfer_from) })
            form.addView(from)
            form.addView(TextView(requireContext()).apply { setText(R.string.party_transfer_to) })
            form.addView(to)
            var filtered = parties.filter { it.partyType == "customer" }
            fun updatePartyOptions(partyType: String) {
                filtered = parties.filter { it.partyType == partyType }
                val labels = filtered.map { masterRecordName(it.name) }
                val fromOld = from.selectedItemPosition
                val toOld = to.selectedItemPosition
                listOf(from, to).forEach { spinner ->
                    spinner.adapter = android.widget.ArrayAdapter(
                        requireContext(), android.R.layout.simple_spinner_item, labels,
                    ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
                }
                if (filtered.size > 1) {
                    from.setSelection(fromOld.coerceIn(filtered.indices))
                    to.setSelection((toOld.takeIf { it in filtered.indices && it != from.selectedItemPosition } ?: 1)
                        .coerceIn(filtered.indices))
                }
            }
            updatePartyOptions(types[type.selectedItemPosition])
            type.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
                override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                    updatePartyOptions(types[position.coerceIn(types.indices)])
                }
            }
            val date = financeInput(
                form, getString(R.string.party_transfer_date),
                InputType.TYPE_CLASS_DATETIME or InputType.TYPE_DATETIME_VARIATION_DATE,
            ).apply {
                setText(java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).format(java.util.Date()))
            }
            val amount = financeInput(
                form, getString(R.string.party_transfer_amount),
                InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL,
            )
            val narration = financeInput(form, getString(R.string.party_transfer_narration), InputType.TYPE_CLASS_TEXT)
            val error = financeError(form)
            var pendingDraft: PosApi.PartyTransferDraft? = null
            var saving = false
            val dialog = MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.party_transfer_title)
                .setView(androidx.core.widget.NestedScrollView(requireContext()).apply { addView(form) })
                .setNegativeButton(R.string.close, null)
                .setPositiveButton(R.string.party_transfer_save, null)
                .create()
            dialog.setOnShowListener {
                val save = dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
                save.setOnClickListener {
                    if (saving) return@setOnClickListener
                    val source = filtered.getOrNull(from.selectedItemPosition)
                    val destination = filtered.getOrNull(to.selectedItemPosition)
                    val amountPaise = runCatching {
                        java.math.BigDecimal(amount.text?.toString()?.trim().orEmpty())
                            .movePointRight(2).setScale(0, java.math.RoundingMode.UNNECESSARY).longValueExact()
                    }.getOrNull()?.takeIf { it > 0 }
                    val dateText = date.text?.toString()?.trim().orEmpty()
                    if (source == null || destination == null || source.id == destination.id || amountPaise == null ||
                        !runCatching { java.time.LocalDate.parse(dateText) }.isSuccess
                    ) {
                        error.setText(R.string.party_transfer_invalid)
                        return@setOnClickListener
                    }
                    if (pendingDraft == null) {
                        pendingDraft = PosApi.PartyTransferDraft(
                            fromPartyId = source.id,
                            toPartyId = destination.id,
                            amountPaise = amountPaise,
                            txnDate = dateText,
                            narration = narration.text?.toString()?.trim().orEmpty(),
                            clientRef = "party-transfer-${java.util.UUID.randomUUID()}",
                        )
                    }
                    saving = true
                    save.isEnabled = false
                    error.text = ""
                    viewLifecycleOwner.lifecycleScope.launch {
                        val result = withContext(Dispatchers.IO) { PosApi.recordPartyTransfer(pendingDraft!!) }
                        if (!isAdded) return@launch
                        if (companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId ||
                            !PosApi.signedIn || !PosApi.isAdmin
                        ) {
                            dialog.dismiss()
                            return@launch
                        }
                        when (result) {
                            is PosApi.WriteResult.Ok -> {
                                dialog.dismiss()
                                Sections.success(b.pageBody, getString(R.string.party_transfer_created))
                            }
                            is PosApi.WriteResult.Rejected -> {
                                pendingDraft = null
                                error.text = result.message
                                saving = false
                                save.isEnabled = true
                            }
                            PosApi.WriteResult.NotSignedIn -> {
                                error.setText(R.string.finance_session_required)
                                saving = false
                                save.isEnabled = true
                            }
                            PosApi.WriteResult.NetworkError -> {
                                error.setText(R.string.parties_network_error)
                                saving = false
                                save.isEnabled = true
                            }
                        }
                    }
                }
            }
            dialog.show()
        }
    }

    private data class JournalRowUi(
        val account: MaterialButton,
        var accountCode: String,
        val side: Int,
        val amount: EditText,
    )

    private fun showJournalEntry() {
        if (!PosApi.signedIn || !PosApi.isAdmin) {
            Snackbar.make(b.root, R.string.home_add_transaction_admin_required, Snackbar.LENGTH_LONG).show()
            return
        }
        val companyId = PosApi.currentCompanyId
        val sessionId = PosApi.customerLookupSessionId
        val appContext = requireContext().applicationContext
        val loading = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.journal_entry_title)
            .setMessage(R.string.report_loading_body)
            .setCancelable(false)
            .create()
        loading.show()
        viewLifecycleOwner.lifecycleScope.launch {
            val accounts = withContext(Dispatchers.IO) {
                val db = PosDb.get(appContext)
                val cached = db.dao().localLedgerAccounts(companyId.orEmpty())
                val cachedLoaded = cached
                    .map { PosApi.JournalAccount(it.accountCode, it.name, it.type) }
                val fetched = if (PosApi.configured) PosApi.fetchJournalAccounts() else null
                val loaded = fetched ?: cachedLoaded
                if (loaded.isNotEmpty() && !companyId.isNullOrBlank()) {
                    db.dao().mergeLocalLedgerAccounts(
                        companyId,
                        loaded.filterNot { it.isGroup }
                            .map { LocalLedgerAccountEntity(companyId, it.code, it.name, it.type) },
                    )
                }
                if (!companyId.isNullOrBlank()) {
                    val businessDate = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kolkata"))
                    val settings = db.dao().localShopSnapshot(companyId)?.settingsJson.orEmpty()
                    val fyStart = runCatching {
                        org.json.JSONObject(settings).optString("financial_year_start", "04-01")
                    }.getOrDefault("04-01")
                    val financialYear = runCatching {
                        LocalInvoiceNumberPolicy.financialYear(businessDate, fyStart)
                    }.getOrNull()
                    if (financialYear != null && db.dao().localVoucherCounter(companyId, financialYear, "JV") == null) {
                        PosApi.fetchOfflineJournalCounter(businessDate.toString())?.takeIf { it.companyId == companyId }?.let { counter ->
                            db.dao().refreshLocalVoucherCounter(
                                scope = companyId,
                                financialYear = counter.financialYear,
                                series = "JV",
                                nextNumber = counter.nextNumber,
                                postedType = "journal",
                                isLocked = counter.isLocked,
                            )
                        }
                    }
                }
                loaded
            }
            if (!isAdded) { loading.dismiss(); return@launch }
            loading.dismiss()
            if (companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId ||
                !PosApi.signedIn || !PosApi.isAdmin
            ) return@launch
            if (accounts.isNullOrEmpty()) {
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.journal_entry_title)
                    .setMessage(R.string.journal_entry_accounts_unavailable)
                    .setPositiveButton(R.string.close, null)
                    .setNeutralButton(R.string.company_users_retry) { _, _ -> showJournalEntry() }
                    .show()
                return@launch
            }
            val chartAccounts = accounts.toMutableList()
            val postableAccounts = accounts.filterNot {
                it.isGroup || LocalManualJournalPolicy.isControlAccount(it.code)
            }.toMutableList()
            val selectableAccounts = accounts.filterNot { LocalManualJournalPolicy.isControlAccount(it.code) }
                .sortedWith(compareBy<PosApi.JournalAccount> { it.parentCode != null }.thenBy { it.code })
                .toMutableList()
            if (postableAccounts.isEmpty()) {
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.journal_entry_title)
                    .setMessage(R.string.journal_entry_accounts_unavailable)
                    .setPositiveButton(R.string.close, null)
                    .show()
                return@launch
            }

            val form = financeForm()
            val voucherHeader = MaterialCardView(requireContext()).apply {
                radius = dp(16).toFloat()
                cardElevation = 0f
                strokeWidth = dp(1)
                setStrokeColor(ContextCompat.getColor(context, R.color.color_border))
                setCardBackgroundColor(ContextCompat.getColor(context, R.color.color_surface_container))
                setContentPadding(dp(16), dp(14), dp(16), dp(14))
            }
            val headerContent = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
            headerContent.addView(TextView(requireContext()).apply {
                text = getString(R.string.journal_entry_title)
                setTextAppearance(R.style.TextAppearance_Hisab_Title)
            })
            headerContent.addView(TextView(requireContext()).apply {
                setText(R.string.journal_entry_new_voucher)
                setTextAppearance(R.style.TextAppearance_Hisab_Label)
                setPadding(0, dp(4), 0, 0)
            })
            voucherHeader.addView(headerContent)
            form.addView(voucherHeader, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(12) })
            val date = financeInput(
                form, getString(R.string.journal_entry_date),
                InputType.TYPE_CLASS_TEXT,
            ).apply {
                setText(journalDisplayDate(java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kolkata")).toString()))
            }
            var refreshAccountPickerRows: (() -> Unit)? = null
            form.addView(MaterialButton(
                requireContext(), null, com.google.android.material.R.attr.materialButtonOutlinedStyle,
            ).apply {
                setText(R.string.journal_entry_add_chart_account)
                minHeight = dp(52)
                setTextColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorPrimary))
                setOnClickListener {
                    showJournalAccountCreateDialog(chartAccounts, companyId, sessionId) { created ->
                        if (chartAccounts.none { it.code == created.code }) chartAccounts += created
                        if (postableAccounts.none { it.code == created.code } && !LocalManualJournalPolicy.isControlAccount(created.code)) postableAccounts += created
                        if (selectableAccounts.none { it.code == created.code }) selectableAccounts += created
                        refreshAccountPickerRows?.invoke()
                    }
                }
            })
            val debitRows = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
            val creditRows = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
            val rowUis = mutableListOf<JournalRowUi>()
            var addDebitLine: (() -> Unit)? = null
            var addCreditLine: (() -> Unit)? = null
            val accountPickers = mutableListOf<JournalRowUi>()
            fun accountLabel(account: PosApi.JournalAccount): String {
                val name = displayName(account.name)
                val parentName = account.parentCode?.let { parent ->
                    chartAccounts.firstOrNull { it.code == parent }?.let { displayName(it.name) }
                }
                return parentName?.let { "$it · $name" } ?: name
            }
            refreshAccountPickerRows = {
                accountPickers.forEach { row ->
                    selectableAccounts.firstOrNull { it.code == row.accountCode }?.let { selected ->
                        row.account.text = getString(R.string.journal_entry_search_ledger) + " · " + accountLabel(selected)
                    }
                }
            }
            val columns = LinearLayout(requireContext()).apply { orientation = LinearLayout.HORIZONTAL }
            listOf(
                getString(R.string.journal_entry_particulars) to 2f,
                getString(R.string.journal_entry_debit) to 1f,
                getString(R.string.journal_entry_credit) to 1f,
            ).forEachIndexed { index, (label, weight) ->
                columns.addView(TextView(requireContext()).apply {
                    text = label
                    setTextAppearance(R.style.TextAppearance_Hisab_Label)
                    gravity = if (index == 0) android.view.Gravity.START else android.view.Gravity.END
                    setPadding(if (index == 0) dp(12) else dp(2), dp(16), dp(8), dp(4))
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight))
            }
            form.addView(columns)
            fun addSectionHeading(label: String, side: String) {
                val heading = LinearLayout(requireContext()).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = android.view.Gravity.CENTER_VERTICAL
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    setBackgroundResource(R.drawable.panel_background)
                }
                heading.addView(TextView(requireContext()).apply {
                    text = side
                    setTextAppearance(R.style.TextAppearance_Hisab_Title)
                })
                heading.addView(TextView(requireContext()).apply {
                    text = label
                    setTextAppearance(R.style.TextAppearance_Hisab_Label)
                    setPadding(dp(10), 0, 0, 0)
                })
                form.addView(heading, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(12); bottomMargin = dp(4) })
            }
            addSectionHeading(getString(R.string.journal_entry_debit_lines), "Dr")
            form.addView(debitRows)
            form.addView(MaterialButton(
                requireContext(), null, com.google.android.material.R.attr.materialButtonOutlinedStyle,
            ).apply {
                setText(R.string.journal_entry_add_debit)
                minHeight = dp(48)
                setTextColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorPrimary))
                setOnClickListener { addDebitLine?.invoke() }
            })
            addSectionHeading(getString(R.string.journal_entry_credit_lines), "Cr")
            form.addView(creditRows)
            form.addView(MaterialButton(
                requireContext(), null, com.google.android.material.R.attr.materialButtonOutlinedStyle,
            ).apply {
                setText(R.string.journal_entry_add_credit)
                minHeight = dp(48)
                setTextColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorPrimary))
                setOnClickListener { addCreditLine?.invoke() }
            })
            fun chooseLedger(row: JournalRowUi) {
                val content = LinearLayout(requireContext()).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(20), dp(8), dp(20), dp(8))
                }
                val search = EditText(requireContext()).apply {
                    hint = getString(R.string.journal_entry_search_ledger)
                    setSingleLine(true)
                }
                val list = android.widget.ListView(requireContext())
                val matches = selectableAccounts.toMutableList()
                val adapter = android.widget.ArrayAdapter(
                    requireContext(), android.R.layout.simple_list_item_1,
                    matches.map { (if (it.isGroup) "Group · " else "Ledger · ") + accountLabel(it) },
                )
                list.adapter = adapter
                content.addView(search)
                content.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(360)))
                val picker = MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.journal_entry_search_ledger)
                    .setView(content)
                    .setNegativeButton(R.string.close, null)
                    .create()
                search.doAfterTextChanged { value ->
                    val query = value?.toString()?.trim().orEmpty()
                    matches.clear()
                    matches += selectableAccounts.filter { account ->
                        accountLabel(account).contains(query, true) || account.code.contains(query, true)
                    }
                    adapter.clear()
                    adapter.addAll(matches.map { (if (it.isGroup) "Group · " else "Ledger · ") + accountLabel(it) })
                }
                list.setOnItemClickListener { _, _, position, _ ->
                    val selected = matches.getOrNull(position) ?: return@setOnItemClickListener
                    val ledger = if (selected.isGroup) postableAccounts.firstOrNull { it.parentCode == selected.code } else selected
                    if (ledger != null && !ledger.isGroup) {
                        row.accountCode = ledger.code
                        row.account.text = getString(R.string.journal_entry_search_ledger) + " · " + accountLabel(ledger)
                        picker.dismiss()
                    } else {
                        MaterialAlertDialogBuilder(requireContext())
                            .setTitle(accountLabel(selected))
                            .setMessage("This account group has no selectable ledger yet.")
                            .setNegativeButton(R.string.close, null)
                            .setPositiveButton(R.string.journal_entry_add_chart_account) { _, _ ->
                                showJournalAccountCreateDialog(chartAccounts, companyId, sessionId) { created ->
                                    if (chartAccounts.none { it.code == created.code }) chartAccounts += created
                                    if (postableAccounts.none { it.code == created.code } && !LocalManualJournalPolicy.isControlAccount(created.code)) postableAccounts += created
                                    if (selectableAccounts.none { it.code == created.code }) selectableAccounts += created
                                    row.accountCode = created.code
                                    refreshAccountPickerRows?.invoke()
                                    picker.dismiss()
                                }
                            }.show()
                    }
                }
                picker.show()
            }
            val totals = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.HORIZONTAL
                setBackgroundResource(R.drawable.panel_background)
            }
            val debitTotal = TextView(requireContext())
            val creditTotal = TextView(requireContext())
            listOf(
                Triple(getString(R.string.journal_entry_total), 2f, null),
                Triple("", 1f, debitTotal),
                Triple("", 1f, creditTotal),
            ).forEachIndexed { index, (label, weight, valueView) ->
                val cell = valueView ?: TextView(requireContext())
                cell.text = label
                cell.setTextAppearance(R.style.TextAppearance_Hisab_Title)
                cell.gravity = if (index == 0) android.view.Gravity.START else android.view.Gravity.END
                cell.setPadding(if (index == 0) dp(12) else dp(2), dp(12), dp(8), dp(12))
                totals.addView(cell, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight))
            }
            form.addView(totals)
            fun rowAmountPaise(row: JournalRowUi): Long = runCatching {
                java.math.BigDecimal(row.amount.text?.toString()?.trim().orEmpty())
                    .movePointRight(2).setScale(0, java.math.RoundingMode.UNNECESSARY).longValueExact()
                    .takeIf { it > 0L } ?: 0L
            }.getOrDefault(0L)
            fun updateTotals() {
                var debit = 0L
                var credit = 0L
                rowUis.forEach { row ->
                    val amount = rowAmountPaise(row)
                    if (row.side == 0) {
                        debit = runCatching { Math.addExact(debit, amount) }.getOrDefault(Long.MAX_VALUE)
                    } else {
                        credit = runCatching { Math.addExact(credit, amount) }.getOrDefault(Long.MAX_VALUE)
                    }
                }
                val currency = java.text.NumberFormat.getCurrencyInstance(java.util.Locale("en", "IN")).apply {
                    minimumFractionDigits = 2
                    maximumFractionDigits = 2
                }
                debitTotal.text = currency.format(java.math.BigDecimal.valueOf(debit, 2))
                creditTotal.text = currency.format(java.math.BigDecimal.valueOf(credit, 2))
                val color = ContextCompat.getColor(
                    requireContext(), if (debit > 0L && debit == credit) R.color.color_success else R.color.color_text_primary,
                )
                debitTotal.setTextColor(color)
                creditTotal.setTextColor(color)
            }
            fun addLine(defaultAccount: Int = 0, side: Int = 0) {
                val lineCard = MaterialCardView(requireContext()).apply {
                    radius = dp(12).toFloat()
                    cardElevation = 0f
                    strokeWidth = dp(1)
                    setStrokeColor(ContextCompat.getColor(context, R.color.color_border))
                    setCardBackgroundColor(ContextCompat.getColor(context, R.color.color_surface_container))
                    setContentPadding(dp(12), dp(8), dp(12), dp(8))
                }
                val lineForm = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
                val selectedAccount = postableAccounts.getOrNull(defaultAccount) ?: postableAccounts.first()
                val account = MaterialButton(
                    requireContext(), null, com.google.android.material.R.attr.materialButtonOutlinedStyle,
                ).apply {
                    text = getString(R.string.journal_entry_search_ledger) + " · " + accountLabel(selectedAccount)
                    minimumHeight = dp(48)
                    gravity = android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL
                }
                val amount = EditText(requireContext()).apply {
                    hint = getString(R.string.journal_entry_amount)
                    inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
                    setSingleLine(true)
                    minHeight = dp(52)
                }
                val particulars = LinearLayout(requireContext()).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(if (side == 0) 0 else dp(16), 0, 0, 0)
                }
                particulars.addView(TextView(requireContext()).apply {
                    text = if (side == 0) "Dr" else "Cr"
                    setTextAppearance(R.style.TextAppearance_Hisab_Label)
                    gravity = android.view.Gravity.CENTER_VERTICAL
                })
                particulars.addView(account, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                lineForm.addView(particulars)
                val amountColumns = LinearLayout(requireContext()).apply { orientation = LinearLayout.HORIZONTAL }
                val emptyColumn = TextView(requireContext())
                if (side == 0) {
                    amountColumns.addView(amount, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    amountColumns.addView(emptyColumn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                } else {
                    amountColumns.addView(emptyColumn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    amountColumns.addView(amount, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                }
                lineForm.addView(amountColumns)
                lineCard.addView(lineForm)
                (if (side == 0) debitRows else creditRows).addView(lineCard, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { setMargins(0, dp(4), 0, dp(8)) })
                val rowUi = JournalRowUi(account, selectedAccount.code, side, amount)
                rowUis += rowUi
                accountPickers += rowUi
                account.setOnClickListener { chooseLedger(rowUi) }
                amount.doAfterTextChanged { updateTotals() }
                updateTotals()
            }
            addLine()
            addLine(defaultAccount = minOf(1, postableAccounts.lastIndex), side = 1)
            addDebitLine = { if (rowUis.size < 100) addLine() }
            addCreditLine = { if (rowUis.size < 100) addLine(side = 1) }
            val narration = financeInput(form, getString(R.string.journal_entry_narration), InputType.TYPE_CLASS_TEXT)
            val footerActions = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(0, dp(12), 0, dp(12))
            }
            footerActions.addView(MaterialButton(requireContext()).apply {
                setText(R.string.journal_entry_add)
                minHeight = dp(52)
            }, LinearLayout.LayoutParams(0, dp(52), 1f))
            footerActions.addView(MaterialButton(
                requireContext(), null, com.google.android.material.R.attr.materialButtonOutlinedStyle,
            ).apply {
                setText(R.string.journal_entry_history)
                minHeight = dp(52)
                setOnClickListener { showLocalJournalHistory(companyId, sessionId) }
            }, LinearLayout.LayoutParams(0, dp(52), 1f).apply { leftMargin = dp(8) })
            form.addView(footerActions)
            val error = financeError(form)
            val journalScroll = androidx.core.widget.NestedScrollView(requireContext()).apply {
                isFillViewport = true
                setBackgroundColor(ContextCompat.getColor(context, R.color.color_surface_base))
                addView(form)
            }
            val dialog = MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.journal_entry_title)
                .setView(journalScroll)
                .setNegativeButton(R.string.close, null)
                .create()
            dialog.window?.setWindowAnimations(R.style.TransactionWindowAnimation)
            dialog.setOnShowListener {
                dialog.window?.apply {
                    setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    setBackgroundDrawableResource(android.R.color.transparent)
                }
                val saveJournal: () -> Unit = save@{
                    val dateText = date.text?.toString()?.trim().orEmpty()
                    val entryDate = runCatching {
                        java.time.LocalDate.parse(
                            dateText,
                            java.time.format.DateTimeFormatter.ofPattern("dd-MMM-uuuu", java.util.Locale.ENGLISH),
                        ).toString()
                    }.getOrNull()
                    val narrationText = narration.text?.toString()?.trim().orEmpty()
                    val inputs = rowUis.mapNotNull { row ->
                        val account = postableAccounts.firstOrNull { it.code == row.accountCode } ?: return@mapNotNull null
                        val raw = row.amount.text?.toString()?.trim().orEmpty()
                        val amountPaise = runCatching {
                            java.math.BigDecimal(raw).movePointRight(2)
                                .setScale(0, java.math.RoundingMode.UNNECESSARY).longValueExact()
                        }.getOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
                        if (row.side == 0) {
                            PosApi.JournalLineInput(account.code, amountPaise, 0L)
                        } else {
                            PosApi.JournalLineInput(account.code, 0L, amountPaise)
                        }
                    }
                    val debit = inputs.fold(0L) { total, line ->
                        runCatching { Math.addExact(total, line.debitPaise) }.getOrDefault(Long.MAX_VALUE)
                    }
                    val credit = inputs.fold(0L) { total, line ->
                        runCatching { Math.addExact(total, line.creditPaise) }.getOrDefault(Long.MAX_VALUE)
                    }
                    val repeatedLedger = inputs.groupingBy { it.accountCode }.eachCount().values.any { it > 1 }
                    if (repeatedLedger) {
                        error.setText(R.string.journal_entry_duplicate_account)
                        return@save
                    }
                    if (entryDate == null || narrationText.isBlank() || inputs.size != rowUis.size ||
                        inputs.size < 2 || debit <= 0L || debit != credit
                    ) {
                        error.setText(R.string.journal_entry_balance_error)
                        return@save
                    }
                    dialog.dismiss()
                    submitJournalEntry(
                        java.util.UUID.randomUUID().toString(), entryDate, narrationText,
                        inputs.sortedBy { if (it.debitPaise > 0L) 0 else 1 }, companyId, sessionId,
                    )
                }
                footerActions.getChildAt(0).setOnClickListener { saveJournal() }
            }
            dialog.show()
        }
    }

    private fun showLocalJournalHistory(companyId: String?, sessionId: String?) {
        val scope = companyId?.takeIf(String::isNotBlank) ?: return
        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val (entries, accountNames, linesByRef) = withContext(Dispatchers.IO) {
                val dao = PosDb.get(appContext).dao()
                val vouchers = dao.recentLocalLedgerVouchers(scope, "journal", 100)
                Triple(
                    vouchers,
                    dao.localLedgerAccounts(scope).associate { it.accountCode to it.name },
                    vouchers.associate { it.clientRef to dao.localLedgerLines(scope, it.clientRef) },
                )
            }
            if (!isAdded || scope != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId) return@launch
            val labels = entries.map { entry ->
                "${journalDisplayDate(entry.date)} · ${VoucherReferenceDisplayPolicy.reference(entry.reference) ?: getString(R.string.journal_entry_title)} · ${entry.narration} · ${IndianNumberPolicy.currencyFromPaise(entry.totalPaise)}"
            }
            val builder = MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.journal_entry_history)
                .setPositiveButton(R.string.close, null)
            if (labels.isEmpty()) {
                builder.setMessage(R.string.journal_entry_history_empty)
            } else {
                builder.setItems(labels.toTypedArray()) { _, index ->
                    showLocalJournalVoucher(entries[index], linesByRef[entries[index].clientRef].orEmpty(), accountNames)
                }
            }
            builder.show()
        }
    }

    private fun journalDisplayDate(isoDate: String): String = runCatching {
        java.time.LocalDate.parse(isoDate).format(
            java.time.format.DateTimeFormatter.ofPattern("dd-MMM-uuuu", java.util.Locale.ENGLISH),
        )
    }.getOrDefault(isoDate)

    private fun showLocalJournalVoucher(
        voucher: com.example.pos.data.LocalLedgerVoucherEntity,
        lines: List<com.example.pos.data.LocalLedgerLineEntity>,
        accountNames: Map<String, String>,
    ) {
        val content = financeForm()
        content.addView(TextView(requireContext()).apply {
            text = "${VoucherReferenceDisplayPolicy.reference(voucher.reference) ?: getString(R.string.journal_entry_title)}     Date: ${journalDisplayDate(voucher.date)}"
            setTextAppearance(R.style.TextAppearance_Hisab_Title)
            setPadding(dp(12), dp(12), dp(12), dp(12))
        })
        fun addColumns(particulars: String, debit: String, credit: String, isHeader: Boolean = false) {
            val row = LinearLayout(requireContext()).apply { orientation = LinearLayout.HORIZONTAL }
            listOf(particulars to 2f, debit to 1f, credit to 1f).forEachIndexed { index, (value, weight) ->
                row.addView(TextView(requireContext()).apply {
                    text = value
                    if (isHeader) setTextAppearance(R.style.TextAppearance_Hisab_Label)
                    gravity = if (index == 0) android.view.Gravity.START else android.view.Gravity.END
                    setPadding(if (index == 0) dp(12) else dp(2), dp(8), dp(8), dp(8))
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight))
            }
            content.addView(row)
        }
        addColumns(getString(R.string.journal_entry_particulars), getString(R.string.journal_entry_debit), getString(R.string.journal_entry_credit), true)
        val ordered = lines.sortedWith(compareBy<com.example.pos.data.LocalLedgerLineEntity> { it.debitPaise == 0L }.thenBy { it.lineNumber })
        ordered.forEach { line ->
            val name = displayName(accountNames[line.accountCode] ?: line.accountCode)
            if (line.debitPaise > 0L) {
                addColumns("Dr  $name", IndianNumberPolicy.amountFromPaise(line.debitPaise), "")
            } else {
                addColumns("    Cr  $name", "", IndianNumberPolicy.amountFromPaise(line.creditPaise))
            }
        }
        val debit = ordered.fold(0L) { sum, line -> Math.addExact(sum, line.debitPaise) }
        val credit = ordered.fold(0L) { sum, line -> Math.addExact(sum, line.creditPaise) }
        addColumns(getString(R.string.journal_entry_total), IndianNumberPolicy.amountFromPaise(debit), IndianNumberPolicy.amountFromPaise(credit), true)
        content.addView(TextView(requireContext()).apply {
            text = getString(R.string.journal_entry_narration_display, voucher.narration)
            setPadding(dp(12), dp(12), dp(12), dp(16))
        })
        val scroll = androidx.core.widget.NestedScrollView(requireContext()).apply { addView(content) }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.journal_entry_title)
            .setView(scroll)
            .setPositiveButton(R.string.close, null)
            .show()
    }

    private fun showJournalAccountCreateDialog(
        accounts: List<PosApi.JournalAccount>,
        companyId: String?,
        sessionId: String?,
        onCreated: (PosApi.JournalAccount) -> Unit,
    ) {
        val namesByCode = accounts.associate { it.code to displayName(it.name) }
        val heads = accounts.filter { it.isGroup }.sortedWith(
            compareBy<PosApi.JournalAccount> { it.parentCode != null }.thenBy { it.code },
        )
        if (heads.isEmpty()) {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.journal_entry_add_chart_account)
                .setMessage("Account groups are unavailable. Refresh the company chart while online, then try again.")
                .setPositiveButton(R.string.close, null)
                .show()
            return
        }
        val form = financeForm()
        val name = financeInput(form, "Account name", InputType.TYPE_CLASS_TEXT)
        val head = android.widget.Spinner(requireContext()).apply {
            adapter = android.widget.ArrayAdapter(
                requireContext(), android.R.layout.simple_spinner_item,
                heads.map { group ->
                    val name = displayName(group.name)
                    group.parentCode?.let { parent -> "${namesByCode[parent].orEmpty()}  ›  $name" } ?: name
                },
            ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
            minimumHeight = dp(52)
        }
        form.addView(head)
        val nature = TextView(requireContext()).apply {
            setTextAppearance(R.style.TextAppearance_Hisab_Label)
            setPadding(dp(12), dp(8), dp(12), dp(12))
        }
        fun renderNature() {
            nature.text = "Nature: ${displayName(heads.getOrNull(head.selectedItemPosition)?.type.orEmpty())}"
        }
        head.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) = renderNature()
        }
        renderNature()
        form.addView(nature)
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle("Add chart account")
            .setView(form)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.order_save, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val cleanName = name.text?.toString()?.trim().orEmpty()
                val selectedHead = heads.getOrNull(head.selectedItemPosition) ?: return@setOnClickListener
                if (cleanName.isBlank() || cleanName.length > 120) {
                    name.error = "Enter an account name up to 120 characters"
                    return@setOnClickListener
                }
                val scope = companyId?.takeIf(String::isNotBlank)
                if (scope == null) {
                    Snackbar.make(b.root, "Select a company before adding an account.", Snackbar.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).isEnabled = false
                viewLifecycleOwner.lifecycleScope.launch {
                    val result = withContext(Dispatchers.IO) {
                        val created = PosApi.createJournalAccount(cleanName, selectedHead.code)
                        val createdAccount = created.account
                        if (created.result == PosApi.WriteResult.Ok && createdAccount != null) {
                            PosDb.get(requireContext().applicationContext).dao().mergeLocalLedgerAccounts(
                                scope,
                                listOf(LocalLedgerAccountEntity(
                                    scope, createdAccount.code, createdAccount.name, createdAccount.type,
                                )),
                            )
                        }
                        created
                    }
                    if (!isAdded || scope != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId) {
                        dialog.dismiss()
                        return@launch
                    }
                    val write = result.result
                    val created = result.account
                    if (write == PosApi.WriteResult.Ok && created != null) {
                        dialog.dismiss()
                        onCreated(created)
                    } else {
                        dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).isEnabled = true
                        val message = (write as? PosApi.WriteResult.Rejected)?.message
                            ?: "Account could not be created. Check the connection and retry."
                        name.error = message
                        Snackbar.make(b.root, message, Snackbar.LENGTH_LONG).show()
                    }
                }
            }
        }
        dialog.show()
    }

    private fun submitJournalEntry(
        clientRef: String,
        entryDate: String,
        narration: String,
        lines: List<PosApi.JournalLineInput>,
        companyId: String?,
        sessionId: String?,
    ) {
        val loading = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.journal_entry_title)
            .setMessage(R.string.report_loading_body)
            .setCancelable(false)
            .create()
        loading.show()
        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                val scope = companyId?.takeIf(String::isNotBlank)
                    ?: return@withContext PosApi.WriteResult.Rejected(400, "Company scope is unavailable")
                val userId = PosApi.currentSessionUserId
                    ?: return@withContext PosApi.WriteResult.NotSignedIn
                val db = PosDb.get(appContext)
                val writer = OfflineDeviceKeyStore(appContext)
                if (!PosApi.isAdmin || !writer.isApprovedPrimaryWriter(scope, userId)) {
                    return@withContext PosApi.WriteResult.Rejected(403, "This device is not the approved primary writer")
                }
                if (db.dao().localBootstrapState(scope)?.ready != true) {
                    return@withContext PosApi.WriteResult.Rejected(409, "Complete company setup is required before local posting")
                }
                try {
                    val allowedAccounts = db.dao().localLedgerAccounts(scope).map { it.accountCode }.toSet()
                    val validated = LocalManualJournalPolicy.validate(
                        clientRef,
                        entryDate,
                        narration,
                        lines.map { LocalJournalLine(it.accountCode, it.debitPaise, it.creditPaise) },
                        allowedAccounts,
                    )
                    val settingsJson = db.dao().localShopSnapshot(scope)?.settingsJson
                        ?: return@withContext PosApi.WriteResult.Rejected(409, "Company settings are not cached for local posting")
                    val financialYearStart = runCatching {
                        org.json.JSONObject(settingsJson).optString("financial_year_start", "04-01")
                    }.getOrDefault("04-01")
                    val financialYear = LocalInvoiceNumberPolicy.financialYear(
                        java.time.LocalDate.parse(entryDate), financialYearStart,
                    )
                    if (db.dao().localVoucherCounter(scope, financialYear, "JV") == null) {
                        return@withContext PosApi.WriteResult.Rejected(409, "Journal number counter is not ready for this financial year")
                    }
                    LocalLedgerRepository(db).postNumberedJournal(
                        LocalJournalVoucherDraft(
                            scope = scope,
                            clientRef = clientRef,
                            type = "journal",
                            reference = null,
                            narration = narration,
                            date = entryDate,
                            postedAtMillis = System.currentTimeMillis(),
                            actorUserId = userId,
                        ),
                        validated.lines,
                        financialYear,
                    )
                    PosApi.WriteResult.Ok
                } catch (error: IllegalArgumentException) {
                    PosApi.WriteResult.Rejected(400, error.message ?: "Journal entry is invalid")
                } catch (error: IllegalStateException) {
                    PosApi.WriteResult.Rejected(409, error.message ?: "Journal entry could not be posted")
                }
            }
            if (!isAdded) { loading.dismiss(); return@launch }
            loading.dismiss()
            if (companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId) return@launch
            when (result) {
                PosApi.WriteResult.Ok -> Sections.success(b.root, getString(R.string.journal_entry_saved))
                PosApi.WriteResult.NotSignedIn -> Toast.makeText(requireContext(), R.string.login_signed_out, Toast.LENGTH_LONG).show()
                PosApi.WriteResult.NetworkError -> MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.journal_entry_title)
                    .setMessage(getString(R.string.order_save_failed))
                    .setPositiveButton(R.string.close, null)
                    .show()
                is PosApi.WriteResult.Rejected -> MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.journal_entry_title)
                    .setMessage(result.message)
                    .setPositiveButton(R.string.close, null)
                    .show()
            }
        }
    }

    private data class DeliveryChallanRowUi(
        val item: android.widget.Spinner,
        val location: android.widget.Spinner,
        val quantity: EditText,
    )

    private fun showDeliveryChallan() {
        if (!PosApi.signedIn || !PosApi.isAdmin) {
            Snackbar.make(b.root, R.string.home_add_transaction_admin_required, Snackbar.LENGTH_LONG).show()
            return
        }
        val companyId = PosApi.currentCompanyId
        val sessionId = PosApi.customerLookupSessionId
        val loading = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.delivery_challan_title)
            .setMessage(R.string.report_loading_body)
            .setCancelable(false)
            .create()
        loading.show()
        viewLifecycleOwner.lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    Triple(PosApi.fetchProducts(), PosApi.fetchParties(activeOnly = true), PosApi.fetchStockLocations())
                }.getOrNull()
            }
            if (!isAdded) { loading.dismiss(); return@launch }
            loading.dismiss()
            if (companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId ||
                !PosApi.signedIn || !PosApi.isAdmin
            ) return@launch
            val products = loaded?.first?.filter { it.kind == "good" }.orEmpty()
            val parties = loaded?.second?.filter { it.partyType == "customer" || it.partyType == "supplier" }.orEmpty()
            val locations = loaded?.third?.filter { it.active }.orEmpty()
            if (loaded == null || products.isEmpty() || parties.isEmpty() || locations.isEmpty()) {
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.delivery_challan_title)
                    .setMessage(R.string.delivery_challan_load_failed)
                    .setNegativeButton(R.string.close, null)
                    .setPositiveButton(R.string.company_users_retry) { _, _ -> showDeliveryChallan() }
                    .show()
                return@launch
            }

            val form = financeForm()
            form.addView(TextView(requireContext()).apply {
                setText(R.string.delivery_challan_stock_note)
                setTextAppearance(R.style.TextAppearance_Hisab_Label)
                setPadding(dp(12), dp(4), dp(12), dp(12))
            })
            val party = android.widget.Spinner(requireContext()).apply {
                adapter = android.widget.ArrayAdapter(
                    requireContext(), android.R.layout.simple_spinner_item,
                    parties.map { masterRecordName(it.name) },
                ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
                minimumHeight = dp(52)
            }
            form.addView(party)
            val date = financeInput(
                form, getString(R.string.delivery_challan_date),
                InputType.TYPE_CLASS_DATETIME or InputType.TYPE_DATETIME_VARIATION_DATE,
            ).apply {
                setText(java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).format(java.util.Date()))
            }
            val purposeLabels = arrayOf(
                getString(R.string.delivery_challan_purpose_customer),
                getString(R.string.delivery_challan_purpose_job_work),
                getString(R.string.delivery_challan_purpose_approval),
                getString(R.string.delivery_challan_purpose_other),
            )
            val purposeValues = arrayOf("Customer delivery", "Job work", "Sale or return / approval", "Other movement")
            val purpose = android.widget.Spinner(requireContext()).apply {
                adapter = android.widget.ArrayAdapter(
                    requireContext(), android.R.layout.simple_spinner_item, purposeLabels,
                ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
                minimumHeight = dp(52)
            }
            form.addView(purpose)
            val narration = financeInput(form, getString(R.string.delivery_challan_narration), InputType.TYPE_CLASS_TEXT)
            val linesContainer = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
            form.addView(linesContainer)
            val rowUis = mutableListOf<DeliveryChallanRowUi>()
            val itemLabels = products.map { "${masterRecordName(it.name)} Â· ${it.unit}" }
            val locationLabels = locations.map { masterRecordName(it.name) }
            fun addLine() {
                if (rowUis.size >= 100) return
                val card = MaterialCardView(requireContext()).apply {
                    radius = dp(12).toFloat()
                    cardElevation = 0f
                    strokeWidth = dp(1)
                    setStrokeColor(ContextCompat.getColor(context, R.color.color_border))
                    setCardBackgroundColor(ContextCompat.getColor(context, R.color.color_surface_container))
                    setContentPadding(dp(12), dp(8), dp(12), dp(8))
                }
                val content = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
                val item = android.widget.Spinner(requireContext()).apply {
                    adapter = android.widget.ArrayAdapter(
                        requireContext(), android.R.layout.simple_spinner_item, itemLabels,
                    ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
                    minimumHeight = dp(48)
                }
                val location = android.widget.Spinner(requireContext()).apply {
                    adapter = android.widget.ArrayAdapter(
                        requireContext(), android.R.layout.simple_spinner_item, locationLabels,
                    ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
                    minimumHeight = dp(48)
                }
                val quantity = EditText(requireContext()).apply {
                    hint = getString(R.string.delivery_challan_quantity)
                    inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
                    setSingleLine(true)
                    minHeight = dp(52)
                }
                content.addView(item)
                content.addView(location)
                content.addView(quantity)
                card.addView(content)
                linesContainer.addView(card, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { setMargins(0, dp(4), 0, dp(8)) })
                rowUis += DeliveryChallanRowUi(item, location, quantity)
            }
            addLine()
            form.addView(android.widget.Button(requireContext()).apply {
                setText(R.string.delivery_challan_add_line)
                setOnClickListener { addLine() }
            })
            val error = financeError(form)
            val dialog = MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.delivery_challan_title)
                .setView(androidx.core.widget.NestedScrollView(requireContext()).apply { addView(form) })
                .setNegativeButton(R.string.close, null)
                .setPositiveButton(R.string.delivery_challan_save, null)
                .create()
            dialog.setOnShowListener {
                dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                    val selectedParty = parties.getOrNull(party.selectedItemPosition)
                    val dateText = date.text?.toString()?.trim().orEmpty()
                    val purposeIndex = purpose.selectedItemPosition.coerceIn(purposeValues.indices)
                    val narrationText = narration.text?.toString()?.trim().orEmpty()
                    val lines = rowUis.mapNotNull { row ->
                        val item = products.getOrNull(row.item.selectedItemPosition) ?: return@mapNotNull null
                        val location = locations.getOrNull(row.location.selectedItemPosition) ?: return@mapNotNull null
                        val rawQuantity = row.quantity.text?.toString()?.trim().orEmpty()
                        val decimal = runCatching { java.math.BigDecimal(rawQuantity) }.getOrNull()
                            ?.takeIf { it.signum() > 0 && it.scale().coerceAtLeast(0) <= 3 }
                            ?: return@mapNotNull null
                        PosApi.DeliveryChallanLineDraft(
                            productId = item.id,
                            quantity = decimal.stripTrailingZeros().toPlainString(),
                            fromLocationId = location.id,
                        )
                    }
                    val duplicateLine = lines.groupingBy { "${it.productId}\u0000${it.fromLocationId}" }
                        .eachCount().values.any { it > 1 }
                    if (selectedParty == null || dateText.length != 10 || lines.size != rowUis.size || duplicateLine) {
                        error.setText(R.string.delivery_challan_invalid)
                        return@setOnClickListener
                    }
                    dialog.dismiss()
                    submitDeliveryChallan(
                        clientRef = java.util.UUID.randomUUID().toString(),
                        partyId = selectedParty.id,
                        issueDate = dateText,
                        purpose = purposeValues[purposeIndex],
                        narration = narrationText,
                        lines = lines,
                        companyId = companyId,
                        sessionId = sessionId,
                    )
                }
            }
            dialog.show()
        }
    }

    private fun submitDeliveryChallan(
        clientRef: String,
        partyId: Int,
        issueDate: String,
        purpose: String,
        narration: String,
        lines: List<PosApi.DeliveryChallanLineDraft>,
        companyId: String?,
        sessionId: String?,
    ) {
        val loading = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.delivery_challan_title)
            .setMessage(R.string.report_loading_body)
            .setCancelable(false)
            .create()
        loading.show()
        viewLifecycleOwner.lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                PosApi.recordDeliveryChallan(clientRef, partyId, issueDate, purpose, narration, lines)
            }
            if (!isAdded) { loading.dismiss(); return@launch }
            loading.dismiss()
            if (companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId) return@launch
            when (result) {
                PosApi.WriteResult.Ok -> {
                    val saved = withContext(Dispatchers.IO) {
                        PosApi.fetchDeliveryChallans()?.firstOrNull { it.clientRef == clientRef }
                    }
                    if (companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId) return@launch
                    MaterialAlertDialogBuilder(requireContext())
                        .setTitle(R.string.delivery_challan_title)
                        .setMessage(getString(R.string.delivery_challan_saved, saved?.challanNumber.orEmpty()))
                        .setPositiveButton(R.string.close, null)
                        .show()
                }
                PosApi.WriteResult.NotSignedIn -> Toast.makeText(requireContext(), R.string.login_signed_out, Toast.LENGTH_LONG).show()
                PosApi.WriteResult.NetworkError -> MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.delivery_challan_title)
                    .setMessage(getString(R.string.order_save_failed) + "\n\n" + getString(R.string.journal_entry_retry_note))
                    .setNegativeButton(R.string.close, null)
                    .setPositiveButton(R.string.company_users_retry) { _, _ ->
                        submitDeliveryChallan(clientRef, partyId, issueDate, purpose, narration, lines, companyId, sessionId)
                    }
                    .show()
                is PosApi.WriteResult.Rejected -> MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.delivery_challan_title)
                    .setMessage(result.message)
                    .setPositiveButton(R.string.close, null)
                    .show()
            }
        }
    }

    private fun showSaleReturn() {
        if (!PosApi.signedIn || !PosApi.isAdmin) {
            Snackbar.make(b.root, R.string.home_add_transaction_admin_required, Snackbar.LENGTH_LONG).show()
            return
        }
        val companyId = PosApi.currentCompanyId
        val sessionId = PosApi.customerLookupSessionId
        val userId = PosApi.currentSessionUserId
        val appContext = requireContext().applicationContext
        val localPrimaryWriter = companyId != null && userId != null &&
            OfflineDeviceKeyStore(appContext).isApprovedPrimaryWriter(companyId, userId)
        if (localPrimaryWriter) {
            showLocalSaleReturn(companyId!!, userId!!, sessionId)
            return
        }
        val loading = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.sale_return_choose_invoice)
            .setMessage(R.string.report_loading_body)
            .setCancelable(false)
            .create()
        loading.show()
        viewLifecycleOwner.lifecycleScope.launch {
            val sales = withContext(Dispatchers.IO) { PosApi.fetchSalesForReturn() }
            if (!isAdded) return@launch
            loading.dismiss()
            if (companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId ||
                !PosApi.signedIn || !PosApi.isAdmin
            ) return@launch
            if (sales == null) {
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.sale_return_choose_invoice)
                    .setMessage(R.string.sale_return_invoice_unavailable)
                    .setNegativeButton(R.string.close, null)
                    .setPositiveButton(R.string.company_users_retry) { _, _ -> showSaleReturn() }
                    .show()
                return@launch
            }
            val eligible = sales.filter { !it.invoiceNo.isNullOrBlank() && it.totalPaise > 0 }
            if (eligible.isEmpty()) {
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.sale_return_choose_invoice)
                    .setMessage(R.string.sale_return_no_eligible_sales)
                    .setPositiveButton(R.string.close, null)
                    .show()
                return@launch
            }
            val labels = eligible.map { sale ->
                "${displayName(sale.invoiceNo.orEmpty())} Â· ${sale.soldAt.take(10)} Â· ${IndianNumberPolicy.currencyFromPaise(sale.totalPaise)}"
            }.toTypedArray()
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.sale_return_choose_invoice)
                .setItems(labels) { _, index ->
                    val selected = eligible.getOrNull(index) ?: return@setItems
                    openSaleReturnLines(selected.clientRef, companyId, sessionId)
                }
                .setNegativeButton(R.string.close, null)
                .show()
        }
    }

    private data class LocalReturnLine(val index: Int, val productId: String, val name: String, val unit: String, val remainingMilli: Long)

    private fun showLocalSaleReturn(companyId: String, userId: Int, sessionId: String?) {
        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val db = PosDb.get(appContext)
            val rows = withContext(Dispatchers.IO) {
                val dao = db.dao()
                val sales = mutableListOf<com.example.pos.data.LocalSaleDocumentEntity>()
                dao.recentLocalSaleDocuments(companyId, 100).filter { it.totalPaise > 0 }.forEach { sale ->
                    if (dao.localLedgerVoucher(companyId, sale.clientRef)?.type == "sale") sales += sale
                }
                val notes = dao.localCreditNotes(companyId, "0000-01-01", "9999-12-31")
                sales to notes
            }
            if (!isAdded || companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId) return@launch
            val (sales, notes) = rows
            if (sales.isEmpty()) {
                MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.sale_return_choose_invoice)
                    .setMessage(R.string.sale_return_no_eligible_sales).setPositiveButton(R.string.close, null)
                    .setNeutralButton(R.string.sale_return_local_history) { _, _ -> showLocalCreditNoteHistory(companyId) }
                    .show()
                return@launch
            }
            val labels = sales.map { "${displayName(it.documentNumber)} Â· ${it.businessDate} Â· ${IndianNumberPolicy.currencyFromPaise(it.totalPaise)}" }
            MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.sale_return_choose_invoice)
                .setItems(labels.toTypedArray()) { _, index ->
                    val sale = sales.getOrNull(index) ?: return@setItems
                    showLocalSaleReturnLines(companyId, userId, sessionId, sale, notes.filter { it.originalSaleClientRef == sale.clientRef })
                }.setNegativeButton(R.string.close, null)
                .setNeutralButton(R.string.sale_return_local_history) { _, _ -> showLocalCreditNoteHistory(companyId) }
                .show()
        }
    }

    private fun showLocalSaleReturnLines(
        companyId: String,
        userId: Int,
        sessionId: String?,
        sale: com.example.pos.data.LocalSaleDocumentEntity,
        priorNotes: List<com.example.pos.data.LocalCreditNoteEntity>,
    ) {
        val calc = runCatching { org.json.JSONObject(sale.calculationJson).getJSONArray("lines") }.getOrNull()
        val sourceItems = runCatching { org.json.JSONObject(sale.sourceJson).getJSONArray("items") }.getOrNull()
        if (calc == null) {
            MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.sale_return_title)
                .setMessage(R.string.sale_return_invoice_unavailable).setPositiveButton(R.string.close, null).show()
            return
        }
        val already = mutableMapOf<Int, Long>()
        priorNotes.forEach { note ->
            runCatching { org.json.JSONObject(note.calculationJson).getJSONArray("lines") }.getOrNull()?.let { lines ->
                for (i in 0 until lines.length()) {
                    val line = lines.getJSONObject(i)
                    val index = line.getInt("sale_line_number")
                    already[index] = (already[index] ?: 0L) + line.getLong("quantity_milli")
                }
            }
        }
        val returnable = (0 until calc.length()).mapNotNull { index ->
            val line = calc.getJSONObject(index)
            val total = line.optLong("quantity_milli", 0L)
            val remaining = total - (already[index] ?: 0L)
            if (remaining <= 0L) null else {
                val productId = line.optString("product_id")
                val item = sourceItems?.optJSONObject(index)
                LocalReturnLine(index, productId, item?.optString("name").orEmpty(), item?.optString("unit").orEmpty(), remaining)
            }
        }
        if (returnable.isEmpty()) {
            MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.sale_return_title)
                .setMessage(R.string.sale_return_no_eligible_sales).setPositiveButton(R.string.close, null).show()
            return
        }
        val form = financeForm()
        val selections = returnable.map { line ->
            val check = CheckBox(requireContext()).apply {
                val itemName = line.name.takeIf(String::isNotBlank) ?: line.productId
                text = "${displayName(itemName)} Â· ${getString(R.string.sale_return_remaining)} ${formatMilli(line.remainingMilli)} ${line.unit}"
            }
            val input = financeInput(form, getString(R.string.sale_return_quantity), InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
                .apply { isEnabled = false }
            check.setOnCheckedChangeListener { _, checked -> input.isEnabled = checked }
            form.addView(check)
            Triple(line, check, input)
        }
        val taxAdjusted = CheckBox(requireContext()).apply {
            text = "Reduce output GST (requires recipient evidence)"
        }
        form.addView(taxAdjusted)
        val error = financeError(form)
        val dialog = MaterialAlertDialogBuilder(requireContext()).setTitle("${getString(R.string.sale_return_title)} Â· ${displayName(sale.documentNumber)}")
            .setView(androidx.core.widget.NestedScrollView(requireContext()).apply { addView(form) })
            .setNegativeButton(R.string.close, null).setPositiveButton(R.string.order_choose_item, null).create()
        dialog.setOnShowListener {
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val picked = selections.filter { it.second.isChecked }.mapNotNull { (line, _, input) ->
                    val milli = runCatching { com.example.pos.stock.StockQuantityPolicy.parseMilli(input.text?.toString().orEmpty()) }.getOrNull()
                    if (milli == null || milli <= 0L || milli > line.remainingMilli) null else LocalCreditNoteLineRequest(line.index, milli)
                }
                if (picked.isEmpty() || picked.size != selections.count { it.second.isChecked }) { error.text = getString(R.string.sale_return_select_line); return@setOnClickListener }
                if (taxAdjusted.isChecked) {
                    val sellerRegistration = runCatching { org.json.JSONObject(sale.calculationJson).optString("registration") }.getOrNull()
                    if (sellerRegistration != "regular" || picked.any { line ->
                        val original = calc.getJSONObject(line.saleLineNumber)
                        original.optString("kind") != "good" ||
                            original.optLong("cgst_paise") + original.optLong("sgst_paise") + original.optLong("igst_paise") <= 0L
                    }) {
                        error.text = "GST adjustment requires taxable goods lines from a regular-taxpayer invoice."
                        return@setOnClickListener
                    }
                    if (picked.any { line -> priorNotes.any { note ->
                        !note.taxAdjusted && runCatching {
                            val prior = org.json.JSONObject(note.calculationJson).getJSONArray("lines")
                            (0 until prior.length()).any { prior.getJSONObject(it).getInt("sale_line_number") == line.saleLineNumber }
                        }.getOrDefault(true)
                    } }) {
                        error.text = "A prior commercial-only return of this line prevents offline GST adjustment."
                        return@setOnClickListener
                    }
                }
                dialog.dismiss()
                MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.sale_return_refund_mode)
                    .setItems(arrayOf(
                        getString(R.string.purchase_mode_cash),
                        getString(R.string.purchase_mode_bank),
                        getString(R.string.purchase_mode_card),
                        getString(R.string.purchase_mode_upi),
                        getString(R.string.pos_cheque_dialog_title),
                        getString(R.string.sale_return_party_credit),
                    )) { _, modeIndex ->
                        val mode = when (modeIndex) {
                            0 -> "cash"
                            1 -> "bank"
                            2 -> "card"
                            3 -> "upi"
                            4 -> "cheque"
                            else -> "credit"
                        }
                        if (mode == "cheque") showLocalCreditNoteCheque(
                            companyId, userId, sessionId, sale, picked, taxAdjusted.isChecked,
                        ) else if (taxAdjusted.isChecked) showLocalCreditNoteTaxEvidence(
                            companyId, userId, sessionId, sale, picked, mode,
                        ) else confirmLocalCreditNote(companyId, userId, sessionId, sale, picked, mode)
                    }.setNegativeButton(R.string.close, null).show()
            }
        }
        dialog.show()
    }

    private fun showLocalCreditNoteTaxEvidence(
        companyId: String,
        userId: Int,
        sessionId: String?,
        sale: com.example.pos.data.LocalSaleDocumentEntity,
        lines: List<LocalCreditNoteLineRequest>,
        mode: String,
        cheque: com.example.pos.party.PartyTransactionPolicy.ChequeDetails? = null,
    ) {
        val source = runCatching { org.json.JSONObject(sale.sourceJson) }.getOrNull()
        val recipientKnown = source?.optBoolean("recipient_known", false) == true
        val recipientGstin = source?.optString("recipient_gstin")?.takeIf { it.isNotBlank() && it != "null" }
            ?.uppercase()
        val recipient = when {
            !recipientKnown -> null
            recipientGstin == null -> LocalCreditNotePolicy.RecipientType.UNREGISTERED
            recipientGstin.matches(Regex("[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]")) ->
                LocalCreditNotePolicy.RecipientType.REGISTERED
            else -> null
        }
        if (recipient == null) {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.sale_return_title)
                .setMessage("The original sale has no trustworthy recipient registration snapshot. Record a commercial-only return or refresh the sale history.")
                .setPositiveButton(R.string.close, null)
                .show()
            return
        }
        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val deadline = withContext(Dispatchers.IO) {
                val settings = org.json.JSONObject(PosDb.get(appContext).dao()
                    .localShopSnapshot(companyId)?.settingsJson ?: "{}")
                val cutoff = settings.optString("credit_note_cutoff_mmdd")
                    .takeIf { it.matches(Regex("[0-9]{2}-[0-9]{2}")) }
                val fyStart = settings.optString("financial_year_start", "04-01")
                    .takeIf { it.matches(Regex("[0-9]{2}-[0-9]{2}")) }
                val saleDate = java.time.LocalDate.parse(sale.businessDate)
                val statutory = if (cutoff != null && fyStart != null) {
                    val fyEnd = saleDate.year + if (saleDate.toString().substring(5) >= fyStart) 1 else 0
                    runCatching { java.time.LocalDate.parse("$fyEnd-$cutoff") }.getOrNull()
                } else null
                val filed = settings.optString("gstr9_filed_${LocalInvoiceNumberPolicy.financialYear(saleDate, fyStart ?: "04-01")}")
                    .takeIf(String::isNotBlank)?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }
                statutory to filed
            }
            if (!isAdded || companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId) return@launch
            val configuredDeadline = listOfNotNull(deadline.first, deadline.second).minOrNull()
            if (configuredDeadline == null || deadline.second == null) {
                MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.sale_return_title)
                    .setMessage("A trusted annual-return filing record is unavailable offline; GST adjustment is held.")
                    .setPositiveButton(R.string.close, null).show()
            } else {
                showLocalCreditNoteEvidenceChoice(
                    companyId, userId, sessionId, sale, lines, mode, cheque, recipient,
                    recipientGstin, configuredDeadline,
                )
            }
        }
    }

    private fun showLocalCreditNoteEvidenceChoice(
        companyId: String,
        userId: Int,
        sessionId: String?,
        sale: com.example.pos.data.LocalSaleDocumentEntity,
        lines: List<LocalCreditNoteLineRequest>,
        mode: String,
        cheque: com.example.pos.party.PartyTransactionPolicy.ChequeDetails?,
        recipient: LocalCreditNotePolicy.RecipientType,
        recipientGstin: String?,
        configuredDeadline: java.time.LocalDate,
    ) {
        val choices = if (recipient == LocalCreditNotePolicy.RecipientType.REGISTERED) {
            listOf("Recipient reversed ITC", "Recipient did not avail ITC", "IMS pending / unknown (commercial only)")
        } else listOf("Tax incidence was not passed on", "Evidence unavailable (commercial only)")
        MaterialAlertDialogBuilder(requireContext()).setTitle("Recipient tax evidence")
            .setItems(choices.toTypedArray()) { _, selected ->
                val evidence = when {
                    recipient == LocalCreditNotePolicy.RecipientType.REGISTERED && selected == 0 -> LocalCreditNotePolicy.TaxEvidence.ITC_REVERSED
                    recipient == LocalCreditNotePolicy.RecipientType.REGISTERED && selected == 1 -> LocalCreditNotePolicy.TaxEvidence.ITC_NOT_AVAILED
                    recipient == LocalCreditNotePolicy.RecipientType.UNREGISTERED && selected == 0 -> LocalCreditNotePolicy.TaxEvidence.INCIDENCE_NOT_PASSED
                    recipient == LocalCreditNotePolicy.RecipientType.REGISTERED -> LocalCreditNotePolicy.TaxEvidence.IMS_PENDING
                    else -> LocalCreditNotePolicy.TaxEvidence.UNKNOWN
                }
                if (evidence == LocalCreditNotePolicy.TaxEvidence.IMS_PENDING || evidence == LocalCreditNotePolicy.TaxEvidence.UNKNOWN) {
                    val pending = LocalCreditNotePolicy.TaxDecisionInput(
                        LocalCreditNotePolicy.TaxReason.GOODS_RETURN,
                        java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kolkata")),
                        localCreditNoteStatutoryDeadline(sale), recipient, evidence, "",
                    )
                    confirmLocalCreditNote(companyId, userId, sessionId, sale, lines, mode, cheque, pending)
                    return@setItems
                }
                val form = financeForm()
                form.addView(TextView(requireContext()).apply {
                    text = if (recipient == LocalCreditNotePolicy.RecipientType.REGISTERED) {
                        "Enter the recipient's written confirmation, accepted IMS record, or GSTR-2B/3B evidence reference."
                    } else "Enter the refund voucher or refund proof reference; confirm the tax was not recovered elsewhere."
                })
                val reference = financeInput(form, "Evidence reference", InputType.TYPE_CLASS_TEXT)
                val incidenceDeclaration = if (recipient == LocalCreditNotePolicy.RecipientType.UNREGISTERED) {
                    CheckBox(requireContext()).apply {
                        text = "I confirm tax incidence was not passed on and tax was not recovered from another person."
                        form.addView(this)
                    }
                } else null
                val error = financeError(form)
                MaterialAlertDialogBuilder(requireContext()).setTitle("Recipient tax evidence")
                    .setView(form).setNegativeButton(R.string.close, null).setPositiveButton(R.string.order_save, null)
                    .create().also { dialog ->
                        dialog.setOnShowListener {
                            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                                val ref = reference.text?.toString()?.trim().orEmpty()
                                if (ref.isBlank() || ref.length > 200 || ref.any { it.isISOControl() }) {
                                    error.text = "Enter a valid evidence reference."
                                    return@setOnClickListener
                                }
                                if (incidenceDeclaration != null && !incidenceDeclaration.isChecked) {
                                    error.text = "Confirm the tax incidence was not passed on."
                                    return@setOnClickListener
                                }
                                val noteDate = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kolkata"))
                                val decision = LocalCreditNotePolicy.TaxDecisionInput(
                                    LocalCreditNotePolicy.TaxReason.GOODS_RETURN, noteDate,
                                    configuredDeadline, recipient, evidence, ref,
                                    annualReturnNotFiled = false,
                                )
                                dialog.dismiss()
                                confirmLocalCreditNote(companyId, userId, sessionId, sale, lines, mode, cheque, decision, recipientGstin)
                            }
                        }
                        dialog.show()
                    }
            }.setNegativeButton(R.string.close, null).show()
    }

    private fun showLocalCreditNoteCheque(
        companyId: String,
        userId: Int,
        sessionId: String?,
        sale: com.example.pos.data.LocalSaleDocumentEntity,
        lines: List<LocalCreditNoteLineRequest>,
        taxAdjusted: Boolean = false,
    ) {
        val form = financeForm()
        val number = financeInput(form, getString(R.string.pos_cheque_number), InputType.TYPE_CLASS_NUMBER).apply {
            filters = arrayOf(InputFilter.LengthFilter(20))
        }
        val date = financeInput(form, getString(R.string.pos_cheque_date), InputType.TYPE_CLASS_TEXT)
            .apply { setText(java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kolkata")).toString()) }
        val bank = financeInput(form, getString(R.string.pos_cheque_bank), InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS)
        val error = financeError(form)
        MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.sale_return_title)
            .setView(form).setNegativeButton(R.string.close, null)
            .setPositiveButton(R.string.order_save, null).create().also { dialog ->
                dialog.setOnShowListener {
                    dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                        val cheque = com.example.pos.party.PartyTransactionPolicy.chequeDetails(
                            number.text?.toString().orEmpty(), date.text?.toString().orEmpty(), bank.text?.toString().orEmpty(),
                        )
                        if (cheque == null) {
                            when {
                                !number.text?.toString().orEmpty().matches(Regex("^[0-9]{1,20}$")) -> {
                                    number.error = getString(R.string.pos_cheque_error_number)
                                }
                                runCatching { java.time.LocalDate.parse(date.text?.toString().orEmpty().trim()) }.isFailure -> {
                                    date.error = getString(R.string.pos_cheque_error_date)
                                }
                                else -> bank.error = getString(R.string.pos_cheque_error_bank)
                            }
                            return@setOnClickListener
                        }
                        dialog.dismiss()
                        if (taxAdjusted) showLocalCreditNoteTaxEvidence(companyId, userId, sessionId, sale, lines, "cheque", cheque)
                        else confirmLocalCreditNote(companyId, userId, sessionId, sale, lines, "cheque", cheque)
                    }
                }
                dialog.show()
            }
    }

    private data class LocalCreditNoteAttempt(
        val clientRef: String,
        val businessDate: String,
        val postedAtMillis: Long,
    )

    private fun confirmLocalCreditNote(
        companyId: String,
        userId: Int,
        sessionId: String?,
        sale: com.example.pos.data.LocalSaleDocumentEntity,
        lines: List<LocalCreditNoteLineRequest>,
        mode: String,
        cheque: com.example.pos.party.PartyTransactionPolicy.ChequeDetails? = null,
        taxDecision: LocalCreditNotePolicy.TaxDecisionInput? = null,
        recipientGstin: String? = null,
    ) {
        MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.sale_return_title)
            .setMessage(getString(R.string.sale_return_confirm, sale.documentNumber)).setNegativeButton(R.string.close, null)
            .setPositiveButton(R.string.order_save) { _, _ ->
                val attempt = LocalCreditNoteAttempt(
                    localCreditNoteAttemptRef(sale, lines, mode, cheque, taxDecision, recipientGstin),
                    java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kolkata")).toString(),
                    System.currentTimeMillis(),
                )
                postLocalCreditNote(companyId, userId, sessionId, sale, lines, mode, cheque, taxDecision, recipientGstin, attempt)
            }.show()
    }

    private fun postLocalCreditNote(
        companyId: String,
        userId: Int,
        sessionId: String?,
        sale: com.example.pos.data.LocalSaleDocumentEntity,
        lines: List<LocalCreditNoteLineRequest>,
        mode: String,
        cheque: com.example.pos.party.PartyTransactionPolicy.ChequeDetails?,
        taxDecision: LocalCreditNotePolicy.TaxDecisionInput?,
        recipientGstin: String?,
        attempt: LocalCreditNoteAttempt,
    ) {
        val context = requireContext().applicationContext
        val counterUnavailable = getString(R.string.sale_return_counter_unavailable)
        viewLifecycleOwner.lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    if (!PosApi.signedIn || !PosApi.isAdmin || PosApi.currentCompanyId != companyId ||
                        PosApi.currentSessionUserId != userId ||
                        !OfflineDeviceKeyStore(context).isApprovedPrimaryWriter(companyId, userId)
                    ) throw SecurityException("This device is no longer the approved primary writer")
                    val db = PosDb.get(context)
                    val settings = org.json.JSONObject(db.dao().localShopSnapshot(companyId)?.settingsJson ?: "{}")
                    val start = settings.optString("financial_year_start").takeIf(String::isNotBlank)
                        ?: throw IllegalStateException(counterUnavailable)
                    val series = settings.optString("credit_note_series").takeIf(String::isNotBlank)
                        ?: throw IllegalStateException(counterUnavailable)
                    val date = java.time.LocalDate.parse(attempt.businessDate)
                    val fy = LocalInvoiceNumberPolicy.financialYear(date, start)
                    val counter = db.dao().localVoucherCounters(companyId).singleOrNull { it.financialYear == fy && it.series == series }
                        ?: throw IllegalStateException(counterUnavailable)
                    LocalCreditNotePostingRepository(db).post(LocalCreditNotePostingDraft(
                        scope = companyId, clientRef = attempt.clientRef, originalSaleClientRef = sale.clientRef,
                        businessDate = date.toString(), financialYear = fy, series = counter.series,
                        postedAtMillis = attempt.postedAtMillis, actorUserId = userId, refundMode = mode,
                        narration = "Sale return ${sale.documentNumber}", lines = lines, financialYearStart = start, cheque = cheque,
                        taxAdjusted = taxDecision?.let(LocalCreditNotePolicy::allowsTaxAdjustment) == true,
                        taxDecision = taxDecision, recipientGstin = recipientGstin,
                    ))
                }
            }
            if (!isAdded || companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId) return@launch
            result.fold(
                { posted -> MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.sale_return_title)
                    .setMessage(getString(R.string.sale_return_local_recorded, posted.documentNumber) +
                        if (taxDecision?.let(LocalCreditNotePolicy::allowsTaxAdjustment) == true) {
                            "\nOutput GST adjusted using recorded recipient evidence."
                        } else "\nCommercial-only; output GST unchanged.")
                    .setPositiveButton(R.string.close, null)
                    .setNeutralButton(R.string.sale_return_local_history) { _, _ -> showLocalCreditNoteHistory(companyId) }
                    .show() },
                { error -> MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.sale_return_failed)
                    .setMessage((error.message ?: getString(R.string.sale_return_failed)) +
                        "\n" + getString(R.string.sale_return_retry_same_reference))
                    .setNegativeButton(R.string.close, null)
                    .setNeutralButton(R.string.company_users_retry) { _, _ ->
                        postLocalCreditNote(companyId, userId, sessionId, sale, lines, mode, cheque, taxDecision, recipientGstin, attempt)
                    }.show() },
            )
        }
    }

    private fun localCreditNoteAttemptRef(
        sale: com.example.pos.data.LocalSaleDocumentEntity,
        lines: List<LocalCreditNoteLineRequest>,
        mode: String,
        cheque: com.example.pos.party.PartyTransactionPolicy.ChequeDetails?,
        taxDecision: LocalCreditNotePolicy.TaxDecisionInput?,
        recipientGstin: String?,
    ): String {
        val fingerprint = buildString {
            append(sale.clientRef).append('|').append(mode).append('|').append(recipientGstin.orEmpty())
            append('|').append(taxDecision?.toString().orEmpty())
            append('|').append(cheque?.toString().orEmpty())
            lines.sortedBy(LocalCreditNoteLineRequest::saleLineNumber).forEach {
                append('|').append(it.saleLineNumber).append(':').append(it.quantityMilli)
            }
        }
        return java.util.UUID.nameUUIDFromBytes(fingerprint.toByteArray(Charsets.UTF_8)).toString()
    }

    private fun showLocalCreditNoteHistory(companyId: String) {
        viewLifecycleOwner.lifecycleScope.launch {
            val notes = withContext(Dispatchers.IO) { PosDb.get(requireContext().applicationContext).dao().localCreditNotes(companyId, "0000-01-01", "9999-12-31") }
            if (!isAdded || companyId != PosApi.currentCompanyId) return@launch
            if (notes.isEmpty()) {
                MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.sale_return_local_history)
                    .setMessage(R.string.sale_return_local_history_empty).setPositiveButton(R.string.close, null).show()
                return@launch
            }
            val labels = notes.asReversed().map {
                "${it.documentNumber} Â· ${it.businessDate} Â· ${IndianNumberPolicy.currencyFromPaise(it.totalPaise)} Â· ${if (it.taxAdjusted) "GST adjusted" else "Commercial only"}"
            }
            MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.sale_return_local_history)
                .setItems(labels.toTypedArray(), null).setPositiveButton(R.string.close, null).show()
        }
    }

    private fun formatMilli(value: Long): String = java.math.BigDecimal.valueOf(value, 3).stripTrailingZeros().toPlainString()

    private fun localCreditNoteStatutoryDeadline(sale: com.example.pos.data.LocalSaleDocumentEntity): java.time.LocalDate {
        val saleDate = java.time.LocalDate.parse(sale.businessDate)
        val deadlineYear = if (saleDate.monthValue >= 4) saleDate.year + 1 else saleDate.year
        return java.time.LocalDate.of(deadlineYear, 11, 30)
    }

    private fun openSaleReturnLines(saleRef: String, companyId: String?, sessionId: String?) {
        viewLifecycleOwner.lifecycleScope.launch {
            val sale = withContext(Dispatchers.IO) { PosApi.fetchSaleForReturn(saleRef) }
            if (!isAdded || companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId) return@launch
            if (sale == null) {
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.sale_return_title)
                    .setMessage(R.string.sale_return_invoice_unavailable)
                    .setNegativeButton(R.string.close, null)
                    .setPositiveButton(R.string.company_users_retry) { _, _ -> openSaleReturnLines(saleRef, companyId, sessionId) }
                    .show()
                return@launch
            }
            val returnable = sale.lines.filter { line ->
                runCatching { java.math.BigDecimal(line.quantityReturnable).signum() > 0 }.getOrDefault(false)
            }
            if (returnable.isEmpty()) {
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.sale_return_title)
                    .setMessage(R.string.sale_return_no_eligible_sales)
                    .setPositiveButton(R.string.close, null)
                    .show()
                return@launch
            }
            val form = financeForm()
            form.addView(TextView(requireContext()).apply {
                text = getString(R.string.sale_return_tax_notice)
                setTextAppearance(R.style.TextAppearance_Hisab_Label)
                setPadding(dp(12), dp(4), dp(12), dp(12))
            })
            val selections = returnable.map { line ->
                val check = android.widget.CheckBox(requireContext()).apply {
                    text = "${displayName(line.name)} Â· ${getString(R.string.sale_return_quantity)} ${line.quantityReturnable} ${line.unit}"
                }
                val quantity = financeInput(
                    form,
                    getString(R.string.sale_return_quantity),
                    InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL,
                ).apply {
                    setText(line.quantityReturnable)
                    isEnabled = false
                }
                check.setOnCheckedChangeListener { _, checked -> quantity.isEnabled = checked }
                form.addView(check)
                form.addView(quantity)
                Triple(line, check, quantity)
            }
            val error = financeError(form)
            val invoiceLabel = sale.invoiceNo ?: VoucherReferenceDisplayPolicy.reference(sale.clientRef).orEmpty()
            val dialog = MaterialAlertDialogBuilder(requireContext())
                .setTitle("${getString(R.string.sale_return_title)} Â· ${displayName(invoiceLabel)}")
                .setView(androidx.core.widget.NestedScrollView(requireContext()).apply { addView(form) })
                .setNegativeButton(R.string.close, null)
                .setPositiveButton(R.string.order_choose_item, null)
                .create()
            dialog.setOnShowListener {
                dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                    val selected = selections.filter { it.second.isChecked }.mapNotNull { (line, _, input) ->
                        val requested = runCatching { java.math.BigDecimal(input.text?.toString().orEmpty().trim()) }.getOrNull()
                        val maximum = runCatching { java.math.BigDecimal(line.quantityReturnable) }.getOrNull()
                        if (requested == null || maximum == null || requested.signum() <= 0 || requested > maximum ||
                            requested.scale().coerceAtLeast(0) > 3
                        ) null else line.saleLineId to requested.stripTrailingZeros().toPlainString()
                    }
                    if (selected.isEmpty() || selected.size != selections.count { it.second.isChecked }) {
                        error.text = getString(R.string.sale_return_select_line)
                        return@setOnClickListener
                    }
                    dialog.dismiss()
                    chooseSaleReturnMode(sale, selected, companyId, sessionId)
                }
            }
            dialog.show()
        }
    }

    private fun chooseSaleReturnMode(
        sale: PosApi.SaleForReturn,
        lines: List<Pair<Int, String>>,
        companyId: String?,
        sessionId: String?,
    ) {
        val modes = listOf("cash", "credit")
        val labels = arrayOf(getString(R.string.purchase_mode_cash), getString(R.string.sale_return_party_credit))
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.sale_return_refund_mode)
            .setItems(labels) { _, index ->
                val mode = modes.getOrNull(index) ?: return@setItems
                val ref = java.util.UUID.randomUUID().toString()
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.sale_return_title)
                    .setMessage(getString(
                        R.string.sale_return_confirm,
                        sale.invoiceNo ?: VoucherReferenceDisplayPolicy.reference(sale.clientRef).orEmpty(),
                    ))
                    .setNegativeButton(R.string.close, null)
                    .setPositiveButton(R.string.order_save) { _, _ ->
                        chooseSaleReturnTaxTreatment(sale, ref, lines, mode, companyId, sessionId)
                    }
                    .show()
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun chooseSaleReturnTaxTreatment(
        sale: PosApi.SaleForReturn,
        clientRef: String,
        lines: List<Pair<Int, String>>,
        mode: String,
        companyId: String?,
        sessionId: String?,
    ) {
        val options = arrayOf(
            getString(R.string.sale_return_tax_commercial),
            getString(R.string.sale_return_tax_adjust),
        )
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.sale_return_tax_treatment_title)
            .setMessage(R.string.sale_return_tax_treatment_prompt)
            .setItems(options) { _, index ->
                if (index == 0) {
                    submitSaleReturn(sale.clientRef, clientRef, lines, mode, companyId, sessionId)
                } else {
                    showSaleReturnTaxEvidence(sale, clientRef, lines, mode, companyId, sessionId)
                }
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun showSaleReturnTaxEvidence(
        sale: PosApi.SaleForReturn,
        clientRef: String,
        lines: List<Pair<Int, String>>,
        mode: String,
        companyId: String?,
        sessionId: String?,
    ) {
        val form = financeForm()
        form.addView(TextView(requireContext()).apply {
            text = getString(R.string.sale_return_tax_evidence_notice)
            setTextAppearance(R.style.TextAppearance_Hisab_Label)
            setPadding(dp(12), dp(4), dp(12), dp(12))
        })
        val incidence = android.widget.CheckBox(requireContext()).apply {
            text = getString(R.string.sale_return_tax_incidence)
        }
        form.addView(incidence)

        val registeredBuyer = !sale.customerGstin.isNullOrBlank()
        val recipientStatusGroup = android.widget.RadioGroup(requireContext()).apply {
            orientation = android.widget.RadioGroup.VERTICAL
        }
        var recipientItcStatus = "not_applicable"
        if (registeredBuyer) {
            form.addView(TextView(requireContext()).apply {
                text = getString(R.string.sale_return_tax_itc_title)
                setTextAppearance(R.style.TextAppearance_Hisab_Label)
                setPadding(dp(12), dp(12), dp(12), dp(4))
            })
            listOf(
                "not_claimed" to R.string.sale_return_tax_itc_not_claimed,
                "reversed" to R.string.sale_return_tax_itc_reversed,
            ).forEach { (status, label) ->
                val option = android.widget.RadioButton(requireContext()).apply {
                    id = View.generateViewId()
                    text = getString(label)
                    tag = status
                }
                recipientStatusGroup.addView(option)
            }
            recipientStatusGroup.setOnCheckedChangeListener { group, checkedId ->
                recipientItcStatus = group.findViewById<android.widget.RadioButton>(checkedId)
                    ?.tag as? String ?: "unknown"
            }
            form.addView(recipientStatusGroup)
        }

        val annualNotFiled = android.widget.CheckBox(requireContext()).apply {
            text = getString(R.string.sale_return_tax_annual_not_filed)
        }
        form.addView(annualNotFiled)
        val annualFiledDate = financeInput(
            form,
            getString(R.string.sale_return_tax_annual_filed_date),
            InputType.TYPE_CLASS_DATETIME or InputType.TYPE_DATETIME_VARIATION_DATE,
        )
        val error = financeError(form)
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.sale_return_tax_treatment_title)
            .setView(androidx.core.widget.NestedScrollView(requireContext()).apply { addView(form) })
            .setNegativeButton(R.string.close, null)
            .setPositiveButton(R.string.order_save, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val filedDateText = annualFiledDate.text?.toString()?.trim().orEmpty()
                val filedDate = filedDateText.takeIf { it.isNotEmpty() }
                val hasFilingState = annualNotFiled.isChecked.xor(filedDate != null)
                val recipientSelected = !registeredBuyer || recipientStatusGroup.checkedRadioButtonId != -1
                val dateValid = filedDate == null || Regex("^\\d{4}-\\d{2}-\\d{2}$").matches(filedDate)
                if (!incidence.isChecked || !recipientSelected || !hasFilingState || !dateValid) {
                    error.text = getString(R.string.sale_return_tax_evidence_required)
                    return@setOnClickListener
                }
                dialog.dismiss()
                submitSaleReturn(
                    sale.clientRef, clientRef, lines, mode, companyId, sessionId,
                    PosApi.SaleReturnTaxEvidence(
                        adjustTax = true,
                        taxIncidenceNotPassed = true,
                        recipientItcStatus = recipientItcStatus,
                        annualReturnNotFiled = annualNotFiled.isChecked,
                        annualReturnFiledOn = filedDate,
                    ),
                )
            }
        }
        dialog.show()
    }

    private fun submitSaleReturn(
        saleRef: String,
        clientRef: String,
        lines: List<Pair<Int, String>>,
        mode: String,
        companyId: String?,
        sessionId: String?,
        taxEvidence: PosApi.SaleReturnTaxEvidence = PosApi.SaleReturnTaxEvidence(),
    ) {
        val loading = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.sale_return_title)
            .setMessage(R.string.report_loading_body)
            .setCancelable(false)
            .create()
        loading.show()
        viewLifecycleOwner.lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                PosApi.recordSaleReturn(saleRef, clientRef, lines, mode, taxEvidence)
            }
            if (!isAdded) return@launch
            loading.dismiss()
            if (companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId) return@launch
            when (result) {
                PosApi.WriteResult.Ok -> MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.sale_return_title)
                    .setMessage(R.string.sale_return_recorded)
                    .setPositiveButton(R.string.close, null)
                    .show()
                PosApi.WriteResult.NotSignedIn -> Toast.makeText(requireContext(), R.string.login_signed_out, Toast.LENGTH_LONG).show()
                PosApi.WriteResult.NetworkError -> MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.sale_return_title)
                    .setMessage(getString(R.string.order_save_failed) + "\n\n" + getString(R.string.sale_return_retry_same_reference))
                    .setNegativeButton(R.string.close, null)
                    .setPositiveButton(R.string.company_users_retry) { _, _ ->
                        submitSaleReturn(saleRef, clientRef, lines, mode, companyId, sessionId, taxEvidence)
                    }
                    .show()
                is PosApi.WriteResult.Rejected -> MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.sale_return_failed)
                    .setMessage(result.message)
                    .setPositiveButton(R.string.close, null)
                    .setNeutralButton(R.string.company_users_retry) { _, _ ->
                        openSaleReturnLines(saleRef, companyId, sessionId)
                    }
                    .show()
            }
        }
    }

    private fun isSaleDocumentType(type: String): Boolean =
        type == "sale" || type == "estimate" || type == "proforma_invoice"

    private fun orderDocumentTitle(type: String): Int = when (type) {
        "estimate" -> R.string.home_add_transaction_estimate
        "proforma_invoice" -> R.string.home_add_transaction_proforma
        "purchase" -> R.string.order_purchase
        else -> R.string.order_sale
    }

    private fun orderDraftTitle(draft: OrderDraft): Int = when (draft.documentKind) {
        "estimate" -> R.string.home_add_transaction_estimate
        "proforma_invoice" -> R.string.home_add_transaction_proforma
        else -> if (draft.orderType == "purchase") R.string.order_purchase else R.string.order_sale
    }

    private fun showPurchaseInvoice() {
        if (!PosApi.signedIn || !PosApi.isAdmin) return
        val companyId = PosApi.currentCompanyId
        val sessionId = PosApi.customerLookupSessionId
        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val pendingInvoices = companyId?.let { scope ->
                withContext(Dispatchers.IO) {
                    LocalPurchaseInvoicePostingRepository(PosDb.get(appContext)).pendingDrafts(scope)
                }
            }.orEmpty()
            if (!isAdded || companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId) return@launch
            if (pendingInvoices.isNotEmpty()) {
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.purchase_pending_mirror_title)
                    .setMessage(R.string.purchase_pending_mirror_body)
                    .setItems(pendingInvoices.map { draft ->
                        "${draft.supplierName} Â· ${draft.supplierInvoiceNo ?: draft.businessDate}"
                    }.toTypedArray()) { _, index ->
                        val draft = pendingInvoices.getOrNull(index) ?: return@setItems
                        if (draft.actorUserId != PosApi.currentSessionUserId) {
                            Toast.makeText(requireContext(), R.string.purchase_pending_mirror_actor_required, Toast.LENGTH_LONG).show()
                            return@setItems
                        }
                        val supplier = PosApi.Party(
                            id = draft.supplierId,
                            code = "SUP-${draft.supplierId}",
                            name = draft.supplierName,
                            partyType = "supplier",
                            gstin = draft.supplierGstin,
                            phone = null,
                            stateCode = draft.supplierState,
                        )
                        val lines = runCatching {
                            draft.lines.map { line ->
                                require(line.quantityMilli % 1_000L == 0L)
                                PurchaseInvoiceLineDraft(
                                    productId = line.productId,
                                    itemName = line.productId,
                                    quantity = Math.toIntExact(line.quantityMilli / 1_000L),
                                    taxablePaise = line.taxablePaise,
                                    grnLineId = line.remoteGrnLineId,
                                    grnClientRef = line.grnClientRef,
                                    grnLineNumber = line.grnLineNumber,
                                    invoicePriceApprovalReason = line.invoicePriceApprovalReason,
                                )
                            }
                        }.getOrNull()
                        if (lines == null) {
                            Toast.makeText(requireContext(), R.string.purchase_pending_mirror_invalid, Toast.LENGTH_LONG).show()
                        } else {
                            savePurchaseInvoice(
                                supplier,
                                invoiceNo = draft.supplierInvoiceNo,
                                date = draft.businessDate,
                                supplierState = draft.supplierState,
                                mode = draft.paymentMode,
                                lines = lines,
                                clientRef = draft.clientRef,
                                companyId = companyId,
                                sessionId = sessionId,
                            )
                        }
                    }
                    .setNegativeButton(R.string.close, null)
                    .show()
                return@launch
            }
            val catalogue = withContext(Dispatchers.IO) {
                OrderCatalogLoadPolicy.load {
                    val parties = PosApi.fetchParties(activeOnly = true) ?: return@load null
                    val products = PosApi.fetchProducts().filter { it.kind == "good" }
                    parties to products
                }
            }
            if (!isAdded || companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId) return@launch
            if (catalogue == null) {
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.home_add_transaction_purchase)
                    .setMessage(R.string.order_load_failed)
                    .setPositiveButton(R.string.company_users_retry) { _, _ -> showPurchaseInvoice() }
                    .setNegativeButton(R.string.close, null)
                    .show()
                return@launch
            }
            val (parties, products) = catalogue
            val suppliers = parties.filter { it.partyType == "supplier" }
            if (suppliers.isEmpty() || products.isEmpty()) {
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.home_add_transaction_purchase)
                    .setMessage(if (suppliers.isEmpty()) R.string.order_no_parties else R.string.order_no_items)
                    .setPositiveButton(R.string.close, null)
                    .show()
                return@launch
            }
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.order_party)
                .setItems(suppliers.map { masterRecordName(it.name) }.toTypedArray()) { _, index ->
                    if (companyId == PosApi.currentCompanyId && sessionId == PosApi.customerLookupSessionId) {
                        suppliers.getOrNull(index)?.let { supplier ->
                            showPurchaseInvoiceHeader(supplier, products, companyId, sessionId)
                        }
                    }
                }
                .setNegativeButton(R.string.close, null)
                .show()
        }
    }

    private fun showPurchaseInvoiceHeader(
        supplier: PosApi.Party,
        products: List<com.example.pos.data.ProductEntity>,
        companyId: String?,
        sessionId: String?,
    ) {
        if (!purchaseScopeIsCurrent(companyId, sessionId)) return
        val form = financeForm()
        val invoiceNo = financeInput(form, getString(R.string.purchase_supplier_invoice), InputType.TYPE_CLASS_TEXT)
        val date = financeInput(
            form, getString(R.string.order_date), InputType.TYPE_CLASS_DATETIME or InputType.TYPE_DATETIME_VARIATION_DATE,
        ).apply { setText(currentIsoDate()) }
        form.addView(TextView(requireContext()).apply {
            text = getString(R.string.purchase_supplier_state_hint)
            setTextAppearance(R.style.TextAppearance_Hisab_Label)
            setPadding(dp(12), dp(4), dp(12), dp(4))
        })
        val states = listOf(getString(R.string.purchase_choose_supplier_state)) +
            gstStateOptions.map { "${it.first} Â· ${it.second}" }
        val state = Spinner(requireContext()).apply {
            adapter = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_item, states).also {
                it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            }
            val supplierStateIndex = gstStateOptions.indexOfFirst { it.first == supplier.stateCode }
            if (supplierStateIndex >= 0) setSelection(supplierStateIndex + 1)
        }
        form.addView(state, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)))
        form.addView(TextView(requireContext()).apply {
            text = getString(R.string.purchase_payment_mode)
            setTextAppearance(R.style.TextAppearance_Hisab_Label)
            setPadding(dp(12), dp(8), dp(12), dp(4))
        })
        val modes = listOf("cash", "bank", "upi", "card", "credit")
        val modeLabels = listOf(
            R.string.purchase_mode_cash, R.string.purchase_mode_bank, R.string.purchase_mode_upi,
            R.string.purchase_mode_card, R.string.purchase_mode_credit,
        ).map(::getString)
        val paymentMode = Spinner(requireContext()).apply {
            adapter = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_item, modeLabels).also {
                it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            }
        }
        form.addView(paymentMode, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)))
        val error = financeError(form)
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(getString(R.string.home_add_transaction_purchase) + " Â· " + masterRecordName(supplier.name))
            .setView(androidx.core.widget.NestedScrollView(requireContext()).apply { addView(form) })
            .setNegativeButton(R.string.close, null)
            .setPositiveButton(R.string.order_choose_item, null)
            .create().also { dialog ->
                dialog.setOnShowListener {
                    dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                        val selectedState = gstStateOptions.getOrNull(state.selectedItemPosition - 1)?.first
                        val issue = when {
                            !purchaseScopeIsCurrent(companyId, sessionId) -> getString(R.string.finance_session_required)
                            !isIsoDate(date.text?.toString().orEmpty()) -> getString(R.string.order_invalid_fields)
                            selectedState == null -> getString(R.string.purchase_choose_supplier_state)
                            modes.getOrNull(paymentMode.selectedItemPosition) == null -> getString(R.string.purchase_payment_mode)
                            else -> null
                        }
                        if (issue != null) { error.text = issue; return@setOnClickListener }
                        dialog.dismiss()
                        choosePurchaseGrnLine(
                            supplier, products, invoiceNo.text?.toString()?.trim().orEmpty().ifEmpty { null },
                            date.text.toString(), selectedState!!, modes[paymentMode.selectedItemPosition],
                            mutableListOf(), companyId, sessionId,
                        )
                    }
                }
                dialog.show()
            }
    }

    private fun choosePurchaseGrnLine(
        supplier: PosApi.Party,
        products: List<com.example.pos.data.ProductEntity>,
        invoiceNo: String?,
        date: String,
        supplierState: String,
        mode: String,
        lines: MutableList<PurchaseInvoiceLineDraft>,
        companyId: String?,
        sessionId: String?,
    ) {
        if (!purchaseScopeIsCurrent(companyId, sessionId)) return
        if (lines.size >= 200) {
            reviewPurchaseInvoice(supplier, products, invoiceNo, date, supplierState, mode, lines, companyId, sessionId)
            return
        }
        viewLifecycleOwner.lifecycleScope.launch {
            val received = withContext(Dispatchers.IO) { PosApi.fetchAvailablePurchaseGrnLines(supplier.id) }
            if (!isAdded || !purchaseScopeIsCurrent(companyId, sessionId)) return@launch
            if (received == null) {
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.purchase_choose_grn)
                    .setMessage(R.string.purchase_grn_load_failed)
                    .setPositiveButton(R.string.company_users_retry) { _, _ ->
                        choosePurchaseGrnLine(supplier, products, invoiceNo, date, supplierState, mode, lines, companyId, sessionId)
                    }
                    .setNegativeButton(R.string.close, null)
                    .show()
                return@launch
            }
            val available = received.filter { source ->
                source.grnLineId !in lines.map { it.grnLineId } && source.availableQuantityMilli >= 1_000L
            }
            if (available.isEmpty()) {
                if (lines.isEmpty()) {
                    MaterialAlertDialogBuilder(requireContext())
                        .setTitle(R.string.purchase_choose_grn)
                        .setMessage(R.string.purchase_no_unbilled_grn_lines)
                        .setPositiveButton(R.string.close, null)
                        .show()
                } else {
                    reviewPurchaseInvoice(supplier, products, invoiceNo, date, supplierState, mode, lines, companyId, sessionId)
                }
                return@launch
            }
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.purchase_choose_grn)
                .setItems(available.map { source ->
                    val maxUnits = source.availableQuantityMilli / 1_000L
                    "${masterRecordName(source.productName)} Â· ${source.businessDate} Â· ${maxUnits} ${source.unit} remaining Â· ${IndianNumberPolicy.currencyFromPaise(source.provisionalUnitCostPaise)}/unit"
                }.toTypedArray()) { _, index ->
                    val source = available.getOrNull(index) ?: return@setItems
                    val product = products.firstOrNull { it.id == source.productId }
                    if (product == null) {
                        Toast.makeText(requireContext(), R.string.purchase_grn_item_missing, Toast.LENGTH_LONG).show()
                    } else {
                        showPurchaseInvoiceLine(
                            supplier, products, product, source,
                            invoiceNo, date, supplierState, mode, lines, companyId, sessionId,
                        )
                    }
                }
                .setNegativeButton(R.string.close, null)
                .show()
        }
    }

    private fun showPurchaseInvoiceLine(
        supplier: PosApi.Party,
        products: List<com.example.pos.data.ProductEntity>,
        product: com.example.pos.data.ProductEntity,
        source: PosApi.GrnInvoiceSourceLine,
        invoiceNo: String?,
        date: String,
        supplierState: String,
        mode: String,
        lines: MutableList<PurchaseInvoiceLineDraft>,
        companyId: String?,
        sessionId: String?,
    ) {
        val form = financeForm()
        val maxWholeQuantity = (source.availableQuantityMilli / 1_000L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val quantity = financeInput(form, getString(R.string.order_quantity), InputType.TYPE_CLASS_NUMBER)
            .apply { hint = getString(R.string.purchase_max_receivable_quantity, maxWholeQuantity); setText("1") }
        val defaultPrice = product.purchasePricePaise?.let {
            java.math.BigDecimal.valueOf(it, 2).stripTrailingZeros().toPlainString()
        }.orEmpty()
        val unitPrice = financeInput(form, getString(R.string.purchase_unit_taxable_price), InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
            .apply { if (defaultPrice.isNotEmpty()) setText(defaultPrice) }
        val priceApprovalReason = financeInput(form, getString(R.string.purchase_invoice_price_approval_hint), InputType.TYPE_CLASS_TEXT)
        val error = financeError(form)
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(masterRecordName(product.name))
            .setView(form)
            .setNegativeButton(R.string.close, null)
            .setPositiveButton(R.string.order_add_item, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val qty = quantity.text?.toString()?.trim()?.toIntOrNull()
                val pricePaise = parseFinancePaise(unitPrice.text?.toString().orEmpty())
                val taxable = if (qty != null && pricePaise != null) runCatching {
                    Math.multiplyExact(qty.toLong(), pricePaise)
                }.getOrNull() else null
                if (!purchaseScopeIsCurrent(companyId, sessionId) || qty == null || qty !in 1..maxWholeQuantity || taxable == null || taxable <= 0L) {
                    error.text = getString(R.string.purchase_invalid_line)
                    return@setOnClickListener
                }
                val provisionalCost = runCatching { Math.multiplyExact(source.provisionalUnitCostPaise, qty.toLong()) }.getOrNull()
                if (provisionalCost == null) {
                    error.text = getString(R.string.purchase_total_too_large)
                    return@setOnClickListener
                }
                val requiresOwnerApproval = taxable > provisionalCost
                val approvalReason = priceApprovalReason.text?.toString()?.trim().orEmpty()
                val currentUserId = PosApi.currentSessionUserId
                if (requiresOwnerApproval && (source.grnReceiverUserId == null || source.grnReceiverUserId == currentUserId ||
                        currentUserId == null || approvalReason.isBlank() || approvalReason.length > 500)
                ) {
                    error.text = getString(R.string.purchase_invoice_owner_approval_required)
                    return@setOnClickListener
                }
                lines += PurchaseInvoiceLineDraft(
                    product.id,
                    product.name,
                    qty,
                    taxable,
                    source.grnLineId,
                    source.grnClientRef,
                    source.grnLineNumber,
                    approvalReason.takeIf { requiresOwnerApproval },
                )
                val totalFits = runCatching {
                    lines.fold(0L) { total, line -> Math.addExact(total, line.taxablePaise) }
                }.isSuccess
                if (!totalFits) {
                    lines.removeAt(lines.lastIndex)
                    Toast.makeText(requireContext(), R.string.purchase_total_too_large, Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                dialog.dismiss()
                reviewPurchaseInvoice(supplier, products, invoiceNo, date, supplierState, mode, lines, companyId, sessionId)
            }
        }
        dialog.show()
    }

    private fun reviewPurchaseInvoice(
        supplier: PosApi.Party,
        products: List<com.example.pos.data.ProductEntity>,
        invoiceNo: String?,
        date: String,
        supplierState: String,
        mode: String,
        lines: MutableList<PurchaseInvoiceLineDraft>,
        companyId: String?,
        sessionId: String?,
    ) {
        val amount = lines.fold(0L) { total, line -> Math.addExact(total, line.taxablePaise) }
        val summary = buildString {
            append(getString(R.string.purchase_tax_notice))
            lines.forEachIndexed { index, line ->
                append("\n\n${index + 1}. ${masterRecordName(line.itemName)} Â· ${line.quantity} Â· â‚¹")
                append(java.math.BigDecimal.valueOf(line.taxablePaise, 2).toPlainString())
            }
            append("\n\n${getString(R.string.purchase_taxable_total)}: â‚¹")
            append(java.math.BigDecimal.valueOf(amount, 2).toPlainString())
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(getString(R.string.home_add_transaction_purchase) + " Â· " + masterRecordName(supplier.name))
            .setMessage(summary)
            .setNegativeButton(R.string.close, null)
            .setNeutralButton(R.string.order_add_another) { _, _ ->
                choosePurchaseGrnLine(supplier, products, invoiceNo, date, supplierState, mode, lines, companyId, sessionId)
            }
            .setPositiveButton(R.string.purchase_record_bill) { _, _ ->
                if (purchaseScopeIsCurrent(companyId, sessionId)) {
                    val draft = localPurchaseInvoiceDraft(
                        supplier, invoiceNo, date, supplierState, mode, lines.toList(), companyId,
                    ) ?: return@setPositiveButton
                    savePurchaseInvoice(
                        supplier, invoiceNo, date, supplierState, mode, lines.toList(),
                        LocalPurchaseInvoicePostingRepository.clientRefFor(draft), companyId, sessionId,
                    )
                }
            }
            .show()
    }

    private fun savePurchaseInvoice(
        supplier: PosApi.Party,
        invoiceNo: String?,
        date: String,
        supplierState: String,
        mode: String,
        lines: List<PurchaseInvoiceLineDraft>,
        clientRef: String,
        companyId: String?,
        sessionId: String?,
    ) {
        val appContext = requireContext().applicationContext
        val purchaseDraft = localPurchaseInvoiceDraft(
            supplier, invoiceNo, date, supplierState, mode, lines, companyId, clientRef,
        ) ?: return
        val error = TextView(requireContext()).apply { setPadding(dp(20), dp(12), dp(20), dp(4)) }
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.purchase_record_bill)
            .setMessage(R.string.order_save_failed)
            .setView(error)
            .setNegativeButton(R.string.close, null)
            .setPositiveButton(R.string.company_users_retry, null)
            .create()
        dialog.setOnShowListener {
            val button = dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
            button.setOnClickListener {
                if (!purchaseScopeIsCurrent(companyId, sessionId)) { dialog.dismiss(); return@setOnClickListener }
                button.isEnabled = false
                dialog.setMessage(getString(R.string.report_loading_body))
                viewLifecycleOwner.lifecycleScope.launch {
                    val outcome = try {
                        withContext(Dispatchers.IO) {
                            val repository = LocalPurchaseInvoicePostingRepository(PosDb.get(appContext))
                            repository.prepare(purchaseDraft)
                            val write = PosApi.recordPurchase(
                                supplier.id, supplier.name, supplier.gstin, invoiceNo, supplierState, date, mode,
                                lines.map {
                                    PosApi.PurchaseLineInput(
                                        it.productId,
                                        it.quantity,
                                        it.taxablePaise,
                                        it.grnLineId,
                                        it.grnClientRef,
                                        it.grnLineNumber,
                                        invoicePriceApproved = it.invoicePriceApprovalReason != null,
                                        invoicePriceApprovalReason = it.invoicePriceApprovalReason,
                                    )
                                },
                                clientRef,
                            )
                            when (write) {
                                is PosApi.PurchaseWriteResult.Posted -> {
                                    val receipt = write.receipt
                                    val result = repository.complete(
                                        purchaseDraft,
                                        LocalPurchaseInvoiceReceipt(
                                            remotePurchaseId = receipt.purchaseId,
                                            supplierId = receipt.supplierId,
                                            supplierName = receipt.supplierName,
                                            businessDate = receipt.businessDate,
                                            supplierInvoiceNo = receipt.supplierInvoiceNo,
                                            taxablePaise = receipt.taxablePaise,
                                            totalPaise = receipt.totalPaise,
                                            matches = receipt.grnMatches.map { match ->
                                                LocalPurchaseInvoiceMatchDraft(
                                                    remotePurchaseLineId = match.remotePurchaseLineId,
                                                    remoteGrnLineId = match.remoteGrnLineId,
                                                    matchedStartQuantityMilli = match.matchedStartQuantityMilli,
                                                    grnClientRef = match.grnClientRef,
                                                    grnLineNumber = match.grnLineNumber,
                                                    productId = match.productId,
                                                    invoiceTaxablePaise = match.invoiceTaxablePaise,
                                                    invoiceCgstPaise = match.invoiceCgstPaise,
                                                    invoiceSgstPaise = match.invoiceSgstPaise,
                                                    invoiceIgstPaise = match.invoiceIgstPaise,
                                                    quantityMilli = match.quantityMilli,
                                                    matchedOnHandQuantityMilli = match.matchedOnHandQuantityMilli,
                                                    provisionalCostPaise = match.provisionalCostPaise,
                                                    invoiceCostPaise = match.invoiceCostPaise,
                                                    inventoryVariancePaise = match.inventoryVariancePaise,
                                                    cogsVariancePaise = match.cogsVariancePaise,
                                                )
                                            },
                                            voucherLines = receipt.voucherLines.map { line ->
                                                LocalJournalLine(line.accountCode, line.debitPaise, line.creditPaise)
                                            },
                                        ),
                                    )
                                    PurchaseInvoiceSaveOutcome(write, result)
                                }
                                is PosApi.PurchaseWriteResult.Rejected -> {
                                    if (write.code in 400..499) repository.reject(purchaseDraft)
                                    PurchaseInvoiceSaveOutcome(write, null)
                                }
                                PosApi.PurchaseWriteResult.NotSignedIn,
                                PosApi.PurchaseWriteResult.NetworkError -> PurchaseInvoiceSaveOutcome(write, null)
                            }
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        if (!isAdded || !dialog.isShowing) return@launch
                        button.isEnabled = true
                        error.text = failure.message ?: getString(R.string.purchase_local_mirror_failed)
                        return@launch
                    }
                    if (!isAdded || !dialog.isShowing) return@launch
                    if (!purchaseScopeIsCurrent(companyId, sessionId)) { dialog.dismiss(); return@launch }
                    button.isEnabled = true
                    when (val result = outcome.write) {
                        is PosApi.PurchaseWriteResult.Posted -> {
                            if (outcome.mirror == null) {
                                error.text = getString(R.string.purchase_local_mirror_failed)
                                return@launch
                            }
                            dialog.dismiss()
                            Sections.success(b.pageBody, getString(R.string.purchase_recorded))
                        }
                        PosApi.PurchaseWriteResult.NotSignedIn -> error.text = getString(R.string.finance_session_required)
                        PosApi.PurchaseWriteResult.NetworkError -> error.text = getString(R.string.order_save_failed)
                        is PosApi.PurchaseWriteResult.Rejected -> error.text = result.message
                    }
                }
            }
        }
        dialog.show()
    }

    private fun localPurchaseInvoiceDraft(
        supplier: PosApi.Party,
        invoiceNo: String?,
        date: String,
        supplierState: String,
        mode: String,
        lines: List<PurchaseInvoiceLineDraft>,
        companyId: String?,
        clientRef: String = "purchase-draft",
    ): LocalPurchaseInvoiceDraft? {
        val scope = companyId?.takeIf(String::isNotBlank) ?: return null
        val actorUserId = PosApi.currentSessionUserId ?: return null
        val taxablePaise = lines.fold(0L) { total, line -> Math.addExact(total, line.taxablePaise) }
        return LocalPurchaseInvoiceDraft(
            scope = scope,
            clientRef = clientRef,
            supplierId = supplier.id,
            supplierName = supplier.name,
            supplierGstin = supplier.gstin,
            businessDate = date,
            supplierInvoiceNo = invoiceNo,
            supplierState = supplierState,
            paymentMode = mode,
            taxablePaise = taxablePaise,
            actorUserId = actorUserId,
            createdAtMillis = System.currentTimeMillis(),
            lines = lines.map { line ->
                LocalPurchaseInvoiceLineDraft(
                    productId = line.productId,
                    quantityMilli = Math.multiplyExact(line.quantity.toLong(), 1_000L),
                    taxablePaise = line.taxablePaise,
                    remoteGrnLineId = line.grnLineId,
                    grnClientRef = line.grnClientRef,
                    grnLineNumber = line.grnLineNumber,
                    invoicePriceApproved = line.invoicePriceApprovalReason != null,
                    invoicePriceApprovalReason = line.invoicePriceApprovalReason,
                )
            },
        )
    }

    private fun purchaseScopeIsCurrent(companyId: String?, sessionId: String?) =
        PosApi.signedIn && PosApi.isAdmin && companyId == PosApi.currentCompanyId &&
            sessionId == PosApi.customerLookupSessionId

    private fun showPurchaseReturn() {
        if (!PosApi.signedIn || !PosApi.isAdmin) return
        val companyId = PosApi.currentCompanyId
        val sessionId = PosApi.customerLookupSessionId
        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val pending = companyId?.let { scope ->
                withContext(Dispatchers.IO) { LocalPurchaseDebitNotePostingRepository(PosDb.get(appContext)).pendingDrafts(scope) }
            }.orEmpty()
            if (!isAdded || !purchaseScopeIsCurrent(companyId, sessionId)) return@launch
            if (pending.isNotEmpty()) {
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.purchase_return_pending_title)
                    .setMessage(R.string.purchase_return_pending_body)
                    .setItems(pending.map { "${it.businessDate} Â· ${it.reason} Â· ${it.lines.size} item(s)" }.toTypedArray()) { _, index ->
                        pending.getOrNull(index)?.let { retryPurchaseReturn(it, companyId, sessionId) }
                    }
                    .setNegativeButton(R.string.close, null)
                    .show()
                return@launch
            }
            val raw = withContext(Dispatchers.IO) { PosApi.fetchReturnablePurchases() }
            if (!isAdded || !purchaseScopeIsCurrent(companyId, sessionId)) return@launch
            val purchases = raw?.let(::parseReturnablePurchases)
            if (purchases == null) {
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.home_add_transaction_purchase_return)
                    .setMessage(R.string.purchase_return_load_failed)
                    .setPositiveButton(R.string.company_users_retry) { _, _ -> showPurchaseReturn() }
                    .setNegativeButton(R.string.close, null)
                    .show()
                return@launch
            }
            val locallyMirrored = withContext(Dispatchers.IO) {
                val dao = PosDb.get(appContext).dao()
                purchases.mapNotNull { purchase ->
                    val clientRef = purchase.clientRef ?: return@mapNotNull null
                    val invoice = dao.localPurchaseInvoice(companyId.orEmpty(), clientRef) ?: return@mapNotNull null
                    if (invoice.state != "verified" || invoice.remotePurchaseId != purchase.id.toLong()) return@mapNotNull null
                    val matches = dao.localPurchaseGrnMatches(companyId.orEmpty(), clientRef)
                    val eligibleLines = purchase.lines.filter { purchaseLine ->
                        val match = matches.singleOrNull { it.remotePurchaseLineId == purchaseLine.id.toLong() }
                            ?: return@filter false
                        val localGrnLine = dao.localGrnLine(companyId.orEmpty(), match.grnClientRef, match.grnLineNumber)
                            ?: return@filter false
                        val grnMatches = dao.localGrnInvoiceMatches(companyId.orEmpty(), match.grnClientRef, match.grnLineNumber)
                        val sync = dao.localGrnSyncOutbox(companyId.orEmpty(), match.grnClientRef)
                        val lotMapping = dao.localGrnRemoteLotMapping(companyId.orEmpty(), match.grnClientRef, match.grnLineNumber)
                        val alreadyReturned = dao.localPurchaseReturnedQuantity(companyId.orEmpty(), purchaseLine.id.toLong())
                        match.matchedQuantityMilli % 1_000L == 0L && match.matchedStartQuantityMilli % 1_000L == 0L &&
                            grnMatches.any { it.lineNumber == match.lineNumber } &&
                            sync?.state == "verified" && lotMapping?.productId == match.productId &&
                            match.matchedQuantityMilli - alreadyReturned == purchaseLine.returnableQty.toLong() * 1_000L
                    }
                    if (eligibleLines.isEmpty()) null else purchase.copy(lines = eligibleLines)
                }
            }
            if (!isAdded || !purchaseScopeIsCurrent(companyId, sessionId)) return@launch
            if (locallyMirrored.isEmpty()) {
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.home_add_transaction_purchase_return)
                    .setMessage(if (purchases.isEmpty()) R.string.purchase_return_no_items else R.string.purchase_return_local_invoice_required)
                    .setPositiveButton(R.string.close, null)
                    .show()
                return@launch
            }
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.purchase_return_choose_bill)
                .setItems(locallyMirrored.map { purchase ->
                    val reference = purchase.supplierInvoiceNo?.takeIf(String::isNotBlank)
                        ?: "#${purchase.id}"
                    "${masterRecordName(purchase.supplierName)} Â· $reference Â· ${purchase.invoiceDate.take(10)}"
                }.toTypedArray()) { _, index ->
                    if (purchaseScopeIsCurrent(companyId, sessionId)) {
                        locallyMirrored.getOrNull(index)?.let { purchase ->
                            choosePurchaseReturnLine(purchase, companyId, sessionId)
                        }
                    }
                }
                .setNegativeButton(R.string.close, null)
                .show()
        }
    }

    private fun parseReturnablePurchases(raw: String): List<PurchaseReturnableRecord>? = runCatching {
        val rows = org.json.JSONObject(raw).getJSONArray("purchases")
        List(rows.length()) { index ->
            val row = rows.getJSONObject(index)
            val lineRows = row.getJSONArray("lines")
            PurchaseReturnableRecord(
                id = row.getInt("purchase_id"),
                clientRef = if (row.isNull("purchase_client_ref")) null else row.getString("purchase_client_ref"),
                invoiceDate = row.optString("invoice_date"),
                supplierName = row.optString("supplier_name"),
                supplierInvoiceNo = if (row.isNull("supplier_inv_no")) null else row.optString("supplier_inv_no"),
                lines = List(lineRows.length()) { lineIndex ->
                    val line = lineRows.getJSONObject(lineIndex)
                    PurchaseReturnableLine(
                        id = line.getInt("purchase_line_id"),
                        name = line.optString("product_name"),
                        returnableQty = line.getInt("returnable_qty"),
                    )
                },
            )
        }
    }.getOrNull()

    private fun choosePurchaseReturnLine(
        purchase: PurchaseReturnableRecord,
        companyId: String?,
        sessionId: String?,
    ) {
        if (!purchaseScopeIsCurrent(companyId, sessionId)) return
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.purchase_return_choose_item)
            .setItems(purchase.lines.map { "${masterRecordName(it.name)} Â· ${it.returnableQty} available" }.toTypedArray()) { _, index ->
                purchase.lines.getOrNull(index)?.let { line ->
                    showPurchaseReturnForm(purchase, line, companyId, sessionId)
                }
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun showPurchaseReturnForm(
        purchase: PurchaseReturnableRecord,
        line: PurchaseReturnableLine,
        companyId: String?,
        sessionId: String?,
    ) {
        val form = financeForm()
        val quantity = financeInput(form, getString(R.string.order_quantity), InputType.TYPE_CLASS_NUMBER).apply {
            setText("1")
            filters = arrayOf(InputFilter.LengthFilter(9))
        }
        val reasons = listOf("wrong_item", "quality_issue", "excess_supply", "damaged_in_transit")
        val reasonLabels = listOf(
            R.string.purchase_return_reason_wrong_item,
            R.string.purchase_return_reason_quality,
            R.string.purchase_return_reason_excess,
            R.string.purchase_return_reason_damage,
        ).map(::getString)
        val reason = Spinner(requireContext()).apply {
            adapter = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_item, reasonLabels).also {
                it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            }
        }
        form.addView(TextView(requireContext()).apply {
            text = getString(R.string.purchase_return_reason)
            setTextAppearance(R.style.TextAppearance_Hisab_Label)
            setPadding(dp(12), dp(8), dp(12), dp(4))
        })
        form.addView(reason, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)))
        val error = financeError(form)
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(masterRecordName(line.name))
            .setMessage(getString(R.string.purchase_return_available_quantity, line.returnableQty))
            .setView(form)
            .setNegativeButton(R.string.close, null)
            .setPositiveButton(R.string.purchase_return_record, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val qty = quantity.text?.toString()?.toIntOrNull()
                val selectedReason = reasons.getOrNull(reason.selectedItemPosition)
                if (!purchaseScopeIsCurrent(companyId, sessionId) || qty == null || qty !in 1..line.returnableQty || selectedReason == null) {
                    error.text = getString(R.string.purchase_return_invalid_quantity)
                    return@setOnClickListener
                }
                dialog.dismiss()
                val scope = companyId?.takeIf(String::isNotBlank)
                val actorUserId = PosApi.currentSessionUserId
                val purchaseClientRef = purchase.clientRef
                if (scope == null || actorUserId == null || purchaseClientRef.isNullOrBlank()) {
                    Toast.makeText(requireContext(), R.string.purchase_return_local_invoice_required, Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                val draft = LocalPurchaseDebitNoteDraft(
                    scope = scope,
                    clientRef = "purchase-return-draft",
                    remotePurchaseId = purchase.id.toLong(),
                    purchaseClientRef = purchaseClientRef,
                    businessDate = currentIsoDate(),
                    reason = selectedReason,
                    actorUserId = actorUserId,
                    createdAtMillis = System.currentTimeMillis(),
                    lines = listOf(LocalPurchaseDebitNoteLineDraft(line.id.toLong(), qty)),
                )
                retryPurchaseReturn(
                    draft.copy(clientRef = LocalPurchaseDebitNotePostingRepository.clientRefFor(draft)),
                    companyId,
                    sessionId,
                )
            }
        }
        dialog.show()
    }

    private fun retryPurchaseReturn(
        draft: LocalPurchaseDebitNoteDraft,
        companyId: String?,
        sessionId: String?,
    ) {
        val appContext = requireContext().applicationContext
        val writerId = PosApi.currentSessionUserId
        if (companyId == null || writerId != draft.actorUserId ||
            !OfflineDeviceKeyStore(appContext).isApprovedPrimaryWriter(companyId, draft.actorUserId)
        ) {
            Toast.makeText(requireContext(), R.string.grn_primary_writer_required, Toast.LENGTH_LONG).show()
            return
        }
        val error = TextView(requireContext()).apply { setPadding(dp(20), dp(12), dp(20), dp(4)) }
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.purchase_return_record)
            .setMessage(R.string.order_save_failed)
            .setView(error)
            .setNegativeButton(R.string.close, null)
            .setPositiveButton(R.string.company_users_retry, null)
            .create()
        dialog.setOnShowListener {
            val button = dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
            button.setOnClickListener {
                if (!purchaseScopeIsCurrent(companyId, sessionId)) { dialog.dismiss(); return@setOnClickListener }
                button.isEnabled = false
                dialog.setMessage(getString(R.string.report_loading_body))
                viewLifecycleOwner.lifecycleScope.launch {
                    val outcome = try {
                        withContext(Dispatchers.IO) {
                            val db = PosDb.get(appContext)
                            val dao = db.dao()
                            val repository = LocalPurchaseDebitNotePostingRepository(db)
                            repository.prepare(draft)
                            if (!PosApi.signedIn || !PosApi.isAdmin || PosApi.currentSessionUserId != draft.actorUserId ||
                                !OfflineDeviceKeyStore(appContext).isApprovedPrimaryWriter(draft.scope, draft.actorUserId)
                            ) throw SecurityException("This device is no longer the approved primary writer")
                            val write = PosApi.recordPurchaseReturn(
                                Math.toIntExact(draft.remotePurchaseId),
                                draft.lines.map { PosApi.PurchaseReturnLineInput(Math.toIntExact(it.remotePurchaseLineId), it.quantity) },
                                draft.reason,
                                draft.businessDate,
                                draft.clientRef,
                            )
                            when (write) {
                                is PosApi.PurchaseReturnWriteResult.Posted -> {
                                    val remote = write.receipt
                                    val localLines = remote.lines.map { returned ->
                                        val match = dao.localPurchaseGrnMatches(draft.scope, draft.purchaseClientRef)
                                            .singleOrNull { it.remotePurchaseLineId == returned.purchaseLineId.toLong() }
                                            ?: throw IllegalStateException("Supplier return did not match the verified local invoice")
                                        val lotMapping = dao.localGrnRemoteLotMapping(draft.scope, match.grnClientRef, match.grnLineNumber)
                                            ?: throw IllegalStateException("Supplier return source lot is not mapped locally")
                                        val allocations = returned.allocations.map { allocation ->
                                            require(allocation.remoteLotId == lotMapping.remoteLotId)
                                            LocalPurchaseDebitNoteAllocation(
                                                localLotId = lotMapping.localLotId,
                                                remoteLotId = allocation.remoteLotId,
                                                quantityMilli = Math.multiplyExact(allocation.quantity.toLong(), 1_000L),
                                                costPaise = allocation.costPaise,
                                            )
                                        }
                                        LocalPurchaseDebitNoteReturnedLine(
                                            remoteLineId = returned.remoteLineId,
                                            remotePurchaseLineId = returned.purchaseLineId.toLong(),
                                            purchaseMatch = match,
                                            quantityMilli = Math.multiplyExact(returned.quantity.toLong(), 1_000L),
                                            taxablePaise = returned.taxablePaise,
                                            cgstPaise = returned.cgstPaise,
                                            sgstPaise = returned.sgstPaise,
                                            igstPaise = returned.igstPaise,
                                            stockCostPaise = returned.stockCostPaise,
                                            allocations = allocations,
                                        )
                                    }
                                    val result = repository.complete(
                                        draft,
                                        LocalPurchaseDebitNoteReceipt(
                                            clientRef = remote.clientRef,
                                            debitNoteNumber = remote.debitNoteNumber,
                                            remotePurchaseId = remote.purchaseId.toLong(),
                                            purchaseClientRef = remote.purchaseClientRef,
                                            businessDate = remote.businessDate,
                                            reason = remote.reason,
                                            taxablePaise = remote.taxablePaise,
                                            cgstPaise = remote.cgstPaise,
                                            sgstPaise = remote.sgstPaise,
                                            igstPaise = remote.igstPaise,
                                            stockCostPaise = remote.stockCostPaise,
                                            totalPaise = remote.totalPaise,
                                            lines = localLines,
                                            voucherLines = remote.voucherLines.map { LocalJournalLine(it.accountCode, it.debitPaise, it.creditPaise) },
                                        ),
                                    )
                                    PurchaseReturnSaveOutcome(write, result)
                                }
                                is PosApi.PurchaseReturnWriteResult.Rejected -> {
                                    if (write.code in 400..499 && !write.retryable) repository.reject(draft)
                                    PurchaseReturnSaveOutcome(write, null)
                                }
                                PosApi.PurchaseReturnWriteResult.NetworkError,
                                PosApi.PurchaseReturnWriteResult.NotSignedIn -> PurchaseReturnSaveOutcome(write, null)
                            }
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        if (!isAdded || !dialog.isShowing) return@launch
                        button.isEnabled = true
                        error.text = failure.message ?: getString(R.string.purchase_local_mirror_failed)
                        return@launch
                    }
                    if (!isAdded || !dialog.isShowing) return@launch
                    if (!purchaseScopeIsCurrent(companyId, sessionId)) { dialog.dismiss(); return@launch }
                    button.isEnabled = true
                    when (val result = outcome.write) {
                        is PosApi.PurchaseReturnWriteResult.Posted -> {
                            if (outcome.mirror == null) {
                                error.text = getString(R.string.purchase_local_mirror_failed)
                                return@launch
                            }
                            dialog.dismiss()
                            Sections.success(b.pageBody, getString(R.string.purchase_return_recorded))
                        }
                        PosApi.PurchaseReturnWriteResult.NotSignedIn -> error.text = getString(R.string.finance_session_required)
                        PosApi.PurchaseReturnWriteResult.NetworkError -> error.text = getString(R.string.order_save_failed)
                        is PosApi.PurchaseReturnWriteResult.Rejected -> error.text = result.message
                    }
                }
            }
        }
        dialog.show()
    }

    private data class PurchaseReturnSaveOutcome(
        val write: PosApi.PurchaseReturnWriteResult,
        val mirror: com.example.pos.ledger.LocalPurchaseDebitNotePostResult?,
    )

    private fun showOrderCreation(forcedType: String? = null) {
        if (!PosApi.signedIn || !PosApi.isAdmin) return
        val companyId = PosApi.currentCompanyId
        val sessionId = PosApi.customerLookupSessionId
        viewLifecycleOwner.lifecycleScope.launch {
            val catalogue = withContext(Dispatchers.IO) {
                OrderCatalogLoadPolicy.load {
                    val parties = PosApi.fetchParties(activeOnly = true) ?: return@load null
                    val products = PosApi.fetchProducts().filter { it.kind == "good" }
                    parties to products
                }
            }
            if (!isAdded || companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId ||
                !PosApi.signedIn || !PosApi.isAdmin
            ) return@launch
            if (catalogue == null) {
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.order_create_title)
                    .setMessage(R.string.order_load_failed)
                    .setNegativeButton(R.string.close, null)
                    .setPositiveButton(R.string.company_users_retry) { _, _ -> showOrderCreation(forcedType) }
                    .show()
                return@launch
            }
            val (parties, products) = catalogue
            if (products.isEmpty()) {
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.order_choose_item)
                    .setMessage(R.string.order_no_items)
                    .setPositiveButton(R.string.close, null)
                    .show()
                return@launch
            }
            if (forcedType != null) {
                chooseOrderParty(forcedType, parties, products, companyId, sessionId)
            } else {
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.order_choose_type)
                    .setItems(arrayOf(getString(R.string.order_sale), getString(R.string.order_purchase))) { _, index ->
                        chooseOrderParty(if (index == 0) "sale" else "purchase", parties, products, companyId, sessionId)
                    }
                    .setNegativeButton(R.string.close, null)
                    .show()
            }
        }
    }

    private fun chooseOrderParty(
        type: String,
        parties: List<PosApi.Party>,
        products: List<com.example.pos.data.ProductEntity>,
        companyId: String?,
        sessionId: String?,
    ) {
        val requiredType = if (isSaleDocumentType(type)) "customer" else "supplier"
        val eligible = parties.filter { it.partyType == requiredType }
        if (eligible.isEmpty()) {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.order_party)
                .setMessage(R.string.order_no_parties)
                .setPositiveButton(R.string.close, null)
                .show()
            return
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.order_party)
            .setItems(eligible.map { masterRecordName(it.name) }.toTypedArray()) { _, index ->
                if (companyId == PosApi.currentCompanyId && sessionId == PosApi.customerLookupSessionId &&
                    PosApi.signedIn && PosApi.isAdmin
                ) showOrderDates(type, eligible[index], products, companyId, sessionId)
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun showOrderDates(
        type: String,
        party: PosApi.Party,
        products: List<com.example.pos.data.ProductEntity>,
        companyId: String?,
        sessionId: String?,
    ) {
        val form = financeForm()
        val date = financeInput(form, getString(R.string.order_date), InputType.TYPE_CLASS_DATETIME or InputType.TYPE_DATETIME_VARIATION_DATE)
            .apply { setText(currentIsoDate()) }
        val delivery = financeInput(form, getString(R.string.order_delivery_date), InputType.TYPE_CLASS_DATETIME or InputType.TYPE_DATETIME_VARIATION_DATE)
        form.addView(TextView(requireContext()).apply {
            text = getString(R.string.order_non_posting_notice)
            setTextAppearance(R.style.TextAppearance_Hisab_Label)
            setPadding(dp(12), dp(4), dp(12), dp(12))
        })
        val error = financeError(form)
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(orderDocumentTitle(type))
            .setView(androidx.core.widget.NestedScrollView(requireContext()).apply { addView(form) })
            .setNegativeButton(R.string.close, null)
            .setPositiveButton(R.string.order_choose_item, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val orderDate = date.text?.toString().orEmpty().trim()
                val deliveryDate = delivery.text?.toString().orEmpty().trim().ifEmpty { null }
                if (!isIsoDate(orderDate) || (deliveryDate != null &&
                        (!isIsoDate(deliveryDate) || deliveryDate < orderDate))
                ) {
                    error.text = getString(R.string.order_invalid_fields)
                    return@setOnClickListener
                }
                dialog.dismiss()
                chooseOrderProduct(type, party, products, orderDate, deliveryDate, mutableListOf(), companyId, sessionId)
            }
        }
        dialog.show()
    }

    private fun chooseOrderProduct(
        type: String,
        party: PosApi.Party,
        products: List<com.example.pos.data.ProductEntity>,
        date: String,
        deliveryDate: String?,
        lines: MutableList<OrderLineDraft>,
        companyId: String?,
        sessionId: String?,
    ) {
        if (companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId ||
            !PosApi.signedIn || !PosApi.isAdmin
        ) return
        if (lines.size >= 100) {
            Toast.makeText(requireContext(), getString(R.string.order_max_lines), Toast.LENGTH_SHORT).show()
            reviewBusinessOrder(type, party, products, date, deliveryDate, lines, companyId, sessionId)
            return
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.order_choose_item)
            .setItems(products.map { masterRecordName(it.name) }.toTypedArray()) { _, index ->
                showBusinessOrderLine(type, party, products, products[index], date, deliveryDate, lines, companyId, sessionId)
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun showBusinessOrderLine(
        type: String,
        party: PosApi.Party,
        products: List<com.example.pos.data.ProductEntity>,
        product: com.example.pos.data.ProductEntity,
        date: String,
        deliveryDate: String?,
        lines: MutableList<OrderLineDraft>,
        companyId: String?,
        sessionId: String?,
    ) {
        val form = financeForm()
        val quantity = financeInput(form, getString(R.string.order_quantity), InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
            .apply { setText("1") }
        val defaultPaise = if (isSaleDocumentType(type)) product.pricePaise.toLong() else product.purchasePricePaise
        val defaultPrice = defaultPaise?.let { java.math.BigDecimal.valueOf(it, 2).stripTrailingZeros().toPlainString() }.orEmpty()
        val price = financeInput(form, getString(R.string.order_unit_price), InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
            .apply { if (defaultPrice.isNotEmpty()) setText(defaultPrice) }
        val error = financeError(form)
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(masterRecordName(product.name))
            .setView(form)
            .setNegativeButton(R.string.close, null)
            .setPositiveButton(R.string.order_add_item, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val quantityMilli = OrderDraftPolicy.quantityMilli(quantity.text?.toString().orEmpty())
                val unitPricePaise = OrderDraftPolicy.unitPricePaise(price.text?.toString().orEmpty())
                if (quantityMilli == null || unitPricePaise == null) {
                    error.text = getString(R.string.order_invalid_fields)
                    return@setOnClickListener
                }
                dialog.dismiss()
                lines += OrderLineDraft(product.id, quantityMilli, unitPricePaise)
                reviewBusinessOrder(type, party, products, date, deliveryDate, lines, companyId, sessionId)
            }
        }
        dialog.show()
    }

    private fun reviewBusinessOrder(
        type: String,
        party: PosApi.Party,
        products: List<com.example.pos.data.ProductEntity>,
        date: String,
        deliveryDate: String?,
        lines: MutableList<OrderLineDraft>,
        companyId: String?,
        sessionId: String?,
    ) {
        val names = products.associateBy { it.id }
        val summary = buildString {
            append(getString(R.string.order_non_posting_notice))
            lines.forEachIndexed { index, line ->
                append("\n\n${index + 1}. ")
                append(names[line.productId]?.name?.let(::displayName) ?: line.productId)
                append(" Â· ")
                append(java.math.BigDecimal.valueOf(line.quantityMilli, 3).stripTrailingZeros().toPlainString())
                append(" Â· â‚¹")
                append(java.math.BigDecimal.valueOf(line.unitPricePaise, 2).toPlainString())
            }
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("${getString(orderDocumentTitle(type))} Â· ${masterRecordName(party.name)}")
            .setMessage(summary)
            .setNegativeButton(R.string.close, null)
            .setNeutralButton(R.string.order_add_another) {
                    _, _ -> chooseOrderProduct(type, party, products, date, deliveryDate, lines, companyId, sessionId)
            }
            .setPositiveButton(R.string.order_save) {
                    _, _ ->
                val draft = OrderDraftPolicy.validate(
                    orderType = if (isSaleDocumentType(type)) "sale" else type,
                    partyId = party.id,
                    partyType = party.partyType,
                    orderDate = date,
                    deliveryDate = deliveryDate,
                    lines = lines,
                    documentKind = when (type) {
                        "estimate" -> "estimate"
                        "proforma_invoice" -> "proforma_invoice"
                        else -> "order"
                    },
                )
                if (draft == null) Toast.makeText(requireContext(), R.string.order_invalid_fields, Toast.LENGTH_SHORT).show()
                else saveBusinessOrder(draft, java.util.UUID.randomUUID().toString(), companyId, sessionId)
            }
            .show()
    }

    private fun saveBusinessOrder(
        draft: OrderDraft,
        clientRef: String,
        companyId: String?,
        sessionId: String?,
    ) {
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(orderDraftTitle(draft))
            .setMessage(R.string.order_save_failed)
            .setNegativeButton(R.string.close, null)
            .setPositiveButton(R.string.order_save, null)
            .create()
        dialog.setOnShowListener {
            val button = dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
            button.setOnClickListener {
                if (companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId ||
                    !PosApi.signedIn || !PosApi.isAdmin
                ) {
                    dialog.dismiss()
                    return@setOnClickListener
                }
                button.isEnabled = false
                dialog.setMessage(getString(R.string.report_loading_body))
                viewLifecycleOwner.lifecycleScope.launch {
                    val result = withContext(Dispatchers.IO) { PosApi.createBusinessOrder(draft, clientRef) }
                    if (!isAdded) return@launch
                    button.isEnabled = true
                    if (companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId ||
                        !PosApi.signedIn || !PosApi.isAdmin
                    ) {
                        dialog.dismiss()
                        return@launch
                    }
                    when (result) {
                        PosApi.WriteResult.Ok -> {
                            dialog.dismiss()
                            Sections.success(b.pageBody, getString(R.string.order_created))
                        }
                        PosApi.WriteResult.NotSignedIn -> dialog.setMessage(getString(R.string.finance_session_required))
                        PosApi.WriteResult.NetworkError -> dialog.setMessage(getString(R.string.order_save_failed))
                        is PosApi.WriteResult.Rejected -> dialog.setMessage(result.message)
                    }
                }
            }
        }
        dialog.show()
    }

    private fun showOtherIncomeTransactions() {
        if (!PosApi.signedIn || !PosApi.isAdmin) return
        val context = requireContext()
        val pageSize = 100
        val rows = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(12))
        }
        val scroll = androidx.core.widget.NestedScrollView(context).apply {
            configureThinVerticalScrollbar(this)
            addView(rows)
        }
        val refresh = SwipeRefreshLayout(context).apply {
            addView(scroll)
            setColorSchemeColors(MaterialColors.getColor(this, com.google.android.material.R.attr.colorPrimary))
        }
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.report_other_income)
            .setView(refresh)
            .setNeutralButton(R.string.business_other_income_record, null)
            .setPositiveButton(R.string.close, null)
            .create()
        val requestCompanyId = PosApi.currentCompanyId
        val requestSessionId = PosApi.customerLookupSessionId
        var generation = 0L
        var hasMore = false
        var loadingOlder = false
        var cachedFirstPageAtMillis: Long? = null
        var remoteOffset = 0
        var localOffset = 0
        var showingCachedFirstPage = false
        var selectedFrom: String? = null
        var selectedTo: String? = null
        val transactions = mutableListOf<PosApi.OtherIncomeTransaction>()
        lateinit var loadTransactions: () -> Unit
        lateinit var loadOlder: () -> Unit

        suspend fun localTransactions(from: String?, to: String?, offset: Int): List<PosApi.OtherIncomeTransaction> {
            val scope = requestCompanyId?.takeIf(String::isNotBlank) ?: return emptyList()
            return try {
                PosDb.get(context).dao().localOtherIncomeDocuments(scope, from, to, limit = pageSize, offset = offset).map { row ->
                    PosApi.OtherIncomeTransaction(
                        id = row.postedAtMillis,
                        amountPaise = row.amountPaise,
                        mode = row.mode,
                        date = row.date,
                        narration = row.narration,
                        clientRef = row.clientRef,
                        itemName = row.itemName,
                        categoryName = row.categoryName,
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                emptyList()
            }
        }

        fun mergeTransactions(remote: List<PosApi.OtherIncomeTransaction>, local: List<PosApi.OtherIncomeTransaction>) {
            transactions.clear()
            transactions.addAll((remote + local).distinctBy { it.clientRef }
                .sortedWith(compareByDescending<PosApi.OtherIncomeTransaction> { it.date }.thenByDescending { it.id }))
        }

        fun pickerDate(millis: Long): String = java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
            timeZone = java.util.TimeZone.getTimeZone("UTC")
        }.format(java.util.Date(millis))

        fun showDateRangePicker() {
            val picker = com.google.android.material.datepicker.MaterialDatePicker.Builder.dateRangePicker()
                .setTitleText(R.string.business_other_income_date_range)
                .build()
            picker.addOnPositiveButtonClickListener { range ->
                selectedFrom = pickerDate(range.first)
                selectedTo = pickerDate(range.second)
                loadTransactions()
            }
            picker.show(parentFragmentManager, "other-income-date-range")
        }

        fun showMessage(message: Int, retry: Boolean = false) {
            rows.removeAllViews()
            if (message == R.string.business_other_income_loading) {
                Sections.loading(rows, getString(R.string.report_other_income), getString(message))
            } else {
                Sections.empty(rows, R.drawable.ic_cloud, getString(R.string.report_other_income), getString(message))
            }
            if (retry) {
                Sections.row(
                    rows,
                    R.drawable.ic_cloud,
                    getString(R.string.company_users_retry),
                    onClick = { loadTransactions.invoke() },
                )
            }
        }

        fun renderTransactions() {
            rows.removeAllViews()
            val selectedRange = if (selectedFrom != null && selectedTo != null) {
                "${IndianDatePolicy.display(selectedFrom!!)} â€“ ${IndianDatePolicy.display(selectedTo!!)}"
            } else {
                getString(R.string.business_other_income_all_dates)
            }
            rows.addView(com.google.android.material.button.MaterialButton(context).apply {
                text = selectedRange
                setOnClickListener { showDateRangePicker() }
            }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(8) })
            cachedFirstPageAtMillis?.let { cachedAt ->
                val capturedAt = java.text.SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault())
                    .format(java.util.Date(cachedAt))
                rows.addView(TextView(context).apply {
                    setText(getString(R.string.business_other_income_saved_snapshot, capturedAt))
                    setTextColor(ContextCompat.getColor(context, R.color.color_text_secondary))
                    textSize = 12f
                    setPadding(dp(12), dp(4), dp(12), dp(8))
                })
            }
            if (selectedFrom != null || selectedTo != null) {
                rows.addView(com.google.android.material.button.MaterialButton(context).apply {
                    setText(R.string.business_other_income_clear_date_filter)
                    setOnClickListener {
                        selectedFrom = null
                        selectedTo = null
                        loadTransactions()
                    }
                }, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = dp(8) })
            }
            if (transactions.isNotEmpty()) {
                rows.addView(com.google.android.material.button.MaterialButton(context).apply {
                    setText(R.string.business_other_income_export)
                    setOnClickListener {
                        MaterialAlertDialogBuilder(context)
                            .setTitle(R.string.business_other_income_export)
                            .setItems(arrayOf(
                                getString(R.string.business_other_income_export_csv),
                                getString(R.string.business_other_income_export_pdf),
                            )) { _, which ->
                                if (which == 0) {
                                    ReportRenderer.shareCsvContent(
                                        context,
                                        "other-income",
                                        getString(R.string.business_other_income_export_csv),
                                        OtherIncomeCsv.render(transactions),
                                    )
                                } else {
                                    ReportRenderer.shareOtherIncomePdf(
                                        context,
                                        transactions,
                                        if (selectedFrom != null && selectedTo != null) {
                                            ReportPeriod.Range(selectedFrom!!, selectedTo!!)
                                        } else null,
                                        companyProfile?.legalName?.let(::displayName),
                                    )
                                }
                            }
                            .setNegativeButton(R.string.close, null)
                            .show()
                    }
                }, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = dp(8) })
            }
            if (transactions.isEmpty()) {
                Sections.empty(
                    rows,
                    R.drawable.ic_nav_books,
                    getString(R.string.business_other_income_empty_title),
                    getString(R.string.business_other_income_empty_body),
                )
            } else {
                transactions.forEach { transaction ->
                    val subtitle = transaction.narration.ifBlank { VoucherReferenceDisplayPolicy.reference(transaction.clientRef).orEmpty() }
                    Sections.row(
                        rows,
                        R.drawable.ic_nav_books,
                        "${IndianDatePolicy.display(transaction.date)} Â· ${displayName(transaction.mode)}",
                        subtitle,
                        IndianNumberPolicy.currencyFromPaise(transaction.amountPaise),
                    )
                }
            }
            if (hasMore) {
                Sections.row(
                    rows,
                    R.drawable.ic_nav_books,
                    getString(R.string.business_other_income_load_older),
                    onClick = { loadOlder() },
                )
            }
        }

        loadTransactions = {
            loadingOlder = false
            remoteOffset = 0
            localOffset = 0
            transactions.clear()
            hasMore = false
            showingCachedFirstPage = false
            val request = ++generation
            showMessage(R.string.business_other_income_loading)
            refresh.isRefreshing = true
            viewLifecycleOwner.lifecycleScope.launch {
                try {
                    val firstPage = withContext(Dispatchers.IO) {
                        PosApi.fetchOtherIncomeTransactions(
                            limit = pageSize,
                            offset = 0,
                            from = selectedFrom,
                            to = selectedTo,
                        )
                    }
                    val cacheKey = OtherIncomeHistorySnapshotPolicy.cacheKey(selectedFrom, selectedTo)
                    val cachedSnapshot = withContext(Dispatchers.IO) {
                        val scope = requestCompanyId?.takeIf(String::isNotBlank)
                        if (scope == null) null else try {
                            PosDb.get(context).dao().reportSnapshot(scope, cacheKey)
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Exception) {
                            null
                        }
                    }
                    val localPage = withContext(Dispatchers.IO) { localTransactions(selectedFrom, selectedTo, localOffset) }
                    if (!isAdded || !dialog.isShowing || request != generation) return@launch
                    if (!CustomerLookupPolicy.isCurrentScope(
                            requestCompanyId,
                            requestSessionId,
                            PosApi.currentCompanyId,
                            PosApi.customerLookupSessionId,
                        ) || !PosApi.isAdmin
                    ) {
                        dialog.dismiss()
                    } else {
                        val remoteRows = OtherIncomeHistorySnapshotPolicy.select(
                            firstPage,
                            cachedSnapshot?.payload,
                            cachedSnapshot?.cachedAtMillis,
                            System.currentTimeMillis(),
                        )
                        if (firstPage != null) {
                            val scope = requestCompanyId?.takeIf(String::isNotBlank)
                            if (scope != null) withContext(Dispatchers.IO) {
                                try {
                                    ReportSnapshotStore.write(context, scope, cacheKey, OtherIncomeHistorySnapshotPolicy.encode(firstPage))
                                } catch (error: CancellationException) {
                                    throw error
                                } catch (_: Exception) {
                                    Unit
                                }
                            }
                        }
                        if (remoteRows == null && localPage.isEmpty()) {
                        showMessage(R.string.business_other_income_error, retry = true)
                        } else {
                            showingCachedFirstPage = firstPage == null
                            cachedFirstPageAtMillis = cachedSnapshot?.cachedAtMillis.takeIf { showingCachedFirstPage }
                            remoteOffset = if (showingCachedFirstPage) 0 else remoteRows.orEmpty().size
                            localOffset = localPage.size
                            hasMore = !showingCachedFirstPage &&
                                (remoteRows.orEmpty().size == pageSize || localPage.size == pageSize)
                            mergeTransactions(remoteRows.orEmpty(), localPage)
                            renderTransactions()
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    if (isAdded && dialog.isShowing && request == generation) {
                        if (requestCompanyId != PosApi.currentCompanyId ||
                            requestSessionId != PosApi.customerLookupSessionId || !PosApi.isAdmin
                        ) {
                            dialog.dismiss()
                        } else {
                            showMessage(R.string.business_other_income_error, retry = true)
                        }
                    }
                } finally {
                    if (request == generation) refresh.isRefreshing = false
                }
            }
        }

        loadOlder = {
            if (hasMore && !loadingOlder) {
                loadingOlder = true
                val request = ++generation
                refresh.isRefreshing = true
                viewLifecycleOwner.lifecycleScope.launch {
                    try {
                        val (page, localPage) = withContext(Dispatchers.IO) {
                            val remote = PosApi.fetchOtherIncomeTransactions(
                                limit = pageSize, offset = remoteOffset, from = selectedFrom, to = selectedTo,
                            )
                            val local = localTransactions(selectedFrom, selectedTo, localOffset)
                            remote to local
                        }
                        if (!isAdded || !dialog.isShowing || request != generation) return@launch
                        if (requestCompanyId != PosApi.currentCompanyId ||
                            requestSessionId != PosApi.customerLookupSessionId || !PosApi.isAdmin
                        ) {
                            dialog.dismiss()
                        } else if (page == null && localPage.isEmpty()) {
                            com.google.android.material.snackbar.Snackbar.make(
                                rows,
                                R.string.business_other_income_error,
                                com.google.android.material.snackbar.Snackbar.LENGTH_INDEFINITE,
                            ).setAction(R.string.company_users_retry) { loadOlder() }.show()
                        } else {
                            val remoteRows = page.orEmpty()
                            hasMore = remoteRows.size == pageSize || localPage.size == pageSize
                            remoteOffset += remoteRows.size
                            localOffset += localPage.size
                            val currentRefs = transactions.mapTo(mutableSetOf()) { it.clientRef }
                            transactions.addAll((remoteRows + localPage).filterNot { it.clientRef in currentRefs })
                            transactions.sortWith(compareByDescending<PosApi.OtherIncomeTransaction> { it.date }.thenByDescending { it.id })
                            renderTransactions()
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        if (isAdded && dialog.isShowing && request == generation) {
                            if (requestCompanyId != PosApi.currentCompanyId ||
                                requestSessionId != PosApi.customerLookupSessionId || !PosApi.isAdmin
                            ) {
                                dialog.dismiss()
                            } else {
                                com.google.android.material.snackbar.Snackbar.make(
                                    rows,
                                    R.string.business_other_income_error,
                                    com.google.android.material.snackbar.Snackbar.LENGTH_INDEFINITE,
                                ).setAction(R.string.company_users_retry) { loadOlder() }.show()
                            }
                        }
                    } finally {
                        loadingOlder = false
                        if (request == generation) refresh.isRefreshing = false
                    }
                }
            }
        }

        refresh.setOnRefreshListener { loadTransactions() }
        dialog.setOnShowListener {
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                showRecordOtherIncomeDialog {
                    if (isAdded && requestCompanyId == PosApi.currentCompanyId &&
                        requestSessionId == PosApi.customerLookupSessionId
                    ) loadTransactions()
                }
            }
        }
        dialog.show()
        loadTransactions()
    }

    private fun showRecordOtherIncomeDialog(onRecorded: () -> Unit) {
        if (!PosApi.signedIn || !PosApi.isAdmin) return
        val form = financeForm()
        val amount = financeInput(
            form,
            getString(R.string.business_other_income_amount),
            InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL,
        )
        val date = financeInput(
            form,
            getString(R.string.business_other_income_date),
            InputType.TYPE_CLASS_DATETIME or InputType.TYPE_DATETIME_VARIATION_DATE,
        ).apply { setText(currentIsoDate()) }
        val itemPicker = Spinner(requireContext()).apply {
            adapter = ArrayAdapter(
                requireContext(),
                android.R.layout.simple_spinner_dropdown_item,
                listOf(getString(R.string.other_income_no_item)),
            )
            isEnabled = false
        }
        form.addView(TextView(requireContext()).apply {
            text = getString(R.string.other_income_item)
            textSize = 14f
            setPadding(0, 12, 0, 0)
            setTextColor(ContextCompat.getColor(context, R.color.color_text_secondary))
        })
        form.addView(itemPicker)
        val retryItems = com.google.android.material.button.MaterialButton(requireContext()).apply {
            setText(R.string.company_users_retry)
            visibility = View.GONE
        }
        form.addView(retryItems)
        val itemLoadError = financeError(form)
        val category = financeInput(
            form,
            getString(R.string.business_other_income_category),
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES,
        ).apply { filters = arrayOf(InputFilter.LengthFilter(100)) }
        val mode = financeModeSpinner(form)
        val chequeFields = financeChequeFields(form, mode)
        val narration = financeInput(
            form,
            getString(R.string.business_other_income_entry_narration),
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE,
        )
        narration.filters = arrayOf(InputFilter.LengthFilter(500))
        val error = financeError(form)
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.business_other_income_record)
            .setView(androidx.core.widget.NestedScrollView(requireContext()).apply { addView(form) })
            .setNegativeButton(R.string.close, null)
            .setPositiveButton(R.string.finance_create_transaction, null)
            .create()
        val requestCompanyId = PosApi.currentCompanyId
        val requestSessionId = PosApi.customerLookupSessionId
        val clientRef = java.util.UUID.randomUUID().toString()
        var itemOptions: List<com.example.pos.data.ProductEntity> = emptyList()
        fun loadItems() = loadOptionalFinanceItems(
            dialog = dialog,
            requestCompanyId = requestCompanyId,
            requestSessionId = requestSessionId,
            itemPicker = itemPicker,
            retryButton = retryItems,
            errorView = itemLoadError,
            unavailableMessage = R.string.other_income_items_unavailable,
            emptyItemLabel = getString(R.string.other_income_no_item),
            onLoaded = { itemOptions = it },
        )
        retryItems.setOnClickListener { loadItems() }
        dialog.setOnShowListener {
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val paise = parseFinancePaise(amount.text?.toString().orEmpty())
                val chequeIssue = financeChequeError(mode, chequeFields)
                val issue = when {
                    paise == null -> getString(R.string.finance_error_amount)
                    !isIsoDate(date.text?.toString().orEmpty()) -> getString(R.string.finance_error_date)
                    chequeIssue != null -> getString(chequeIssue)
                    else -> null
                }
                if (issue != null) { error.text = issue; return@setOnClickListener }
                val button = dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
                button.isEnabled = false
                viewLifecycleOwner.lifecycleScope.launch {
                    val appContext = requireContext().applicationContext
                    val userId = PosApi.currentSessionUserId
                    val selectedItem = itemOptions.getOrNull(itemPicker.selectedItemPosition - 1)
                    val txnDate = date.text.toString()
                    val txnMode = financeModeWire(mode)
                    val txnNarration = narration.text?.toString().orEmpty()
                    val cheque = financeChequeDetails(mode, chequeFields)
                    val categoryName = category.text?.toString()?.trim()?.takeIf(String::isNotEmpty)
                    val result = withContext(Dispatchers.IO) {
                        val useLocalLedger = userId != null && requestCompanyId != null &&
                            OfflineDeviceKeyStore(appContext).isApprovedPrimaryWriter(requestCompanyId, userId)
                        if (!useLocalLedger) {
                            PosApi.recordOtherIncome(
                                paise!!,
                                txnDate,
                                txnMode,
                                txnNarration,
                                clientRef,
                                cheque,
                                selectedItem?.id,
                                categoryName,
                            )
                        } else {
                            val scope = requireNotNull(requestCompanyId)
                            val actor = requireNotNull(userId)
                            val db = PosDb.get(appContext)
                            if (db.dao().localBootstrapState(scope)?.ready != true) {
                                PosApi.WriteResult.Rejected(409, "Complete company setup is required before local posting")
                            } else {
                                try {
                                    LocalLedgerRepository(db).postOtherIncome(
                                        LocalOtherIncomeDraft(
                                            scope = scope,
                                            clientRef = clientRef,
                                            amountPaise = paise!!,
                                            date = txnDate,
                                            mode = txnMode,
                                            narration = txnNarration,
                                            actorUserId = actor,
                                            itemId = selectedItem?.id,
                                            itemName = selectedItem?.name,
                                            categoryName = categoryName,
                                            cheque = cheque,
                                            postedAtMillis = System.currentTimeMillis(),
                                        ),
                                    )
                                    PosApi.WriteResult.Ok
                                } catch (error: IllegalArgumentException) {
                                    PosApi.WriteResult.Rejected(400, error.message ?: "Other income is invalid")
                                } catch (error: IllegalStateException) {
                                    PosApi.WriteResult.Rejected(409, error.message ?: "Other income could not be posted")
                                }
                            }
                        }
                    }
                    if (!isAdded) return@launch
                    button.isEnabled = true
                    if (requestCompanyId != PosApi.currentCompanyId ||
                        requestSessionId != PosApi.customerLookupSessionId || !PosApi.signedIn || !PosApi.isAdmin
                    ) {
                        dialog.dismiss()
                        return@launch
                    }
                    when (result) {
                        PosApi.WriteResult.Ok -> {
                            dialog.dismiss()
                            Sections.success(b.pageBody, getString(R.string.business_other_income_recorded))
                            onRecorded()
                        }
                        PosApi.WriteResult.NotSignedIn -> error.text = getString(R.string.finance_session_required)
                        PosApi.WriteResult.NetworkError -> error.text = getString(R.string.parties_network_error)
                        is PosApi.WriteResult.Rejected -> error.text = result.message
                    }
                }
            }
            loadItems()
        }
        dialog.show()
    }

    private fun showExpenseCategories() {
        if (!PosApi.signedIn || !PosApi.isAdmin) return
        val appContext = requireContext().applicationContext
        showAdminReadOnlyList(
            titleRes = R.string.expense_categories_title,
            loadingRes = R.string.expense_categories_loading,
            errorRes = R.string.expense_categories_error,
            emptyTitleRes = R.string.expense_categories_empty_title,
            emptyBodyRes = R.string.expense_categories_empty_body,
            fetch = {
                val scope = PosApi.customerCacheScope
                val remote = PosApi.fetchExpenseCategories()
                if (remote != null && scope != null && scope == PosApi.customerCacheScope) {
                    ReportSnapshotStore.write(
                        appContext,
                        scope,
                        ExpenseCategorySnapshotPolicy.CACHE_KEY,
                        ExpenseCategorySnapshotPolicy.encode(remote),
                    )
                }
                val cached = if (remote == null && scope != null) {
                    ReportSnapshotStore.read(
                        appContext,
                        scope,
                        ExpenseCategorySnapshotPolicy.CACHE_KEY,
                    )
                } else null
                ExpenseCategorySnapshotPolicy.select(
                    remote = remote,
                    cachedPayload = cached?.payload,
                    cachedAtMillis = cached?.cachedAtMillis,
                    nowMillis = System.currentTimeMillis(),
                )
            },
        ) { parent, category ->
            val details = getString(
                if (category.active) R.string.expense_category_active else R.string.expense_category_inactive,
            ) + " Â· ${category.accountCode}"
            Sections.row(parent, R.drawable.ic_nav_books, displayName(category.name), details) {
                showExpenseCategoryActions(category)
            }
        }
    }

    private fun showExpenseCategoryActions(category: PosApi.ExpenseCategory) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(displayName(category.name))
            .setItems(arrayOf(
                getString(R.string.expense_category_record),
                getString(R.string.expense_category_transactions_title),
            )) { _, which ->
                if (which == 0) showRecordExpenseDialog(category)
                else showExpenseCategoryTransactions(category)
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun showExpenseCategoryTransactions(category: PosApi.ExpenseCategory) {
        if (!PosApi.signedIn || !PosApi.isAdmin) return
        val appContext = requireContext().applicationContext
        showAdminReadOnlyList(
            titleRes = R.string.expense_category_transactions_title,
            loadingRes = R.string.expense_category_transactions_loading,
            errorRes = R.string.expense_category_transactions_error,
            emptyTitleRes = R.string.expense_category_transactions_empty_title,
            emptyBodyRes = R.string.expense_category_transactions_empty_body,
            fetch = {
                val companyId = PosApi.currentCompanyId
                val userId = PosApi.currentSessionUserId
                val localWriter = companyId != null && userId != null &&
                    OfflineDeviceKeyStore(appContext).isApprovedPrimaryWriter(companyId, userId)
                val local = if (localWriter) PosDb.get(appContext).dao()
                    .localExpenseDocuments(companyId!!, category.id)
                    .mapIndexed { index, row ->
                        PosApi.ExpenseTransaction(
                            id = -(index + 1L), amountPaise = row.amountPaise, mode = row.mode,
                            date = row.date, narration = row.narration, clientRef = row.clientRef, itemName = row.itemName,
                        )
                    } else emptyList()
                val remote = PosApi.fetchExpenseTransactions(category.id)
                if (remote == null && localWriter) local
                else remote?.let { rows -> (local + rows).distinctBy { it.clientRef } }
            },
        ) { transactionRows, transaction ->
            val subtitle = listOfNotNull(
                transaction.narration.ifBlank { VoucherReferenceDisplayPolicy.reference(transaction.clientRef).orEmpty() },
                transaction.itemName?.let { getString(R.string.expense_transaction_item_value, it) },
            ).joinToString(" Â· ")
            Sections.row(
                transactionRows,
                R.drawable.ic_nav_books,
                "${IndianDatePolicy.display(transaction.date)} Â· ${displayName(transaction.mode)}",
                subtitle,
                IndianNumberPolicy.currencyFromPaise(transaction.amountPaise),
            )
        }
    }

    private fun showRecordExpenseDialog(category: PosApi.ExpenseCategory) {
        if (!PosApi.signedIn || !PosApi.isAdmin || !category.active) return
        val form = financeForm()
        val amount = financeInput(
            form,
            getString(R.string.expense_transaction_amount),
            InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL,
        )
        val date = financeInput(
            form,
            getString(R.string.expense_transaction_date),
            InputType.TYPE_CLASS_DATETIME or InputType.TYPE_DATETIME_VARIATION_DATE,
        ).apply { setText(currentIsoDate()) }
        val itemPicker = Spinner(requireContext()).apply {
            adapter = ArrayAdapter(
                requireContext(),
                android.R.layout.simple_spinner_dropdown_item,
                listOf(getString(R.string.expense_transaction_no_item)),
            )
            isEnabled = false
        }
        form.addView(TextView(requireContext()).apply {
            text = getString(R.string.expense_transaction_item)
            textSize = 14f
            setPadding(0, 12, 0, 0)
            setTextColor(ContextCompat.getColor(context, R.color.color_text_secondary))
        })
        form.addView(itemPicker)
        val retryItems = com.google.android.material.button.MaterialButton(requireContext()).apply {
            setText(R.string.company_users_retry)
            visibility = View.GONE
        }
        form.addView(retryItems)
        val itemLoadError = financeError(form)
        val mode = financeModeSpinner(form)
        val chequeFields = financeChequeFields(form, mode)
        val narration = financeInput(
            form,
            getString(R.string.expense_transaction_narration),
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE,
        )
        narration.filters = arrayOf(InputFilter.LengthFilter(500))
        val error = financeError(form)
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.expense_category_record)
            .setView(androidx.core.widget.NestedScrollView(requireContext()).apply { addView(form) })
            .setNegativeButton(R.string.close, null)
            .setPositiveButton(R.string.finance_create_transaction, null)
            .create()
        val requestCompanyId = PosApi.currentCompanyId
        val requestSessionId = PosApi.customerLookupSessionId
        val clientRef = java.util.UUID.randomUUID().toString()
        var itemOptions: List<com.example.pos.data.ProductEntity> = emptyList()
        fun loadItems() = loadOptionalFinanceItems(
            dialog = dialog,
            requestCompanyId = requestCompanyId,
            requestSessionId = requestSessionId,
            itemPicker = itemPicker,
            retryButton = retryItems,
            errorView = itemLoadError,
            unavailableMessage = R.string.expense_transaction_items_unavailable,
            emptyItemLabel = getString(R.string.expense_transaction_no_item),
            onLoaded = { itemOptions = it },
        )
        retryItems.setOnClickListener { loadItems() }
        dialog.setOnShowListener {
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val paise = parseFinancePaise(amount.text?.toString().orEmpty())
                val chequeIssue = financeChequeError(mode, chequeFields)
                val issue = when {
                    paise == null -> getString(R.string.finance_error_amount)
                    !isIsoDate(date.text?.toString().orEmpty()) -> getString(R.string.finance_error_date)
                    chequeIssue != null -> getString(chequeIssue)
                    else -> null
                }
                if (issue != null) { error.text = issue; return@setOnClickListener }
                val button = dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
                button.isEnabled = false
                viewLifecycleOwner.lifecycleScope.launch {
                    val appContext = requireContext().applicationContext
                    val userId = PosApi.currentSessionUserId
                    val selectedItem = itemOptions.getOrNull(itemPicker.selectedItemPosition - 1)
                    val txnDate = date.text.toString()
                    val txnMode = financeModeWire(mode)
                    val txnNarration = narration.text?.toString().orEmpty()
                    val cheque = financeChequeDetails(mode, chequeFields)
                    val result = withContext(Dispatchers.IO) {
                        val localWriter = userId != null && requestCompanyId != null &&
                            OfflineDeviceKeyStore(appContext).isApprovedPrimaryWriter(requestCompanyId, userId)
                        if (!localWriter) {
                            PosApi.recordExpenseTransaction(
                                category.id, paise!!, txnDate, txnMode, txnNarration, clientRef,
                                cheque, selectedItem?.id,
                            )
                        } else {
                            val scope = requireNotNull(requestCompanyId)
                            val actor = requireNotNull(userId)
                            val db = PosDb.get(appContext)
                            val categorySnapshot = db.dao().reportSnapshot(scope, ExpenseCategorySnapshotPolicy.CACHE_KEY)
                            if (!ExpenseCategorySnapshotPolicy.allowsLocalPost(
                                    category,
                                    categorySnapshot?.payload,
                                    categorySnapshot?.cachedAtMillis,
                                    System.currentTimeMillis(),
                                )
                            ) {
                                PosApi.WriteResult.Rejected(
                                    409,
                                    appContext.getString(R.string.expense_category_snapshot_expired),
                                )
                            } else if (db.dao().localBootstrapState(scope)?.ready != true) {
                                PosApi.WriteResult.Rejected(409, "Complete company setup is required before local posting")
                            } else {
                                try {
                                    LocalLedgerRepository(db).postExpense(
                                        LocalExpenseDraft(
                                            scope = scope, clientRef = clientRef, amountPaise = paise!!,
                                            date = txnDate, mode = txnMode, narration = txnNarration,
                                            actorUserId = actor, categoryId = category.id,
                                            categoryAccountCode = category.accountCode, categoryName = category.name,
                                            itemId = selectedItem?.id, itemName = selectedItem?.name,
                                            cheque = cheque, postedAtMillis = System.currentTimeMillis(),
                                        ),
                                    )
                                    PosApi.WriteResult.Ok
                                } catch (failure: IllegalArgumentException) {
                                    PosApi.WriteResult.Rejected(400, failure.message ?: "Expense is invalid")
                                } catch (failure: IllegalStateException) {
                                    PosApi.WriteResult.Rejected(409, failure.message ?: "Expense could not be posted")
                                }
                            }
                        }
                    }
                    if (!isAdded) return@launch
                    button.isEnabled = true
                    if (requestCompanyId != PosApi.currentCompanyId ||
                        requestSessionId != PosApi.customerLookupSessionId || !PosApi.signedIn || !PosApi.isAdmin
                    ) {
                        dialog.dismiss()
                        return@launch
                    }
                    when (result) {
                        PosApi.WriteResult.Ok -> {
                            dialog.dismiss()
                            Sections.success(b.pageBody, getString(R.string.expense_transaction_recorded))
                            showExpenseCategoryTransactions(category)
                        }
                        PosApi.WriteResult.NotSignedIn -> error.text = getString(R.string.finance_session_required)
                        PosApi.WriteResult.NetworkError -> error.text = getString(R.string.parties_network_error)
                        is PosApi.WriteResult.Rejected -> error.text = result.message
                    }
                }
            }
            loadItems()
        }
        dialog.show()
    }

    private fun showStockLocations() {
        if (!PosApi.signedIn) return
        val context = requireContext()
        val rows = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(12))
        }
        val scroll = androidx.core.widget.NestedScrollView(context).apply {
            configureThinVerticalScrollbar(this)
            addView(rows)
        }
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
            if (message == R.string.godown_management_loading) {
                Sections.loading(rows, getString(R.string.godown_management_title), getString(message))
            } else {
                Sections.empty(rows, R.drawable.ic_nav_stock, getString(R.string.godown_management_title), getString(message))
            }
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
                        dialog.dismiss()
                        return@launch
                    } else if (locations == null) {
                        showMessage(R.string.godown_management_error, retry = true)
                    } else {
                        renderLocations(locations)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    if (isAdded && dialog.isShowing && request == generation) {
                        if (requestCompanyId != PosApi.currentCompanyId ||
                            requestSessionId != PosApi.customerLookupSessionId || !PosApi.signedIn
                        ) {
                            dialog.dismiss()
                        } else {
                            showMessage(R.string.godown_management_error, retry = true)
                        }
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
        val scroll = androidx.core.widget.NestedScrollView(context).apply {
            configureThinVerticalScrollbar(this)
            addView(rows)
        }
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
        val requestCompanyId = PosApi.currentCompanyId
        val requestSessionId = PosApi.customerLookupSessionId
        lateinit var loadCompanies: () -> Unit
        fun showMessage(message: Int, retry: Boolean = false) {
            rows.removeAllViews()
            if (message == R.string.firm_switch_loading) {
                Sections.loading(rows, getString(R.string.firm_switch_title), getString(message))
            } else {
                Sections.empty(rows, R.drawable.ic_cloud, getString(R.string.firm_switch_title), getString(message))
            }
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
                    "$companyLabel Â· ${getString(R.string.firm_switch_current)}"
                } else {
                    companyLabel
                }
                val subtitle = listOfNotNull(
                    company.companyCode?.takeIf(String::isNotBlank),
                    company.username.takeIf(String::isNotBlank),
                ).joinToString(" Â· ")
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
                    if (requestCompanyId != PosApi.currentCompanyId ||
                        requestSessionId != PosApi.customerLookupSessionId || !PosApi.signedIn
                    ) {
                        dialog.dismiss()
                    } else if (companies == null) {
                        showMessage(R.string.firm_switch_load_failed, retry = true)
                    } else {
                        renderCompanies(companies)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    if (isAdded && dialog.isShowing && request == generation) {
                        if (requestCompanyId != PosApi.currentCompanyId ||
                            requestSessionId != PosApi.customerLookupSessionId || !PosApi.signedIn
                        ) {
                            dialog.dismiss()
                        } else {
                            showMessage(R.string.firm_switch_load_failed, retry = true)
                        }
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
                    .setMessage(getString(R.string.firm_switch_failed, "Server Rejected The Switch"))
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
        if (!PosApi.signedIn) return
        if (!PosApi.isAdmin) {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle("Transaction Settings")
                .setMessage("Admin access is required to change company transaction settings.")
                .setPositiveButton(R.string.close, null)
                .show()
            return
        }
        val dialog = android.app.Dialog(requireContext())
        val root = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ContextCompat.getColor(context, R.color.color_surface_base))
        }
        val header = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(8))
        }
        val close = ImageView(requireContext()).apply {
            setImageResource(R.drawable.ic_arrow_back)
            contentDescription = getString(R.string.close)
            imageTintList = android.content.res.ColorStateList.valueOf(
                ContextCompat.getColor(context, R.color.color_text_primary),
            )
            setOnClickListener { dialog.dismiss() }
        }
        header.addView(close, LinearLayout.LayoutParams(dp(44), dp(48)))
        header.addView(TextView(requireContext()).apply {
            text = "Transaction settings"
            setTextAppearance(R.style.TextAppearance_Hisab_SectionTitle)
            setPadding(dp(8), 0, 0, 0)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(header)

        val status = TextView(requireContext()).apply {
            text = "Loading company settingsâ€¦"
            setTextAppearance(R.style.TextAppearance_Hisab_Label)
            setPadding(dp(20), dp(4), dp(20), dp(8))
        }
        root.addView(status)
        val body = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(16))
        }
        val scroll = androidx.core.widget.NestedScrollView(requireContext()).apply {
            isFillViewport = true
            addView(body)
        }
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val footer = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(8))
            setBackgroundColor(ContextCompat.getColor(context, R.color.color_surface_container))
        }
        footer.addView(TextView(requireContext()).apply {
            text = "Changes save immediately"
            setTextAppearance(R.style.TextAppearance_Hisab_Label)
            setTextColor(ContextCompat.getColor(context, R.color.color_text_secondary))
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        footer.addView(com.google.android.material.button.MaterialButton(requireContext()).apply {
            text = "Close settings"
            setOnClickListener { dialog.dismiss() }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)))
        root.addView(footer)

        val companyId = PosApi.currentCompanyId
        val sessionId = PosApi.customerLookupSessionId
        var shop: PosApi.Shop? = null
        val valueViews = mutableMapOf<String, TextView>()
        val rows = mutableMapOf<String, View>()
        val switches = mutableMapOf<TransactionSettingsCatalog.Behavior, MutableList<com.google.android.material.switchmaterial.SwitchMaterial>>()

        fun settingValue(behavior: TransactionSettingsCatalog.Behavior, current: PosApi.Shop?): Boolean? = when (behavior) {
            TransactionSettingsCatalog.Behavior.ROUND_OFF -> current?.roundOff
            TransactionSettingsCatalog.Behavior.PURCHASE_PRICE -> current?.displayPurchasePrice
            TransactionSettingsCatalog.Behavior.BARCODE_SCANNING -> current?.barcodeScanningEnabled
            TransactionSettingsCatalog.Behavior.PRINT_TIME -> current?.printTimeOnInvoices
            TransactionSettingsCatalog.Behavior.BILL_FOOTER_ENABLED -> current?.billFooterEnabled
            TransactionSettingsCatalog.Behavior.CASH_SALE_DEFAULT -> current?.cashSaleDefault
            TransactionSettingsCatalog.Behavior.INVOICE_PREVIEW -> current?.invoicePreviewEnabled
            TransactionSettingsCatalog.Behavior.BILLING_NAME -> current?.printPartyNameOnInvoices
            TransactionSettingsCatalog.Behavior.ADD_TIME -> current?.addTimeOnTransactions
            TransactionSettingsCatalog.Behavior.LAST_FIVE_PRICES -> current?.showLastFiveSalePrices
            TransactionSettingsCatalog.Behavior.PAYMENT_TERMS -> current?.paymentTermsEnabled
            TransactionSettingsCatalog.Behavior.CUSTOMER_PO_DETAILS -> current?.customerPoDetailsEnabled
            TransactionSettingsCatalog.Behavior.ADDITIONAL_DETAILS -> current?.additionalDetailsEnabled
            TransactionSettingsCatalog.Behavior.TRANSPORTATION_DETAILS -> current?.transportationDetailsEnabled
            TransactionSettingsCatalog.Behavior.STATE_OF_SUPPLY -> current?.printPlaceOfSupplyEnabled
            TransactionSettingsCatalog.Behavior.EWAY_BILL_NUMBER -> current?.ewayBillNumberEnabled
            TransactionSettingsCatalog.Behavior.TRANSACTION_DISCOUNT -> current?.transactionDiscountEnabled
            TransactionSettingsCatalog.Behavior.SHOW_PROFIT -> current?.showProfitWhileSelling
            TransactionSettingsCatalog.Behavior.DISCOUNT_DURING_PAYMENT -> current?.discountDuringPaymentEnabled
            TransactionSettingsCatalog.Behavior.LINK_PAYMENTS_TO_INVOICES -> current?.linkPaymentsToInvoicesEnabled
            else -> null
        }

        val booleanBehaviors = setOf(
            TransactionSettingsCatalog.Behavior.ROUND_OFF,
            TransactionSettingsCatalog.Behavior.PURCHASE_PRICE,
            TransactionSettingsCatalog.Behavior.BARCODE_SCANNING,
            TransactionSettingsCatalog.Behavior.PRINT_TIME,
            TransactionSettingsCatalog.Behavior.BILL_FOOTER_ENABLED,
            TransactionSettingsCatalog.Behavior.CASH_SALE_DEFAULT,
            TransactionSettingsCatalog.Behavior.INVOICE_PREVIEW,
            TransactionSettingsCatalog.Behavior.BILLING_NAME,
            TransactionSettingsCatalog.Behavior.ADD_TIME,
            TransactionSettingsCatalog.Behavior.LAST_FIVE_PRICES,
            TransactionSettingsCatalog.Behavior.PAYMENT_TERMS,
            TransactionSettingsCatalog.Behavior.CUSTOMER_PO_DETAILS,
            TransactionSettingsCatalog.Behavior.ADDITIONAL_DETAILS,
            TransactionSettingsCatalog.Behavior.TRANSPORTATION_DETAILS,
            TransactionSettingsCatalog.Behavior.STATE_OF_SUPPLY,
            TransactionSettingsCatalog.Behavior.EWAY_BILL_NUMBER,
            TransactionSettingsCatalog.Behavior.TRANSACTION_DISCOUNT,
            TransactionSettingsCatalog.Behavior.SHOW_PROFIT,
            TransactionSettingsCatalog.Behavior.DISCOUNT_DURING_PAYMENT,
            TransactionSettingsCatalog.Behavior.LINK_PAYMENTS_TO_INVOICES,
        )

        fun addSwitch(parent: LinearLayout, behavior: TransactionSettingsCatalog.Behavior, label: String) {
            val control = com.google.android.material.switchmaterial.SwitchMaterial(requireContext()).apply {
                contentDescription = label
                isChecked = settingValue(behavior, shop) ?: false
                isEnabled = shop != null
                setUseMaterialThemeColors(true)
                minWidth = dp(48)
                minHeight = dp(48)
                setOnClickListener {
                    isChecked = settingValue(behavior, shop) ?: false
                    rows.values.firstOrNull { (it.tag as? TransactionSettingsCatalog.Option)?.behavior == behavior }
                        ?.performClick()
                }
            }
            switches.getOrPut(behavior) { mutableListOf() }.add(control)
            parent.addView(control, LinearLayout.LayoutParams(dp(52), dp(48)))
        }

        val overview = MaterialCardView(requireContext()).apply {
            radius = dp(16).toFloat()
            cardElevation = 0f
            strokeWidth = dp(1)
            setStrokeColor(ContextCompat.getColor(context, R.color.color_border))
            setCardBackgroundColor(ContextCompat.getColor(context, R.color.color_surface_container))
        }
        val overviewBody = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        overviewBody.addView(TextView(requireContext()).apply {
            text = "Transaction controls"
            setTextAppearance(R.style.TextAppearance_Hisab_SectionTitle)
        })
        overviewBody.addView(TextView(requireContext()).apply {
            text = "Adjust company defaults and invoice details. Changes apply to new transactions."
            setTextAppearance(R.style.TextAppearance_Hisab_Label)
            setTextColor(ContextCompat.getColor(context, R.color.color_text_secondary))
            setPadding(0, dp(4), 0, 0)
        })
        overview.addView(overviewBody)
        body.addView(overview)

        body.addView(TextView(requireContext()).apply {
            text = "Quick controls"
            setTextAppearance(R.style.TextAppearance_Hisab_SectionTitle)
            setPadding(dp(2), dp(18), dp(2), dp(8))
        })
        val quickCard = MaterialCardView(requireContext()).apply {
            radius = dp(16).toFloat()
            cardElevation = 0f
            strokeWidth = dp(1)
            setStrokeColor(ContextCompat.getColor(context, R.color.color_border))
            setCardBackgroundColor(ContextCompat.getColor(context, R.color.color_surface_container))
        }
        val quickRows = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
        listOf(
            Triple(TransactionSettingsCatalog.Behavior.CASH_SALE_DEFAULT, "Cash sale by default", "Start new sales with cash selected"),
            Triple(TransactionSettingsCatalog.Behavior.TRANSACTION_DISCOUNT, "Transaction-wise discount", "Enable pre-supply invoice discounts"),
            Triple(TransactionSettingsCatalog.Behavior.LINK_PAYMENTS_TO_INVOICES, "Link payments to invoices", "Suggest editable FIFO invoice links"),
        ).forEachIndexed { index, (behavior, title, description) ->
            val quickRow = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(6), dp(10), dp(6))
                minimumHeight = dp(64)
            }
            quickRow.addView(LinearLayout(requireContext()).apply {
                orientation = LinearLayout.VERTICAL
                addView(TextView(requireContext()).apply {
                    text = title
                    setTextAppearance(R.style.TextAppearance_Hisab_Label)
                })
                addView(TextView(requireContext()).apply {
                    text = description
                    setTextAppearance(R.style.TextAppearance_Hisab_Label)
                    setTextColor(ContextCompat.getColor(context, R.color.color_text_secondary))
                    setPadding(0, dp(2), 0, 0)
                })
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addSwitch(quickRow, behavior, title)
            quickRows.addView(quickRow)
            if (index < 2) quickRows.addView(View(requireContext()).apply {
                setBackgroundColor(ContextCompat.getColor(context, R.color.color_border))
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)))
        }
        quickCard.addView(quickRows)
        body.addView(quickCard)

        body.addView(TextView(requireContext()).apply {
            text = "All settings"
            setTextAppearance(R.style.TextAppearance_Hisab_SectionTitle)
            setPadding(dp(2), dp(18), dp(2), dp(4))
        })

        fun updateDisplayedValues() {
            val current = shop
            valueViews["price_mode"]?.text = when (current?.priceMode) {
                "inclusive" -> "Inclusive"
                "exclusive" -> "Exclusive"
                else -> "â€”"
            }
            valueViews["round_off"]?.text = when (current?.roundOff) {
                true -> "On"
                false -> "Off"
                null -> "â€”"
            }
            valueViews["purchase_price"]?.text = current?.displayPurchasePrice?.let { if (it) "On" else "Off" } ?: "â€”"
            valueViews["barcode_scan"]?.text = current?.barcodeScanningEnabled?.let { if (it) "On" else "Off" } ?: "â€”"
            valueViews["print_time"]?.text = current?.printTimeOnInvoices?.let { if (it) "On" else "Off" } ?: "â€”"
            valueViews["footer_enabled"]?.text = current?.billFooterEnabled?.let { if (it) "On" else "Off" } ?: "â€”"
            valueViews["footer_text"]?.text = current?.billFooter?.takeIf { it.isNotBlank() }?.let { "Set" } ?: "Empty"
            valueViews["cash_default"]?.text = current?.cashSaleDefault?.let { if (it) "On" else "Off" } ?: "â€”"
            valueViews["invoice_preview"]?.text = current?.invoicePreviewEnabled?.let { if (it) "On" else "Off" } ?: "â€”"
            valueViews["billing_name"]?.text = current?.printPartyNameOnInvoices?.let { if (it) "On" else "Off" } ?: "â€”"
            valueViews["transaction_time"]?.text = current?.addTimeOnTransactions?.let { if (it) "On" else "Off" } ?: "â€”"
            valueViews["last_prices"]?.text = current?.showLastFiveSalePrices?.let { if (it) "On" else "Off" } ?: "â€”"
            valueViews["count_label"]?.text = current?.countLabel ?: "â€”"
            valueViews["transaction_discount"]?.text = current?.transactionDiscountEnabled?.let { if (it) "On" else "Off" } ?: "â€”"
            valueViews["discount_during_payment"]?.text = current?.discountDuringPaymentEnabled?.let { if (it) "On" else "Off" } ?: "â€”"
            valueViews["link_payments"]?.text = current?.linkPaymentsToInvoicesEnabled?.let { if (it) "On" else "Off" } ?: "â€”"
            valueViews["show_profit"]?.text = current?.showProfitWhileSelling?.let { if (it) "On Â· Admin only" else "Off" } ?: "â€”"
            valueViews["share_format"]?.text = when (current?.shareTransactionAs) { "text" -> "Text"; "html" -> "HTML"; else -> "â€”" }
            valueViews["customer_po"]?.text = current?.customerPoDetailsEnabled?.let { if (it) "On" else "Off" } ?: "â€”"
            valueViews["payment_terms"]?.text = current?.paymentTermsEnabled?.let { if (it) "On" else "Off" } ?: "â€”"
            valueViews["additional_details"]?.text = current?.additionalDetailsEnabled?.let { if (it) "On" else "Off" } ?: "â€”"
            valueViews["transportation"]?.text = current?.transportationDetailsEnabled?.let { if (it) "On" else "Off" } ?: "â€”"
            valueViews["state_of_supply"]?.text = current?.printPlaceOfSupplyEnabled?.let { if (it) "On" else "Off" } ?: "â€”"
            valueViews["eway_bill_number"]?.text = current?.ewayBillNumberEnabled?.let { if (it) "On" else "Off" } ?: "â€”"
            rows.values.forEach { row ->
                val option = row.tag as? TransactionSettingsCatalog.Option
                val behavior = option?.behavior
                val available = PosApi.isAdmin && option?.statusLabel == null && when (behavior) {
                    TransactionSettingsCatalog.Behavior.INVOICE_NUMBERING,
                    TransactionSettingsCatalog.Behavior.CREDIT_NOTE_NUMBERING,
                    TransactionSettingsCatalog.Behavior.ORDER_NUMBERING,
                    TransactionSettingsCatalog.Behavior.ESTIMATE_NUMBERING,
                    TransactionSettingsCatalog.Behavior.PROFORMA_NUMBERING,
                    TransactionSettingsCatalog.Behavior.DELIVERY_CHALLAN_NUMBERING,
                    TransactionSettingsCatalog.Behavior.PAYMENT_IN_NUMBERING,
                    TransactionSettingsCatalog.Behavior.SALE_ASSET_NUMBERING -> true
                    TransactionSettingsCatalog.Behavior.PRICE_MODE,
                    TransactionSettingsCatalog.Behavior.ROUND_OFF,
                    TransactionSettingsCatalog.Behavior.PURCHASE_PRICE,
                    TransactionSettingsCatalog.Behavior.BARCODE_SCANNING,
                    TransactionSettingsCatalog.Behavior.PRINT_TIME -> shop != null
                    TransactionSettingsCatalog.Behavior.BILL_FOOTER_ENABLED,
                    TransactionSettingsCatalog.Behavior.BILL_FOOTER_TEXT,
                    TransactionSettingsCatalog.Behavior.CASH_SALE_DEFAULT,
                    TransactionSettingsCatalog.Behavior.INVOICE_PREVIEW,
                    TransactionSettingsCatalog.Behavior.BILLING_NAME,
                    TransactionSettingsCatalog.Behavior.ADD_TIME,
                    TransactionSettingsCatalog.Behavior.LAST_FIVE_PRICES,
                    TransactionSettingsCatalog.Behavior.SHARE_FORMAT -> shop != null
                    TransactionSettingsCatalog.Behavior.CUSTOMER_PO_DETAILS,
                    TransactionSettingsCatalog.Behavior.PAYMENT_TERMS,
                    TransactionSettingsCatalog.Behavior.ADDITIONAL_DETAILS,
                    TransactionSettingsCatalog.Behavior.TRANSPORTATION_DETAILS,
                    TransactionSettingsCatalog.Behavior.STATE_OF_SUPPLY,
                    TransactionSettingsCatalog.Behavior.EWAY_BILL_NUMBER -> shop != null
                    TransactionSettingsCatalog.Behavior.COUNT_DISPLAY -> shop != null
                    TransactionSettingsCatalog.Behavior.TRANSACTION_DISCOUNT -> shop != null
                    TransactionSettingsCatalog.Behavior.DISCOUNT_DURING_PAYMENT -> shop != null
                    TransactionSettingsCatalog.Behavior.LINK_PAYMENTS_TO_INVOICES -> shop != null
                    TransactionSettingsCatalog.Behavior.SHOW_PROFIT -> shop != null
                    TransactionSettingsCatalog.Behavior.UNAVAILABLE, null -> false
                }
                row.isEnabled = available
                row.alpha = if (available) 1f else 0.58f
                behavior?.let { switches[it]?.forEach { control -> control.isEnabled = available } }
            }
            switches.forEach { (behavior, controls) ->
                val checked = settingValue(behavior, current) ?: false
                controls.forEach { it.isChecked = checked }
            }
            status.visibility = if (shop == null) View.VISIBLE else View.GONE
            if (shop == null) status.text = "Could not load settings. Close and retry."
        }

        TransactionSettingsCatalog.Category.entries.forEach { category ->
            body.addView(TextView(requireContext()).apply {
                text = "%02d Â· %s".format(category.ordinal + 1, category.title)
                setTextAppearance(R.style.TextAppearance_Hisab_SectionTitle)
                setPadding(dp(2), dp(14), dp(2), dp(8))
            })
            val card = MaterialCardView(requireContext()).apply {
                radius = dp(16).toFloat()
                cardElevation = 0f
                strokeWidth = dp(1)
                setStrokeColor(ContextCompat.getColor(context, R.color.color_border))
                setCardBackgroundColor(ContextCompat.getColor(context, R.color.color_surface_container))
            }
            val cardRows = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
            TransactionSettingsCatalog.byCategory(category).forEachIndexed { index, option ->
                val row = LinearLayout(requireContext()).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = android.view.Gravity.CENTER_VERTICAL
                    setPadding(dp(16), dp(12), dp(16), dp(12))
                    minimumHeight = dp(64)
                }
                val textColumn = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
                textColumn.addView(TextView(requireContext()).apply {
                    text = option.title
                    setTextAppearance(R.style.TextAppearance_Hisab_Label)
                })
                val detail = when (option.behavior) {
                    TransactionSettingsCatalog.Behavior.INVOICE_NUMBERING -> "Set the sale and service invoice prefixes"
                    TransactionSettingsCatalog.Behavior.CREDIT_NOTE_NUMBERING -> "Set the credit note prefix; the financial-year counter remains gap-free"
                    TransactionSettingsCatalog.Behavior.ORDER_NUMBERING -> "Set the ${option.title.lowercase()} prefix; numbering is company-specific and follows the financial year"
                    TransactionSettingsCatalog.Behavior.ESTIMATE_NUMBERING -> "Set the estimate prefix; numbering is company-specific and follows the financial year"
                    TransactionSettingsCatalog.Behavior.PROFORMA_NUMBERING -> "Set the proforma invoice prefix; numbering is company-specific and follows the financial year"
                    TransactionSettingsCatalog.Behavior.DELIVERY_CHALLAN_NUMBERING -> "Set the delivery challan prefix; its existing financial-year counter remains gap-free"
                    TransactionSettingsCatalog.Behavior.PAYMENT_IN_NUMBERING -> "Set the Payment-In prefix; receipt numbers use a separate company and financial-year counter"
                    TransactionSettingsCatalog.Behavior.SALE_ASSET_NUMBERING -> "Set the fixed-asset sale prefix; the existing financial-year counter remains gap-free"
                    TransactionSettingsCatalog.Behavior.PRICE_MODE -> "Choose whether item rates include GST"
                    TransactionSettingsCatalog.Behavior.ROUND_OFF -> "Use the company round-off setting on sale totals"
                    TransactionSettingsCatalog.Behavior.PURCHASE_PRICE -> "Show or hide purchase price in the catalogue"
                    TransactionSettingsCatalog.Behavior.BARCODE_SCANNING -> "Show or hide the camera scan shortcut"
                    TransactionSettingsCatalog.Behavior.PRINT_TIME -> "Include the transaction time on printed invoices"
                    TransactionSettingsCatalog.Behavior.BILL_FOOTER_ENABLED -> "Show or hide the invoice terms footer"
                    TransactionSettingsCatalog.Behavior.BILL_FOOTER_TEXT -> "Edit the text printed at the bottom of bills"
                    TransactionSettingsCatalog.Behavior.CASH_SALE_DEFAULT -> "Reset the next sale's payment method to cash after each charge"
                    TransactionSettingsCatalog.Behavior.INVOICE_PREVIEW -> "Show a full-screen bill preview before printing"
                    TransactionSettingsCatalog.Behavior.BILLING_NAME -> "Include the selected party name on printed invoices"
                    TransactionSettingsCatalog.Behavior.ADD_TIME -> "Show time alongside transaction dates on Home"
                    TransactionSettingsCatalog.Behavior.LAST_FIVE_PRICES -> "Show recent sale prices in item details"
                    TransactionSettingsCatalog.Behavior.SHARE_FORMAT -> "Choose HTML or plain text for shared bills"
                    TransactionSettingsCatalog.Behavior.CUSTOMER_PO_DETAILS -> "Capture and print the customer's PO number"
                    TransactionSettingsCatalog.Behavior.PAYMENT_TERMS -> "Print the party's saved credit days and due date; does not alter settlement"
                    TransactionSettingsCatalog.Behavior.ADDITIONAL_DETAILS -> "Capture optional invoice notes"
                    TransactionSettingsCatalog.Behavior.TRANSPORTATION_DETAILS -> "Capture optional transportation notes"
                    TransactionSettingsCatalog.Behavior.STATE_OF_SUPPLY -> "Print the saved place of supply; tax is still calculated from the existing GST rules"
                    TransactionSettingsCatalog.Behavior.EWAY_BILL_NUMBER -> "Capture and print an externally issued e-way bill number"
                    TransactionSettingsCatalog.Behavior.COUNT_DISPLAY -> "Set an optional per-line count label; entered counts print on the invoice and never change stock"
                    TransactionSettingsCatalog.Behavior.TRANSACTION_DISCOUNT -> "Enable a pre-supply invoice discount in POS; the Worker allocates it over taxable item lines before recalculating GST"
                    TransactionSettingsCatalog.Behavior.SHOW_PROFIT -> "Show a read-only FIFO gross-profit estimate to admins during sale entry; service costs are excluded"
                    TransactionSettingsCatalog.Behavior.DISCOUNT_DURING_PAYMENT -> "Allow full-invoice settlement discounts; the original invoice GST stays unchanged"
                    TransactionSettingsCatalog.Behavior.LINK_PAYMENTS_TO_INVOICES -> "Propose FIFO invoice links, allow edits, and keep unallocated value on-account"
                    TransactionSettingsCatalog.Behavior.UNAVAILABLE -> option.statusDescription
                        ?: TransactionSettingsCatalog.unavailableReason(option.title)
                }
                textColumn.addView(TextView(requireContext()).apply {
                    text = detail
                    setTextAppearance(R.style.TextAppearance_Hisab_Label)
                    setTextColor(ContextCompat.getColor(context, R.color.color_text_secondary))
                    setPadding(0, dp(3), 0, 0)
                })
                row.addView(textColumn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                val value = TextView(requireContext()).apply {
                    text = option.statusLabel ?: when (option.behavior) {
                        TransactionSettingsCatalog.Behavior.INVOICE_NUMBERING,
                        TransactionSettingsCatalog.Behavior.CREDIT_NOTE_NUMBERING,
                        TransactionSettingsCatalog.Behavior.ORDER_NUMBERING,
                        TransactionSettingsCatalog.Behavior.ESTIMATE_NUMBERING,
                        TransactionSettingsCatalog.Behavior.PROFORMA_NUMBERING,
                        TransactionSettingsCatalog.Behavior.PAYMENT_IN_NUMBERING -> "Open"
                        TransactionSettingsCatalog.Behavior.DELIVERY_CHALLAN_NUMBERING -> "Open"
                        TransactionSettingsCatalog.Behavior.SALE_ASSET_NUMBERING -> "Open"
                        TransactionSettingsCatalog.Behavior.PRICE_MODE,
                        TransactionSettingsCatalog.Behavior.ROUND_OFF,
                        TransactionSettingsCatalog.Behavior.PURCHASE_PRICE,
                        TransactionSettingsCatalog.Behavior.BARCODE_SCANNING,
                        TransactionSettingsCatalog.Behavior.PRINT_TIME -> "Loading"
                        TransactionSettingsCatalog.Behavior.BILL_FOOTER_ENABLED,
                        TransactionSettingsCatalog.Behavior.BILL_FOOTER_TEXT,
                        TransactionSettingsCatalog.Behavior.CASH_SALE_DEFAULT,
                        TransactionSettingsCatalog.Behavior.INVOICE_PREVIEW,
                        TransactionSettingsCatalog.Behavior.BILLING_NAME,
                        TransactionSettingsCatalog.Behavior.ADD_TIME,
                        TransactionSettingsCatalog.Behavior.LAST_FIVE_PRICES,
                        TransactionSettingsCatalog.Behavior.SHARE_FORMAT -> "Loading"
                        TransactionSettingsCatalog.Behavior.CUSTOMER_PO_DETAILS,
                        TransactionSettingsCatalog.Behavior.PAYMENT_TERMS,
                        TransactionSettingsCatalog.Behavior.ADDITIONAL_DETAILS,
                        TransactionSettingsCatalog.Behavior.TRANSPORTATION_DETAILS,
                        TransactionSettingsCatalog.Behavior.STATE_OF_SUPPLY,
                        TransactionSettingsCatalog.Behavior.EWAY_BILL_NUMBER -> "Loading"
                        TransactionSettingsCatalog.Behavior.COUNT_DISPLAY -> "Loading"
                        TransactionSettingsCatalog.Behavior.TRANSACTION_DISCOUNT -> "Loading"
                        TransactionSettingsCatalog.Behavior.DISCOUNT_DURING_PAYMENT -> "Loading"
                        TransactionSettingsCatalog.Behavior.LINK_PAYMENTS_TO_INVOICES -> "Loading"
                        TransactionSettingsCatalog.Behavior.SHOW_PROFIT -> "Loading"
                        TransactionSettingsCatalog.Behavior.UNAVAILABLE -> "Soon"
                    }
                    setTextAppearance(R.style.TextAppearance_Hisab_Label)
                    setTextColor(ContextCompat.getColor(context, R.color.color_text_secondary))
                    gravity = android.view.Gravity.CENTER_VERTICAL
                    setPadding(dp(8), 0, 0, 0)
                }
                if (option.behavior in booleanBehaviors) {
                    value.visibility = View.GONE
                    addSwitch(row, option.behavior, option.title)
                } else {
                    row.addView(value)
                }
                val key = when (option.behavior) {
                    TransactionSettingsCatalog.Behavior.PRICE_MODE -> "price_mode"
                    TransactionSettingsCatalog.Behavior.ROUND_OFF -> "round_off"
                    TransactionSettingsCatalog.Behavior.PURCHASE_PRICE -> "purchase_price"
                    TransactionSettingsCatalog.Behavior.BARCODE_SCANNING -> "barcode_scan"
                    TransactionSettingsCatalog.Behavior.PRINT_TIME -> "print_time"
                    TransactionSettingsCatalog.Behavior.BILL_FOOTER_ENABLED -> "footer_enabled"
                    TransactionSettingsCatalog.Behavior.BILL_FOOTER_TEXT -> "footer_text"
                    TransactionSettingsCatalog.Behavior.CASH_SALE_DEFAULT -> "cash_default"
                    TransactionSettingsCatalog.Behavior.INVOICE_PREVIEW -> "invoice_preview"
                    TransactionSettingsCatalog.Behavior.BILLING_NAME -> "billing_name"
                    TransactionSettingsCatalog.Behavior.ADD_TIME -> "transaction_time"
                    TransactionSettingsCatalog.Behavior.LAST_FIVE_PRICES -> "last_prices"
                    TransactionSettingsCatalog.Behavior.SHARE_FORMAT -> "share_format"
                    TransactionSettingsCatalog.Behavior.CUSTOMER_PO_DETAILS -> "customer_po"
                    TransactionSettingsCatalog.Behavior.PAYMENT_TERMS -> "payment_terms"
                    TransactionSettingsCatalog.Behavior.ADDITIONAL_DETAILS -> "additional_details"
                    TransactionSettingsCatalog.Behavior.TRANSPORTATION_DETAILS -> "transportation"
                    TransactionSettingsCatalog.Behavior.STATE_OF_SUPPLY -> "state_of_supply"
                    TransactionSettingsCatalog.Behavior.EWAY_BILL_NUMBER -> "eway_bill_number"
                    TransactionSettingsCatalog.Behavior.COUNT_DISPLAY -> "count_label"
                    TransactionSettingsCatalog.Behavior.TRANSACTION_DISCOUNT -> "transaction_discount"
                    TransactionSettingsCatalog.Behavior.SHOW_PROFIT -> "show_profit"
                    TransactionSettingsCatalog.Behavior.DISCOUNT_DURING_PAYMENT -> "discount_during_payment"
                    TransactionSettingsCatalog.Behavior.LINK_PAYMENTS_TO_INVOICES -> "link_payments"
                    else -> null
                }
                if (key != null) valueViews[key] = value
                if (option.behavior != TransactionSettingsCatalog.Behavior.UNAVAILABLE) {
                    rows["${category.name}_$index"] = row
                    row.tag = option
                    row.isClickable = true
                    row.isFocusable = true
                    row.setOnClickListener {
                        when (option.behavior) {
                            TransactionSettingsCatalog.Behavior.INVOICE_NUMBERING,
                            TransactionSettingsCatalog.Behavior.CREDIT_NOTE_NUMBERING,
                            TransactionSettingsCatalog.Behavior.ORDER_NUMBERING,
                            TransactionSettingsCatalog.Behavior.ESTIMATE_NUMBERING,
                            TransactionSettingsCatalog.Behavior.PROFORMA_NUMBERING,
                            TransactionSettingsCatalog.Behavior.DELIVERY_CHALLAN_NUMBERING,
                            TransactionSettingsCatalog.Behavior.PAYMENT_IN_NUMBERING,
                            TransactionSettingsCatalog.Behavior.SALE_ASSET_NUMBERING -> showInvoiceNumberingSettings()
                            TransactionSettingsCatalog.Behavior.PRICE_MODE -> {
                                val selected = if (shop?.priceMode == "exclusive") 1 else 0
                                MaterialAlertDialogBuilder(requireContext())
                                    .setTitle(option.title)
                                    .setSingleChoiceItems(arrayOf("Inclusive of tax", "Exclusive of tax"), selected) { picker, which ->
                                        val newMode = if (which == 0) "inclusive" else "exclusive"
                                        picker.dismiss()
                                        saveTransactionCalculationSetting(dialog, companyId, sessionId, shop, status, priceMode = newMode) {
                                            shop = it
                                            updateDisplayedValues()
                                        }
                                    }
                                    .setNegativeButton(R.string.close, null)
                                    .show()
                            }
                            TransactionSettingsCatalog.Behavior.ROUND_OFF -> {
                                val newValue = shop?.roundOff?.not() ?: return@setOnClickListener
                                saveTransactionCalculationSetting(dialog, companyId, sessionId, shop, status, roundOffEnabled = newValue) {
                                    shop = it
                                    updateDisplayedValues()
                                }
                            }
                            TransactionSettingsCatalog.Behavior.PURCHASE_PRICE -> {
                                val newValue = shop?.displayPurchasePrice?.not() ?: return@setOnClickListener
                                saveTransactionCalculationSetting(dialog, companyId, sessionId, shop, status,
                                    displayPurchasePrice = newValue) { shop = it; updateDisplayedValues() }
                            }
                            TransactionSettingsCatalog.Behavior.BARCODE_SCANNING -> {
                                val newValue = shop?.barcodeScanningEnabled?.not() ?: return@setOnClickListener
                                saveTransactionCalculationSetting(dialog, companyId, sessionId, shop, status,
                                    barcodeScanningEnabled = newValue) { shop = it; updateDisplayedValues() }
                            }
                            TransactionSettingsCatalog.Behavior.PRINT_TIME -> {
                                val newValue = shop?.printTimeOnInvoices?.not() ?: return@setOnClickListener
                                saveTransactionCalculationSetting(dialog, companyId, sessionId, shop, status,
                                    printTimeOnInvoices = newValue) { shop = it; updateDisplayedValues() }
                            }
                            TransactionSettingsCatalog.Behavior.BILL_FOOTER_ENABLED -> {
                                val newValue = shop?.billFooterEnabled?.not() ?: return@setOnClickListener
                                saveTransactionCalculationSetting(dialog, companyId, sessionId, shop, status,
                                    billFooterEnabled = newValue) { shop = it; updateDisplayedValues() }
                            }
                            TransactionSettingsCatalog.Behavior.BILL_FOOTER_TEXT -> {
                                val current = shop ?: return@setOnClickListener
                                val input = android.widget.EditText(requireContext()).apply {
                                    setText(current.billFooter)
                                    hint = "Terms and conditions"
                                    minLines = 3
                                    maxLines = 8
                                    inputType = android.text.InputType.TYPE_CLASS_TEXT or
                                        android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                                        android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                                }
                                MaterialAlertDialogBuilder(requireContext())
                                    .setTitle(option.title)
                                    .setMessage("Up to 500 characters. This text appears on printed invoices when Terms & Conditions is on.")
                                    .setView(input)
                                    .setPositiveButton(R.string.save) { _, _ ->
                                        val text = input.text?.toString().orEmpty().trim()
                                        saveTransactionCalculationSetting(dialog, companyId, sessionId, current, status,
                                            billFooter = text) { shop = it; updateDisplayedValues() }
                                    }
                                    .setNegativeButton(R.string.close, null)
                                    .show()
                            }
                            TransactionSettingsCatalog.Behavior.CASH_SALE_DEFAULT -> {
                                val newValue = shop?.cashSaleDefault?.not() ?: return@setOnClickListener
                                saveTransactionCalculationSetting(dialog, companyId, sessionId, shop, status,
                                    cashSaleDefault = newValue) { shop = it; updateDisplayedValues() }
                            }
                            TransactionSettingsCatalog.Behavior.INVOICE_PREVIEW -> {
                                val newValue = shop?.invoicePreviewEnabled?.not() ?: return@setOnClickListener
                                saveTransactionCalculationSetting(dialog, companyId, sessionId, shop, status,
                                    invoicePreviewEnabled = newValue) { shop = it; updateDisplayedValues() }
                            }
                            TransactionSettingsCatalog.Behavior.BILLING_NAME -> {
                                val newValue = shop?.printPartyNameOnInvoices?.not() ?: return@setOnClickListener
                                saveTransactionCalculationSetting(dialog, companyId, sessionId, shop, status,
                                    printPartyNameOnInvoices = newValue) { shop = it; updateDisplayedValues() }
                            }
                            TransactionSettingsCatalog.Behavior.ADD_TIME -> {
                                val newValue = shop?.addTimeOnTransactions?.not() ?: return@setOnClickListener
                                saveTransactionCalculationSetting(dialog, companyId, sessionId, shop, status,
                                    addTimeOnTransactions = newValue) { shop = it; updateDisplayedValues() }
                            }
                            TransactionSettingsCatalog.Behavior.LAST_FIVE_PRICES -> {
                                val newValue = shop?.showLastFiveSalePrices?.not() ?: return@setOnClickListener
                                saveTransactionCalculationSetting(dialog, companyId, sessionId, shop, status,
                                    showLastFiveSalePrices = newValue) { shop = it; updateDisplayedValues() }
                            }
                            TransactionSettingsCatalog.Behavior.SHARE_FORMAT -> {
                                val selected = if (shop?.shareTransactionAs == "text") 1 else 0
                                MaterialAlertDialogBuilder(requireContext())
                                    .setTitle(option.title)
                                    .setSingleChoiceItems(arrayOf("HTML file", "Plain text"), selected) { picker, which ->
                                        val format = if (which == 0) "html" else "text"
                                        picker.dismiss()
                                        saveTransactionCalculationSetting(dialog, companyId, sessionId, shop, status,
                                            shareTransactionAs = format) { shop = it; updateDisplayedValues() }
                                    }
                                    .setNegativeButton(R.string.close, null)
                                    .show()
                            }
                            TransactionSettingsCatalog.Behavior.CUSTOMER_PO_DETAILS -> {
                                val enabled = shop?.customerPoDetailsEnabled?.not() ?: return@setOnClickListener
                                saveTransactionCalculationSetting(dialog, companyId, sessionId, shop, status,
                                    customerPoDetailsEnabled = enabled) { shop = it; updateDisplayedValues() }
                            }
                            TransactionSettingsCatalog.Behavior.PAYMENT_TERMS -> {
                                val enabled = shop?.paymentTermsEnabled?.not() ?: return@setOnClickListener
                                saveTransactionCalculationSetting(dialog, companyId, sessionId, shop, status,
                                    paymentTermsEnabled = enabled) { shop = it; updateDisplayedValues() }
                            }
                            TransactionSettingsCatalog.Behavior.ADDITIONAL_DETAILS -> {
                                val enabled = shop?.additionalDetailsEnabled?.not() ?: return@setOnClickListener
                                saveTransactionCalculationSetting(dialog, companyId, sessionId, shop, status,
                                    additionalDetailsEnabled = enabled) { shop = it; updateDisplayedValues() }
                            }
                            TransactionSettingsCatalog.Behavior.TRANSPORTATION_DETAILS -> {
                                val enabled = shop?.transportationDetailsEnabled?.not() ?: return@setOnClickListener
                                saveTransactionCalculationSetting(dialog, companyId, sessionId, shop, status,
                                    transportationDetailsEnabled = enabled) { shop = it; updateDisplayedValues() }
                            }
                            TransactionSettingsCatalog.Behavior.STATE_OF_SUPPLY -> {
                                val enabled = shop?.printPlaceOfSupplyEnabled?.not() ?: return@setOnClickListener
                                saveTransactionCalculationSetting(dialog, companyId, sessionId, shop, status,
                                    printPlaceOfSupplyEnabled = enabled) { shop = it; updateDisplayedValues() }
                            }
                            TransactionSettingsCatalog.Behavior.EWAY_BILL_NUMBER -> {
                                val enabled = shop?.ewayBillNumberEnabled?.not() ?: return@setOnClickListener
                                saveTransactionCalculationSetting(dialog, companyId, sessionId, shop, status,
                                    ewayBillNumberEnabled = enabled) { shop = it; updateDisplayedValues() }
                            }
                            TransactionSettingsCatalog.Behavior.COUNT_DISPLAY -> {
                                val current = shop ?: return@setOnClickListener
                                val input = android.widget.EditText(requireContext()).apply {
                                    setText(current.countLabel)
                                    hint = "Pcs/Pack"
                                    maxLines = 1
                                    inputType = android.text.InputType.TYPE_CLASS_TEXT or
                                        android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS
                                }
                                MaterialAlertDialogBuilder(requireContext())
                                    .setTitle("Count label")
                                    .setMessage("This label is printed beside an optional display-only count. It does not affect stock.")
                                    .setView(input)
                                    .setPositiveButton(R.string.save) { _, _ ->
                                        val label = com.example.pos.ui.CountDisplayPolicy.normalizeLabel(
                                            input.text?.toString().orEmpty(),
                                        )
                                        if (label == null) {
                                            status.visibility = View.VISIBLE
                                            status.text = "Enter a label from 1 to 30 characters."
                                            return@setPositiveButton
                                        }
                                        saveTransactionCalculationSetting(
                                            dialog, companyId, sessionId, current, status, countLabel = label,
                                        ) { shop = it; updateDisplayedValues() }
                                    }
                                    .setNegativeButton(R.string.close, null)
                                    .show()
                            }
                            TransactionSettingsCatalog.Behavior.TRANSACTION_DISCOUNT -> {
                                val enabled = shop?.transactionDiscountEnabled?.not() ?: return@setOnClickListener
                                saveTransactionCalculationSetting(
                                    dialog, companyId, sessionId, shop, status,
                                    transactionDiscountEnabled = enabled,
                                ) { shop = it; updateDisplayedValues() }
                            }
                            TransactionSettingsCatalog.Behavior.SHOW_PROFIT -> {
                                val enabled = shop?.showProfitWhileSelling?.not() ?: return@setOnClickListener
                                saveTransactionCalculationSetting(
                                    dialog, companyId, sessionId, shop, status,
                                    showProfitWhileSelling = enabled,
                                ) { shop = it; updateDisplayedValues() }
                            }
                            TransactionSettingsCatalog.Behavior.DISCOUNT_DURING_PAYMENT -> {
                                val enabled = shop?.discountDuringPaymentEnabled?.not() ?: return@setOnClickListener
                                saveTransactionCalculationSetting(
                                    dialog, companyId, sessionId, shop, status,
                                    discountDuringPaymentEnabled = enabled,
                                ) { shop = it; updateDisplayedValues() }
                            }
                            TransactionSettingsCatalog.Behavior.LINK_PAYMENTS_TO_INVOICES -> {
                                val enabled = shop?.linkPaymentsToInvoicesEnabled?.not() ?: return@setOnClickListener
                                saveTransactionCalculationSetting(
                                    dialog, companyId, sessionId, shop, status,
                                    linkPaymentsToInvoicesEnabled = enabled,
                                ) { shop = it; updateDisplayedValues() }
                            }
                            TransactionSettingsCatalog.Behavior.UNAVAILABLE -> Unit
                        }
                    }
                }
                cardRows.addView(row)
                if (index != TransactionSettingsCatalog.byCategory(category).lastIndex) {
                    cardRows.addView(View(requireContext()).apply {
                        setBackgroundColor(ContextCompat.getColor(context, R.color.color_border))
                    }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)))
                }
            }
            card.addView(cardRows)
            body.addView(card)
        }

        dialog.setContentView(root)
        dialog.window?.setWindowAnimations(R.style.TransactionWindowAnimation)
        dialog.show()
        dialog.window?.let { window ->
            androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
                val bars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars())
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                insets
            }
            androidx.core.view.ViewCompat.requestApplyInsets(root)
        }
        viewLifecycleOwner.lifecycleScope.launch {
            val current = withContext(Dispatchers.IO) { runCatching { PosApi.fetchShop() }.getOrNull() }
            if (!isAdded || !dialog.isShowing) return@launch
            if (companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId) {
                dialog.dismiss()
                return@launch
            }
            shop = current
            updateDisplayedValues()
        }
    }

    private fun saveTransactionCalculationSetting(
        dialog: android.app.Dialog,
        companyId: String?,
        sessionId: String?,
        previous: PosApi.Shop?,
        status: TextView,
        priceMode: String? = null,
        roundOffEnabled: Boolean? = null,
        displayPurchasePrice: Boolean? = null,
        barcodeScanningEnabled: Boolean? = null,
        printTimeOnInvoices: Boolean? = null,
        billFooterEnabled: Boolean? = null,
        billFooter: String? = null,
        cashSaleDefault: Boolean? = null,
        invoicePreviewEnabled: Boolean? = null,
        printPartyNameOnInvoices: Boolean? = null,
        addTimeOnTransactions: Boolean? = null,
        showLastFiveSalePrices: Boolean? = null,
        shareTransactionAs: String? = null,
        paymentTermsEnabled: Boolean? = null,
        customerPoDetailsEnabled: Boolean? = null,
        additionalDetailsEnabled: Boolean? = null,
        transportationDetailsEnabled: Boolean? = null,
        printPlaceOfSupplyEnabled: Boolean? = null,
        ewayBillNumberEnabled: Boolean? = null,
        countLabel: String? = null,
        transactionDiscountEnabled: Boolean? = null,
        showProfitWhileSelling: Boolean? = null,
        discountDuringPaymentEnabled: Boolean? = null,
        linkPaymentsToInvoicesEnabled: Boolean? = null,
        onSaved: (PosApi.Shop) -> Unit,
    ) {
        if (!PosApi.signedIn || !PosApi.isAdmin || companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId) return
        val context = requireContext()
        status.visibility = View.VISIBLE
        status.text = "Saving company settingsâ€¦"
        viewLifecycleOwner.lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                PosApi.updateTransactionCalculationSettings(
                    priceMode, roundOffEnabled, displayPurchasePrice, barcodeScanningEnabled, printTimeOnInvoices,
                    billFooterEnabled, billFooter,
                    cashSaleDefault, invoicePreviewEnabled,
                    printPartyNameOnInvoices, addTimeOnTransactions, showLastFiveSalePrices, shareTransactionAs,
                    paymentTermsEnabled, customerPoDetailsEnabled, additionalDetailsEnabled, transportationDetailsEnabled,
                    printPlaceOfSupplyEnabled, ewayBillNumberEnabled, countLabel, transactionDiscountEnabled,
                    showProfitWhileSelling, discountDuringPaymentEnabled, linkPaymentsToInvoicesEnabled,
                )
            }
            if (!isAdded || !dialog.isShowing) return@launch
            if (companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId) {
                dialog.dismiss()
                return@launch
            }
            when (result) {
                is PosApi.WriteResult.Ok -> {
                    withContext(Dispatchers.IO) {
                        val db = PosDb.get(context)
                        companyId?.let { scope ->
                            db.withTransaction { db.dao().clearReportSnapshots(scope) }
                        }
                    }
                    val updated = previous?.copy(
                        priceMode = priceMode ?: previous.priceMode,
                        roundOff = roundOffEnabled ?: previous.roundOff,
                        displayPurchasePrice = displayPurchasePrice ?: previous.displayPurchasePrice,
                        barcodeScanningEnabled = barcodeScanningEnabled ?: previous.barcodeScanningEnabled,
                        printTimeOnInvoices = printTimeOnInvoices ?: previous.printTimeOnInvoices,
                        billFooterEnabled = billFooterEnabled ?: previous.billFooterEnabled,
                        billFooter = billFooter ?: previous.billFooter,
                        cashSaleDefault = cashSaleDefault ?: previous.cashSaleDefault,
                        invoicePreviewEnabled = invoicePreviewEnabled ?: previous.invoicePreviewEnabled,
                        printPartyNameOnInvoices = printPartyNameOnInvoices ?: previous.printPartyNameOnInvoices,
                        addTimeOnTransactions = addTimeOnTransactions ?: previous.addTimeOnTransactions,
                        showLastFiveSalePrices = showLastFiveSalePrices ?: previous.showLastFiveSalePrices,
                        shareTransactionAs = shareTransactionAs ?: previous.shareTransactionAs,
                        paymentTermsEnabled = paymentTermsEnabled ?: previous.paymentTermsEnabled,
                        customerPoDetailsEnabled = customerPoDetailsEnabled ?: previous.customerPoDetailsEnabled,
                        additionalDetailsEnabled = additionalDetailsEnabled ?: previous.additionalDetailsEnabled,
                        transportationDetailsEnabled = transportationDetailsEnabled ?: previous.transportationDetailsEnabled,
                        printPlaceOfSupplyEnabled = printPlaceOfSupplyEnabled ?: previous.printPlaceOfSupplyEnabled,
                        ewayBillNumberEnabled = ewayBillNumberEnabled ?: previous.ewayBillNumberEnabled,
                        countLabel = countLabel ?: previous.countLabel,
                        transactionDiscountEnabled = transactionDiscountEnabled ?: previous.transactionDiscountEnabled,
                        showProfitWhileSelling = showProfitWhileSelling ?: previous.showProfitWhileSelling,
                        discountDuringPaymentEnabled = discountDuringPaymentEnabled ?: previous.discountDuringPaymentEnabled,
                        linkPaymentsToInvoicesEnabled = linkPaymentsToInvoicesEnabled ?: previous.linkPaymentsToInvoicesEnabled,
                    )
                    if (updated != null) onSaved(updated)
                    status.visibility = View.GONE
                    Snackbar.make(b.root, "Transaction setting saved", Snackbar.LENGTH_SHORT).show()
                }
                is PosApi.WriteResult.NotSignedIn -> status.text = getString(R.string.login_signed_out)
                is PosApi.WriteResult.NetworkError -> status.text = getString(R.string.more_connection_not_configured_body)
                is PosApi.WriteResult.Rejected -> status.text = result.message
            }
        }
    }

    private fun showInvoiceNumberingSettings() {
        val content = DialogInvoiceNumberingBinding.inflate(layoutInflater)
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.invoice_numbering_dialog_title)
            .setView(content.root)
            .setPositiveButton(R.string.save, null)
            .setNegativeButton(R.string.close, null)
            .create()
        val companyId = PosApi.currentCompanyId
        val sessionId = PosApi.customerLookupSessionId
        var loaded = false

        fun loadNumbering() {
            if (!isAdded || !dialog.isShowing) return
            val save = dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE)
            save.isEnabled = false
            content.companyStatus.visibility = View.VISIBLE
            content.companyStatus.setText(R.string.invoice_numbering_loading)
            content.companyStatus.isClickable = false
            content.companyStatus.setOnClickListener(null)
            viewLifecycleOwner.lifecycleScope.launch {
                val current = try {
                    withContext(Dispatchers.IO) { PosApi.fetchInvoiceNumbering() }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                if (!isAdded || !dialog.isShowing) return@launch
                if (companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId || !PosApi.isAdmin) {
                    dialog.dismiss()
                    return@launch
                }
                if (current == null) {
                    loaded = false
                    content.companyStatus.setText(R.string.invoice_numbering_load_failed_retry)
                    content.companyStatus.isClickable = true
                    content.companyStatus.isFocusable = true
                    content.companyStatus.setOnClickListener { loadNumbering() }
                    return@launch
                }
                content.saleInvoiceSeries.setText(current.invoiceSeries)
                content.serviceInvoiceSeries.setText(current.serviceInvoiceSeries)
                content.creditNoteSeries.setText(current.creditNoteSeries)
                content.saleOrderSeries.setText(current.saleOrderSeries)
                content.purchaseOrderSeries.setText(current.purchaseOrderSeries)
                content.estimateSeries.setText(current.estimateSeries)
                content.proformaInvoiceSeries.setText(current.proformaInvoiceSeries)
                content.deliveryChallanSeries.setText(current.deliveryChallanSeries)
                content.saleAssetSeries.setText(current.saleAssetSeries)
                content.paymentInSeries.setText(current.paymentInSeries)
                loaded = true
                content.companyStatus.visibility = View.GONE
                save.isEnabled = true
            }
        }
        dialog.setOnShowListener {
            val save = dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE)
            save.isEnabled = false
            save.setOnClickListener {
                if (!loaded) return@setOnClickListener
                val series = content.saleInvoiceSeries.text?.toString()?.trim().orEmpty()
                val serviceSeries = content.serviceInvoiceSeries.text?.toString()?.trim().orEmpty()
                val creditNoteSeries = content.creditNoteSeries.text?.toString()?.trim().orEmpty()
                val saleOrderSeries = content.saleOrderSeries.text?.toString()?.trim().orEmpty()
                val purchaseOrderSeries = content.purchaseOrderSeries.text?.toString()?.trim().orEmpty()
                val estimateSeries = content.estimateSeries.text?.toString()?.trim().orEmpty()
                val proformaInvoiceSeries = content.proformaInvoiceSeries.text?.toString()?.trim().orEmpty()
                val deliveryChallanSeries = content.deliveryChallanSeries.text?.toString()?.trim().orEmpty()
                val saleAssetSeries = content.saleAssetSeries.text?.toString()?.trim().orEmpty()
                val paymentInSeries = content.paymentInSeries.text?.toString()?.trim().orEmpty()
                save.isEnabled = false
                content.companyStatus.visibility = View.VISIBLE
                content.companyStatus.setText(R.string.invoice_numbering_saving)
                viewLifecycleOwner.lifecycleScope.launch {
                    val result = try {
                        withContext(Dispatchers.IO) {
                            PosApi.updateInvoiceNumbering(
                                series, serviceSeries, creditNoteSeries,
                                saleOrderSeries, purchaseOrderSeries, estimateSeries, proformaInvoiceSeries,
                                deliveryChallanSeries, saleAssetSeries,
                                paymentInSeries,
                            )
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                    if (!isAdded || !dialog.isShowing) return@launch
                    if (companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId || !PosApi.isAdmin) {
                        dialog.dismiss()
                        return@launch
                    }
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
                        null -> content.companyStatus.setText(R.string.invoice_numbering_update_failed)
                    }
                    if (dialog.isShowing && loaded) save.isEnabled = true
                }
            }
        }
        dialog.show()
        loadNumbering()
    }

    private fun showBillFormatSettings() {
        if (!PosApi.isAdmin) return
        val context = requireContext()
        val requestCompanyId = PosApi.currentCompanyId
        val requestSessionId = PosApi.customerLookupSessionId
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
        val retry = com.google.android.material.button.MaterialButton(context).apply {
            setText(R.string.company_users_retry)
            visibility = View.GONE
        }
        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(4), dp(20), 0)
            addView(options)
            addView(status)
            addView(retry)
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
        var loadFormat: (() -> Unit)? = null
        retry.setOnClickListener { loadFormat?.invoke() }
        dialog.setOnShowListener {
            val save = dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE)
            save.isEnabled = false
            save.setOnClickListener {
                val format = selectedFormat ?: return@setOnClickListener
                save.isEnabled = false
                status.setText(R.string.settings_invoice_print_saving)
                viewLifecycleOwner.lifecycleScope.launch {
                    val result = try {
                        withContext(Dispatchers.IO) { PosApi.updateBillFormat(format) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        PosApi.WriteResult.NetworkError
                    }
                    if (!isAdded || !dialog.isShowing) return@launch
                    if (!CustomerLookupPolicy.isCurrentScope(
                            requestCompanyId,
                            requestSessionId,
                            PosApi.currentCompanyId,
                            PosApi.customerLookupSessionId,
                        ) || !PosApi.isAdmin
                    ) {
                        dialog.dismiss()
                        return@launch
                    }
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
            loadFormat = {
                save.isEnabled = false
                retry.visibility = View.GONE
                status.setText(R.string.settings_invoice_print_loading)
                viewLifecycleOwner.lifecycleScope.launch {
                    val shop = try {
                        withContext(Dispatchers.IO) { PosApi.fetchShop() }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                    if (!isAdded || !dialog.isShowing) return@launch
                    if (!CustomerLookupPolicy.isCurrentScope(
                            requestCompanyId,
                            requestSessionId,
                            PosApi.currentCompanyId,
                            PosApi.customerLookupSessionId,
                        ) || !PosApi.isAdmin
                    ) {
                        dialog.dismiss()
                        return@launch
                    }
                    if (shop == null) {
                        status.setText(R.string.settings_invoice_print_error)
                        retry.visibility = View.VISIBLE
                        return@launch
                    }
                    val index = formats.indexOf(shop.billFormat).takeIf { it >= 0 } ?: 0
                    options.check(options.getChildAt(index).id)
                    status.setText(R.string.settings_invoice_print_description)
                    save.isEnabled = true
                }
            }
            loadFormat?.invoke()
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
        val scroll = androidx.core.widget.NestedScrollView(context).apply {
            configureThinVerticalScrollbar(this)
            addView(rows)
        }
        val refresh = SwipeRefreshLayout(context).apply {
            addView(scroll)
            setColorSchemeColors(MaterialColors.getColor(this, com.google.android.material.R.attr.colorPrimary))
        }
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.recycle_bin_dialog_title)
            .setView(refresh)
            .setPositiveButton(R.string.close, null)
            .create()
        val requestCompanyId = PosApi.currentCompanyId
        val requestSessionId = PosApi.customerLookupSessionId

        fun showMessage(message: Int, retry: Boolean = false, onRetry: (() -> Unit)? = null) {
            rows.removeAllViews()
            if (message == R.string.recycle_bin_loading) {
                Sections.loading(rows, getString(R.string.recycle_bin_dialog_title), getString(message))
            } else {
                Sections.empty(rows, R.drawable.ic_cloud, getString(R.string.recycle_bin_dialog_title), getString(message))
            }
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
                    if (requestCompanyId != PosApi.currentCompanyId ||
                        requestSessionId != PosApi.customerLookupSessionId || !PosApi.signedIn || !PosApi.isAdmin
                    ) {
                        dialog.dismiss()
                        return@launch
                    }
                    rows.removeAllViews()
                    when {
                        inactive == null -> showMessage(
                            R.string.recycle_bin_load_failed,
                            retry = true,
                            onRetry = { loadInactiveParties() },
                        )
                        inactive.isEmpty() -> showMessage(R.string.recycle_bin_empty)
                        else -> inactive.forEach { party ->
                            Sections.row(rows, R.drawable.ic_people, masterRecordName(party.name), displayName(party.partyType)) {
                                confirmRestoreParty(
                                    party = party,
                                    companyId = requestCompanyId,
                                    sessionId = requestSessionId,
                                    onScopeChanged = { dialog.dismiss() },
                                    onRestored = { loadInactiveParties() },
                                )
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    if (isAdded && dialog.isShowing && request == generation) {
                        if (requestCompanyId != PosApi.currentCompanyId ||
                            requestSessionId != PosApi.customerLookupSessionId || !PosApi.signedIn || !PosApi.isAdmin
                        ) {
                            dialog.dismiss()
                        } else {
                            showMessage(
                                R.string.recycle_bin_load_failed,
                                retry = true,
                                onRetry = { loadInactiveParties() },
                            )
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

    private fun confirmRestoreParty(
        party: PosApi.Party,
        companyId: String?,
        sessionId: String?,
        onScopeChanged: () -> Unit,
        onRestored: () -> Unit,
    ) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(masterRecordName(party.name))
            .setPositiveButton(R.string.recycle_bin_restore_action) { _, _ ->
                if (!isRecycleBinRestoreScope(companyId, sessionId)) {
                    onScopeChanged()
                    Toast.makeText(requireContext(), R.string.recycle_bin_scope_changed, Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                viewLifecycleOwner.lifecycleScope.launch {
                    if (!isAdded || !isRecycleBinRestoreScope(companyId, sessionId)) {
                        if (isAdded) {
                            onScopeChanged()
                            Toast.makeText(requireContext(), R.string.recycle_bin_scope_changed, Toast.LENGTH_SHORT).show()
                        }
                        return@launch
                    }
                    val result = withContext(Dispatchers.IO) { PosApi.restoreParty(party.id) }
                    if (!isAdded) return@launch
                    if (!isRecycleBinRestoreScope(companyId, sessionId)) {
                        onScopeChanged()
                        Toast.makeText(requireContext(), R.string.recycle_bin_scope_changed, Toast.LENGTH_SHORT).show()
                        return@launch
                    }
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

    private fun isRecycleBinRestoreScope(companyId: String?, sessionId: String?): Boolean =
        CustomerLookupPolicy.mayRestoreParty(
            signedIn = PosApi.signedIn,
            isAdmin = PosApi.isAdmin,
            selectedCompany = companyId,
            selectedSession = sessionId,
            currentCompany = PosApi.currentCompanyId,
            currentSession = PosApi.customerLookupSessionId,
        )

    private fun showPartyAccess() {
        val content = DialogPartyAccessBinding.inflate(layoutInflater)
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.parties_dialog_title)
            .setView(content.root)
            .setPositiveButton(R.string.close, null)
            .show()
    }

    private fun openStoreListing() {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(AppStoreListingPolicy.marketUri())))
        } catch (_: ActivityNotFoundException) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(AppStoreListingPolicy.webUri())))
            } catch (_: ActivityNotFoundException) {
                Snackbar.make(b.root, R.string.more_rate_app_unavailable, Snackbar.LENGTH_LONG).show()
            }
        }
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

    private fun showSyncAndShare(syncEnabled: Boolean, phone: String?) {
        val status = getString(
            if (syncEnabled) R.string.more_sync_share_on else R.string.more_sync_share_off,
        )
        val phoneSubtitle = SyncSharePresentationPolicy.phoneSubtitle(
            phone,
            getString(R.string.more_sync_share_phone_missing),
        )
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.more_sync_share_title)
            .setMessage(getString(R.string.more_sync_share_status, status, phoneSubtitle))
            .setNegativeButton(R.string.close, null)
            .setNeutralButton(R.string.shell_open_business_profile) { _, _ -> showCompanyProfile() }
            .setPositiveButton(R.string.sync_queue_title) { _, _ -> shell.openSalesQueue() }
            .show()
    }

    private fun showOfflineSyncDevices() {
        if (!PosApi.isAdmin) return
        val context = requireContext()
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(4), dp(20), dp(8))
        }
        val scroll = androidx.core.widget.NestedScrollView(context).apply {
            configureThinVerticalScrollbar(this)
            addView(content)
        }
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.offline_sync_devices_title)
            .setView(scroll)
            .setPositiveButton(R.string.offline_sync_register_this_device, null)
            .setNegativeButton(R.string.close, null)
            .create()
        val companyScope = PosApi.currentCompanyId
        val sessionScope = PosApi.currentSessionScopeId
        var loadGeneration = 0L
        lateinit var load: () -> Unit

        fun scopeIsCurrent(): Boolean = isAdded && PosApi.signedIn && PosApi.isAdmin &&
            companyScope == PosApi.currentCompanyId && sessionScope == PosApi.currentSessionScopeId

        fun showDeviceActions(device: PosApi.OfflineSyncDevice, users: List<PosApi.CompanyUser>) {
            val actions = mutableListOf<Pair<String, () -> Unit>>()
            if (device.primaryWriter) {
                actions += getString(R.string.offline_sync_remove_writer) to {
                    updateOfflineDevice(device, device.userId, device.role, device.status, false, ::scopeIsCurrent, load)
                }
            } else if (device.status == "active") {
                actions += getString(R.string.offline_sync_make_writer) to {
                    updateOfflineDevice(device, device.userId, device.role, device.status, true, ::scopeIsCurrent, load)
                }
            }
            if (device.status == "revoked") {
                actions += getString(R.string.offline_sync_reactivate) to {
                    updateOfflineDevice(device, device.userId, device.role, "active", false, ::scopeIsCurrent, load)
                }
            } else {
                actions += getString(R.string.offline_sync_revoke) to {
                    updateOfflineDevice(device, device.userId, device.role, "revoked", false, ::scopeIsCurrent, load)
                }
            }
            actions += getString(R.string.offline_sync_assign_user) to {
                val eligible = users.filter { it.active }
                if (eligible.isEmpty()) {
                    Toast.makeText(context, R.string.offline_sync_no_users, Toast.LENGTH_SHORT).show()
                } else {
                    MaterialAlertDialogBuilder(context)
                        .setTitle(R.string.offline_sync_assign_user)
                        .setItems(eligible.map { user ->
                            "${displayName(user.displayName.ifBlank { user.username })} Â· ${displayName(user.role)}"
                        }.toTypedArray()) { _, index ->
                            val user = eligible[index]
                            updateOfflineDevice(device, user.id, user.role, device.status, false, ::scopeIsCurrent, load)
                        }
                        .setNegativeButton(R.string.close, null)
                        .show()
                }
            }
            MaterialAlertDialogBuilder(context)
                .setTitle(displayName(device.displayName.ifBlank { device.deviceId.take(12) }))
                .setItems(actions.map { it.first }.toTypedArray()) { _, index -> actions[index].second() }
                .setNegativeButton(R.string.close, null)
                .show()
        }

        load = {
            val generation = ++loadGeneration
            content.removeAllViews()
            Sections.loading(content, getString(R.string.offline_sync_devices_title), getString(R.string.offline_sync_devices_loading))
            viewLifecycleOwner.lifecycleScope.launch {
                try {
                    val (devices, users) = withContext(Dispatchers.IO) {
                        PosApi.fetchOfflineSyncDevices() to PosApi.fetchCompanyUsers()
                    }
                    if (!dialog.isShowing || generation != loadGeneration) return@launch
                    if (!scopeIsCurrent()) {
                        dialog.dismiss()
                        return@launch
                    }
                    content.removeAllViews()
                    if (devices == null || users == null) {
                        Sections.empty(content, R.drawable.ic_cloud, getString(R.string.offline_sync_devices_title), getString(R.string.offline_sync_devices_error))
                        Sections.row(content, R.drawable.ic_cloud, getString(R.string.company_users_retry)) { load() }
                    } else if (devices.isEmpty()) {
                        Sections.empty(content, R.drawable.ic_cloud, getString(R.string.offline_sync_devices_title), getString(R.string.offline_sync_devices_empty))
                    } else {
                        val usersById = users.associateBy { it.id }
                        devices.forEach { device ->
                            val user = usersById[device.userId]
                            val owner = user?.displayName?.takeIf(String::isNotBlank) ?: user?.username ?: "#${device.userId}"
                            val status = if (device.status == "active") getString(R.string.offline_sync_active) else displayName(device.status)
                            val writer = if (device.primaryWriter) getString(R.string.offline_sync_primary_writer) else getString(R.string.offline_sync_secondary_device)
                            val subtitle = "$owner Â· ${displayName(device.role)} Â· $status Â· $writer"
                            Sections.row(content, R.drawable.ic_cloud, displayName(device.displayName.ifBlank { device.deviceId.take(12) }), subtitle) {
                                showDeviceActions(device, users)
                            }
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    if (dialog.isShowing && generation == loadGeneration) {
                        content.removeAllViews()
                        Sections.empty(content, R.drawable.ic_cloud, getString(R.string.offline_sync_devices_title), getString(R.string.offline_sync_devices_error))
                        Sections.row(content, R.drawable.ic_cloud, getString(R.string.company_users_retry)) { load() }
                    }
                }
            }
        }

        dialog.setOnShowListener {
            dialog.getButton(android.app.Dialog.BUTTON_POSITIVE).setOnClickListener {
                if (!scopeIsCurrent()) {
                    dialog.dismiss()
                    return@setOnClickListener
                }
                val button = dialog.getButton(android.app.Dialog.BUTTON_POSITIVE)
                button.isEnabled = false
                viewLifecycleOwner.lifecycleScope.launch {
                    val result = withContext(Dispatchers.IO) { PosApi.enrollCurrentDeviceAsPrimaryWriter(context) }
                    if (!dialog.isShowing) return@launch
                    button.isEnabled = true
                    if (!scopeIsCurrent()) {
                        dialog.dismiss()
                        return@launch
                    }
                    when (result) {
                        PosApi.WriteResult.Ok -> {
                            Toast.makeText(context, R.string.offline_sync_enrolled, Toast.LENGTH_SHORT).show()
                            load()
                        }
                        PosApi.WriteResult.NotSignedIn -> Toast.makeText(context, R.string.login_signed_out, Toast.LENGTH_SHORT).show()
                        PosApi.WriteResult.NetworkError -> Toast.makeText(context, R.string.offline_sync_devices_error, Toast.LENGTH_LONG).show()
                        is PosApi.WriteResult.Rejected -> Toast.makeText(context, result.message, Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
        dialog.show()
        load()
    }

    private fun updateOfflineDevice(
        device: PosApi.OfflineSyncDevice,
        userId: Int,
        role: String,
        status: String,
        primaryWriter: Boolean,
        scopeIsCurrent: () -> Boolean,
        reload: () -> Unit,
    ) {
        if (!scopeIsCurrent()) return
        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                PosApi.updateOfflineSyncDevice(appContext, device.deviceId, userId, role, status, primaryWriter)
            }
            if (!isAdded || !scopeIsCurrent()) return@launch
            when (result) {
                PosApi.WriteResult.Ok -> reload()
                PosApi.WriteResult.NotSignedIn -> Toast.makeText(requireContext(), R.string.login_signed_out, Toast.LENGTH_SHORT).show()
                PosApi.WriteResult.NetworkError -> Toast.makeText(requireContext(), R.string.offline_sync_devices_error, Toast.LENGTH_LONG).show()
                is PosApi.WriteResult.Rejected -> Toast.makeText(requireContext(), result.message, Toast.LENGTH_LONG).show()
            }
        }
    }
}
