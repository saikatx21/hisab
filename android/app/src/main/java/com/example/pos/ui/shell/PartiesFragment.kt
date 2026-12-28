package com.example.pos.ui.shell

import android.os.Bundle
import android.net.Uri
import android.view.View
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import com.example.pos.R
import com.example.pos.data.CachedPartyEntity
import com.example.pos.data.CustomerEntity
import com.example.pos.data.LocalSupplierAdvancePaymentEntity
import com.example.pos.data.LocalCustomerReceiptEntity
import com.example.pos.data.PosDb
import com.example.pos.databinding.DialogPartyCreateBinding
import com.example.pos.databinding.DialogPartyGroupCreateBinding
import com.example.pos.databinding.DialogPartyLedgerBinding
import com.example.pos.databinding.DialogPartyTransactionBinding
import com.example.pos.databinding.FragmentPageBinding
import com.example.pos.databinding.ViewPartyFiltersBinding
import com.example.pos.net.PosApi
import com.example.pos.ledger.LocalLedgerRepository
import com.example.pos.ledger.LocalSupplierAdvanceDraft
import com.example.pos.ledger.LocalSupplierAdvancePolicy
import com.example.pos.ledger.LocalCustomerReceiptDraft
import com.example.pos.ledger.LocalCustomerReceiptPolicy
import com.example.pos.ledger.LocalReceiptSettlement
import com.example.pos.sync.OfflineDeviceKeyStore
import com.example.pos.ui.IndianDatePolicy
import com.example.pos.ui.IndianNumberPolicy
import com.example.pos.party.CustomerLookupPolicy
import com.example.pos.party.PartyGroupPolicy
import com.example.pos.party.PartyPolicy
import com.example.pos.party.PartyTransactionPolicy
import com.example.pos.ui.displayName
import com.example.pos.ui.masterRecordName
import com.example.pos.ui.titleCaseOnBlur
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.math.BigDecimal
import org.json.JSONObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Party master screen. Reached from More → Parties (pushed over the shell, like
 * the services workspace). Party data is admin.all on the server, so this is
 * usable only when signed in as owner/admin; otherwise it shows the same
 * truthful secure-sign-in state the old dialog showed.
 */
class PartiesFragment : BindingFragment<FragmentPageBinding>(FragmentPageBinding::inflate) {

    private val importPartiesLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri -> uri?.let { importCsv(it) } }

    private var pendingTemplate: String? = null
    private val savePartyTemplateLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv"),
    ) { uri ->
        val csv = pendingTemplate
        pendingTemplate = null
        if (uri != null && csv != null) saveTemplate(uri, csv)
    }

    private var searchQuery = ""
    private var selectedType: PartyPolicy.PartyType? = null
    private var filterSessionId: String? = null
    private var loadJob: Job? = null
    private var pendingLedgerPartyId: Int? = null
    private var createOnNextResume = false
    private var importOnNextResume = false
    private var transactionShortcutOnNextResume: String? = null
    private var partyTransactionShortcutOnNextResume: PosApi.Party? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        configurePullToRefresh(b.root) { render() }
        pendingLedgerPartyId = arguments?.getInt(ARG_OPEN_LEDGER_PARTY_ID)?.takeIf { it > 0 }
        b.header.headerTitle.setText(R.string.parties_title)
        b.header.headerSubtitle.setText(R.string.parties_screen_subtitle)
        val currentSessionId = PosApi.customerLookupSessionId
        if (savedInstanceState != null && currentSessionId != null &&
            savedInstanceState.getString("party_filter_session") == currentSessionId) {
            filterSessionId = currentSessionId
            searchQuery = savedInstanceState.getString("party_search").orEmpty()
            selectedType = PartyPolicy.PartyType.entries.firstOrNull {
                it.wire == savedInstanceState.getString("party_filter_type")
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (filterSessionId != PosApi.customerLookupSessionId) {
            searchQuery = ""
            selectedType = null
            filterSessionId = PosApi.customerLookupSessionId
        }
        render()
        if (arguments?.getBoolean(ARG_CREATE_ON_OPEN) == true || createOnNextResume) {
            arguments?.putBoolean(ARG_CREATE_ON_OPEN, false)
            createOnNextResume = false
            view?.post { if (isAdded) showCreate() }
        } else if (arguments?.getBoolean(ARG_IMPORT_ON_OPEN) == true || importOnNextResume) {
            arguments?.putBoolean(ARG_IMPORT_ON_OPEN, false)
            importOnNextResume = false
            view?.post { if (isAdded) showImportChooser() }
        } else {
            partyTransactionShortcutOnNextResume?.let { party ->
                partyTransactionShortcutOnNextResume = null
                view?.post { if (isAdded) showTransaction(party) }
                return
            }
            transactionShortcutOnNextResume?.let { partyType ->
                transactionShortcutOnNextResume = null
                view?.post { if (isAdded) showTransactionPartyPicker(partyType) }
            }
        }
    }

    fun requestCreateShortcut() {
        if (isVisible && isResumed) showCreate() else createOnNextResume = true
    }

    fun requestImportShortcut() {
        if (isVisible && isResumed) showImportChooser() else importOnNextResume = true
    }

    fun requestTransactionShortcut(partyType: String) {
        if (partyType != "customer" && partyType != "supplier") return
        if (isVisible && isResumed) showTransactionPartyPicker(partyType)
        else transactionShortcutOnNextResume = partyType
    }

    fun requestTransactionShortcut(party: PosApi.Party) {
        if (party.partyType != "customer" && party.partyType != "supplier") return
        if (isVisible && isResumed) showTransaction(party)
        else partyTransactionShortcutOnNextResume = party
    }

    private fun showTransactionPartyPicker(partyType: String) {
        if (!PosApi.signedIn || !PosApi.isAdmin) return
        val companyId = PosApi.currentCompanyId
        val sessionId = PosApi.customerLookupSessionId
        val titleRes = if (partyType == "customer") R.string.home_add_transaction_pay_in else R.string.home_add_transaction_payout
        viewLifecycleOwner.lifecycleScope.launch {
            val available = withContext(Dispatchers.IO) { PosApi.fetchParties(activeOnly = true) }
            if (!isAdded || companyId != PosApi.currentCompanyId || sessionId != PosApi.customerLookupSessionId) return@launch
            if (available == null) {
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle(titleRes)
                    .setMessage(R.string.home_add_transaction_party_load_failed)
                    .setPositiveButton(R.string.company_users_retry) { _, _ -> showTransactionPartyPicker(partyType) }
                    .setNegativeButton(R.string.close, null)
                    .show()
                return@launch
            }
            val partiesOfType = available.filter { it.partyType == partyType }
            if (partiesOfType.isEmpty()) {
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle(titleRes)
                    .setMessage(if (partyType == "customer") R.string.home_add_transaction_no_customers else R.string.home_add_transaction_no_suppliers)
                    .setPositiveButton(R.string.close, null)
                    .show()
                return@launch
            }
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(titleRes)
                .setItems(partiesOfType.map { masterRecordName(it.name) }.toTypedArray()) { _, index ->
                    if (companyId == PosApi.currentCompanyId && sessionId == PosApi.customerLookupSessionId) {
                        partiesOfType.getOrNull(index)?.let(::showTransaction)
                    }
                }
                .setNegativeButton(R.string.close, null)
                .show()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("party_search", searchQuery)
        outState.putString("party_filter_type", selectedType?.wire)
        outState.putString("party_filter_session", filterSessionId)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroyView() {
        loadJob?.cancel()
        loadJob = null
        super.onDestroyView()
    }

    private fun showImportChooser() {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.party_import)
            .setMessage(R.string.party_import_format)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.choose_file) { _, _ ->
                launchDocumentPicker {
                    importPartiesLauncher.launch(arrayOf(
                        "text/csv", "application/csv", "application/vnd.ms-excel",
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "application/octet-stream",
                    ))
                }
            }
            .setNeutralButton(R.string.import_download_template) { _, _ ->
                pendingTemplate = ImportTemplatePolicy.parties()
                savePartyTemplateLauncher.launch("hisab-party-import-template.csv")
            }
            .show()
    }

    private fun render() {
        loadJob?.cancel()
        b.pageBody.removeAllViews()

        if (!PosApi.configured || !PosApi.signedIn || !PosApi.isAdmin) {
            val access = Sections.section(b.pageBody, getString(R.string.parties_section_access))
            Sections.empty(
                access,
                R.drawable.ic_lock,
                getString(R.string.signin_required_title),
                getString(R.string.parties_requires_admin),
            )
            finishPullToRefresh()
            return
        }

        val actions = Sections.section(b.pageBody, getString(R.string.parties_section_manage))
        Sections.row(
            actions,
            R.drawable.ic_nav_stock,
            getString(R.string.parties_new),
            getString(R.string.parties_new_hint),
        ) { showCreate() }
        Sections.row(
            actions,
            R.drawable.ic_nav_stock,
            getString(R.string.parties_groups),
            getString(R.string.parties_groups_hint),
        ) { showGroups() }
        Sections.row(
            actions,
            R.drawable.ic_nav_stock,
            getString(R.string.party_import),
            getString(R.string.party_import_hint),
        ) { showImportChooser() }

        val requestSessionId = PosApi.customerLookupSessionId
        val filters = ViewPartyFiltersBinding.inflate(layoutInflater, b.pageBody, false)
        b.pageBody.addView(filters.root)
        filters.partySearch.setText(searchQuery)
        filters.partyFilters.check(
            when (selectedType) {
                PartyPolicy.PartyType.CUSTOMER -> R.id.party_filter_customers
                PartyPolicy.PartyType.SUPPLIER -> R.id.party_filter_suppliers
                null -> R.id.party_filter_all
            },
        )
        val list = Sections.section(b.pageBody, getString(R.string.parties_section_list))
        var parties: List<PosApi.Party>? = null
        fun showFilteredParties() {
            val loaded = parties ?: return
            if (requestSessionId != PosApi.customerLookupSessionId || !PosApi.isAdmin) {
                render()
                return
            }
            list.removeAllViews()
            pendingLedgerPartyId?.let { partyId ->
                val target = loaded.firstOrNull { it.id == partyId }
                pendingLedgerPartyId = null
                if (target != null) {
                    showLedger(target)
                    return
                }
            }
            val shown = loaded.filter { p ->
                PartyPolicy.matchesListFilter(p.name, p.code, p.phone, p.partyType, searchQuery, selectedType)
            }
            filters.partyResults.text = resources.getQuantityString(
                R.plurals.parties_results, loaded.size, shown.size, loaded.size,
            )
            when {
                loaded.isEmpty() -> Sections.empty(
                    list, R.drawable.ic_nav_stock,
                    getString(R.string.parties_empty_title),
                    getString(R.string.parties_empty_body),
                )
                shown.isEmpty() -> Sections.empty(
                    list, R.drawable.ic_nav_stock,
                    getString(R.string.parties_no_matches_title),
                    getString(R.string.parties_no_matches_body),
                )
                else -> shown.forEach { p ->
                    val typeLabel = getString(
                        if (p.partyType == "supplier") R.string.party_type_supplier
                        else R.string.party_type_customer
                    )
                    val subtitle = buildString {
                        append(typeLabel)
                        p.phone?.let { append(" · ").append(it) }
                    }
                    val applyPartyUpdate: (PosApi.Party) -> Unit = { updated ->
                        parties = parties.orEmpty().map { current ->
                            if (current.id == updated.id) updated else current
                        }
                        showFilteredParties()
                    }
                    val partyTitle = masterRecordName(p.name) + if (p.networkLinked) {
                        " · ${getString(R.string.party_network_marker)}"
                    } else ""
                    val row = Sections.row(list, R.drawable.ic_nav_stock, partyTitle, subtitle) {
                        if (requestSessionId == PosApi.customerLookupSessionId && PosApi.isAdmin) {
                            showLedger(p, applyPartyUpdate)
                        }
                        else render()
                    }
                    // Open the editor directly instead of fetching the full
                    // ledger first; this avoids an unnecessary network round trip.
                    row.rowTrailing.text = getString(R.string.parties_edit)
                    row.rowTrailing.isVisible = PosApi.isAdmin
                    row.rowTrailing.setTextAppearance(R.style.TextAppearance_Hisab_Label)
                    row.rowTrailing.setOnClickListener {
                        if (requestSessionId == PosApi.customerLookupSessionId && PosApi.isAdmin) {
                            showEdit(p, applyPartyUpdate)
                        }
                    }
                }
            }
        }
        filters.partySearch.doAfterTextChanged {
            searchQuery = it?.toString().orEmpty()
            showFilteredParties()
        }
        filters.partyFilters.setOnCheckedStateChangeListener { _, _ ->
            selectedType = when (filters.partyFilters.checkedChipId) {
                R.id.party_filter_customers -> PartyPolicy.PartyType.CUSTOMER
                R.id.party_filter_suppliers -> PartyPolicy.PartyType.SUPPLIER
                else -> null
            }
            showFilteredParties()
        }
        filters.refreshParties.setOnClickListener { render() }
        val appContext = requireContext().applicationContext
        filters.partyResults.setText(R.string.parties_loading)
        Sections.loading(list, getString(R.string.loading_title), getString(R.string.parties_loading))
        loadJob = viewLifecycleOwner.lifecycleScope.launch {
            try {
            val scope = PosApi.customerCacheScope
            val cached = if (scope != null) {
                SuspendFallbackPolicy.capture {
                    withContext(Dispatchers.IO) {
                        PosDb.get(appContext).dao().companyParties(scope).map(::partyFromCache)
                    }
                }.getOrDefault(emptyList())
            } else emptyList()
            if (!isAdded) return@launch
            if (cached.isNotEmpty() && requestSessionId == PosApi.customerLookupSessionId && PosApi.isAdmin) {
                parties = cached
                showFilteredParties()
            }

            // SQLite gives an immediate first frame; the authoritative server
            // list replaces it only after a successful, same-company response.
            val loaded = SuspendFallbackPolicy.capture {
                withContext(Dispatchers.IO) { PosApi.fetchParties() }
            }.getOrNull()
            if (!isAdded) return@launch
            if (!CustomerLookupPolicy.isCurrentScope(
                    scope, requestSessionId, PosApi.customerCacheScope, PosApi.customerLookupSessionId,
                ) || !PosApi.isAdmin
            ) {
                render()
                return@launch
            }
            if (loaded == null) {
                if (cached.isEmpty()) {
                    list.removeAllViews()
                    filters.partyResults.setText(R.string.parties_load_failed_title)
                    Sections.empty(list, R.drawable.ic_cloud,
                        getString(R.string.parties_load_failed_title), getString(R.string.parties_load_failed_body))
                } else {
                    filters.partyResults.setText(R.string.parties_cached_refresh_failed)
                }
            } else {
                if (scope != null && scope == PosApi.customerCacheScope) {
                    withContext(Dispatchers.IO) {
                        SuspendFallbackPolicy.capture {
                            PosDb.get(appContext).dao().replaceCompanyParties(
                                scope,
                                loaded.map { it.toCache(scope) },
                            )
                        }
                    }
                }
                parties = loaded
                showFilteredParties()
            }
            } finally {
                finishPullToRefresh()
            }
        }
    }

    private fun partyFromCache(row: CachedPartyEntity) = PosApi.Party(
        id = row.id,
        code = row.code,
        name = row.name,
        partyType = row.partyType,
        gstin = row.gstin,
        phone = row.phone,
        groupId = row.groupId,
        lastTransactionDate = row.lastTransactionDate,
        openingBalancePaise = row.openingBalancePaise,
        openingBalanceDir = row.openingBalanceDir,
        openingBalanceAsOn = row.openingBalanceAsOn,
    )

    private fun PosApi.Party.toCache(scope: String) = CachedPartyEntity(
        scope = scope,
        id = id,
        code = code,
        name = name,
        partyType = partyType,
        gstin = gstin,
        phone = phone,
        groupId = groupId,
        lastTransactionDate = lastTransactionDate,
        openingBalancePaise = openingBalancePaise,
        openingBalanceDir = openingBalanceDir,
        openingBalanceAsOn = openingBalanceAsOn,
    )

    private fun showGroups() {
        val context = requireContext()
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val rows = android.widget.LinearLayout(context).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(12))
        }
        val scroll = androidx.core.widget.NestedScrollView(context).apply {
            configureThinVerticalScrollbar(this)
            addView(rows)
        }
        val refresh = androidx.swiperefreshlayout.widget.SwipeRefreshLayout(context).apply {
            addView(scroll)
            setColorSchemeColors(com.google.android.material.color.MaterialColors.getColor(
                this,
                com.google.android.material.R.attr.colorPrimary,
            ))
        }
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.party_groups_title)
            .setView(refresh)
            .setPositiveButton(R.string.party_group_new, null)
            .setNegativeButton(R.string.close, null)
            .create()
        var generation = 0L
        lateinit var loadGroups: () -> Unit
        val requestCompanyId = PosApi.currentCompanyId
        val requestSessionId = PosApi.customerLookupSessionId
        fun showMessage(message: Int, retry: Boolean = false) {
            rows.removeAllViews()
            if (message == R.string.party_groups_loading) {
                Sections.loading(rows, getString(R.string.party_groups_title), getString(message))
            } else {
                Sections.empty(rows, R.drawable.ic_people, getString(R.string.party_groups_title), getString(message))
            }
            if (retry) rows.addView(android.widget.Button(context).apply {
                setText(R.string.company_users_retry)
                setOnClickListener { loadGroups.invoke() }
            })
        }
        fun renderGroups(groups: List<PosApi.PartyGroup>) {
            rows.removeAllViews()
            if (groups.isEmpty()) {
                showMessage(R.string.party_groups_empty)
                return
            }
            groups.forEach { group ->
                val title = buildString {
                    append(displayName(group.name))
                    group.label?.takeIf { it.isNotBlank() }?.let { append(" · ").append(displayName(it)) }
                }
                val subtitle = group.description.orEmpty()
                rows.addView(android.widget.TextView(context).apply {
                    text = if (subtitle.isBlank()) title else "$title\n$subtitle"
                    setPadding(dp(4), dp(12), dp(4), dp(12))
                    setTextAppearance(R.style.TextAppearance_Hisab_Body)
                })
            }
        }
        loadGroups = {
            val request = ++generation
            showMessage(R.string.party_groups_loading)
            refresh.isRefreshing = true
            viewLifecycleOwner.lifecycleScope.launch {
                try {
                    val groups = withContext(Dispatchers.IO) { PosApi.fetchPartyGroups() }
                    if (!isAdded || !dialog.isShowing || request != generation) return@launch
                    if (requestCompanyId != PosApi.currentCompanyId ||
                        requestSessionId != PosApi.customerLookupSessionId || !PosApi.isAdmin
                    ) {
                        dialog.dismiss()
                    } else if (groups == null) {
                        showMessage(R.string.party_groups_failed, retry = true)
                    } else {
                        renderGroups(groups)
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
                            showMessage(R.string.party_groups_failed, retry = true)
                        }
                    }
                } finally {
                    if (request == generation) refresh.isRefreshing = false
                }
            }
        }
        refresh.setOnRefreshListener { loadGroups.invoke() }
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                dialog.dismiss()
                showCreateGroup()
            }
        }
        dialog.show()
        loadGroups.invoke()
    }

    private fun showCreateGroup() {
        val content = DialogPartyGroupCreateBinding.inflate(layoutInflater)
        content.partyGroupName.titleCaseOnBlur()
        content.partyGroupLabel.titleCaseOnBlur()
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.party_group_new)
            .setView(content.root)
            .setPositiveButton(R.string.party_group_create_action, null)
            .setNegativeButton(R.string.close, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = displayName(content.partyGroupName.text?.toString().orEmpty())
                val label = displayName(content.partyGroupLabel.text?.toString().orEmpty())
                val description = content.partyGroupDescription.text?.toString().orEmpty()
                val problem = PartyGroupPolicy.validate(name, label, description)
                if (problem != null) {
                    content.partyGroupStatus.visibility = View.VISIBLE
                    content.partyGroupStatus.text = problem
                    return@setOnClickListener
                }
                content.partyGroupStatus.visibility = View.VISIBLE
                content.partyGroupStatus.setText(R.string.party_group_creating)
                viewLifecycleOwner.lifecycleScope.launch {
                    val result = withContext(Dispatchers.IO) {
                        PosApi.createPartyGroup(name, label, description)
                    }
                    when (result) {
                        is PosApi.WriteResult.Ok -> {
                            Sections.success(b.root, getString(R.string.party_group_created))
                            dialog.dismiss()
                            showGroups()
                        }
                        is PosApi.WriteResult.NotSignedIn ->
                            content.partyGroupStatus.setText(R.string.parties_edit_not_signed_in)
                        is PosApi.WriteResult.NetworkError ->
                            content.partyGroupStatus.setText(R.string.parties_edit_network_error)
                        is PosApi.WriteResult.Rejected ->
                            content.partyGroupStatus.text = getString(R.string.party_group_failed, result.message)
                    }
                }
            }
        }
        dialog.show()
    }

    private fun showCreate() {
        val content = DialogPartyCreateBinding.inflate(layoutInflater)
        content.partyGroupLayout.visibility = View.GONE
        var type = PartyPolicy.PartyType.CUSTOMER
        var generatedCode = PartyPolicy.generateCode(type)
        content.partyCustomer.isChecked = true
        content.partyType.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            type = if (checkedId == R.id.party_supplier) PartyPolicy.PartyType.SUPPLIER
            else PartyPolicy.PartyType.CUSTOMER
            generatedCode = PartyPolicy.generateCode(type)
            content.partyOpeningBalanceHint.setText(
                if (type == PartyPolicy.PartyType.SUPPLIER) R.string.party_opening_balance_supplier_hint
                else R.string.party_opening_balance_customer_hint,
            )
        }

        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.parties_new)
            .setView(content.root)
            .setPositiveButton(R.string.parties_create_action, null) // set below to keep open on error
            .setNegativeButton(R.string.close, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val code = generatedCode
                val name = masterRecordName(content.partyName.text?.toString().orEmpty())
                val gstin = content.partyGstin.text?.toString().orEmpty()
                val phone = content.partyPhone.text?.toString().orEmpty()
                val openingText = content.partyOpeningBalance.text?.toString()?.trim().orEmpty()
                val openingAmount = if (openingText.isEmpty()) 0L
                else com.example.pos.party.PartyTransactionPolicy.amountToPaise(openingText)
                val openingAsOn = content.partyOpeningBalanceDate.text?.toString()?.trim().orEmpty()

                val problem = PartyPolicy.validate(code, name, gstin)
                val openingDirection = if (type == PartyPolicy.PartyType.SUPPLIER) "cr" else "dr"
                val openingDate = openingAsOn.takeIf { openingAmount != null && openingAmount > 0L }
                val openingBalanceValid = when {
                    openingAmount == null -> false
                    openingAmount == 0L -> openingText.isEmpty() && openingAsOn.isEmpty()
                    else -> com.example.pos.party.PartyOpeningBalancePolicy.isValid(
                        openingAmount,
                        openingDirection,
                        openingDate,
                    )
                }
                if (problem != null || !openingBalanceValid) {
                    content.partyStatus.visibility = View.VISIBLE
                    content.partyStatus.text = problem ?: getString(R.string.party_opening_balance_invalid)
                    return@setOnClickListener
                }
                content.partyStatus.visibility = View.VISIBLE
                content.partyStatus.setText(R.string.parties_creating)
                viewLifecycleOwner.lifecycleScope.launch {
                    val result = withContext(Dispatchers.IO) {
                        PosApi.createParty(
                            code, name, type, gstin, phone,
                            openingBalancePaise = openingAmount ?: 0L,
                            openingBalanceAsOn = openingDate,
                        )
                    }
                    when (result) {
                        is PosApi.WriteResult.Ok -> {
                            Sections.success(b.root, getString(R.string.parties_created))
                            dialog.dismiss()
                            render() // reload the list
                        }
                        is PosApi.WriteResult.NotSignedIn ->
                            content.partyStatus.setText(R.string.parties_not_signed_in)
                        is PosApi.WriteResult.NetworkError ->
                            content.partyStatus.setText(R.string.parties_network_error)
                        is PosApi.WriteResult.Rejected ->
                            content.partyStatus.text = getString(R.string.parties_create_failed, result.message)
                    }
                }
            }
        }
        dialog.show()
    }

    private fun showLedger(
        party: PosApi.Party,
        onPartyUpdated: (PosApi.Party) -> Unit = { render() },
    ) {
        val requestCompanyId = PosApi.currentCompanyId
        val requestSessionId = PosApi.customerLookupSessionId
        val appContext = requireContext().applicationContext
        val localSupplierWriter = party.partyType == PartyPolicy.PartyType.SUPPLIER.wire &&
            requestCompanyId != null && PosApi.currentSessionUserId?.let {
                OfflineDeviceKeyStore(appContext).isApprovedPrimaryWriter(requestCompanyId, it)
            } == true
        val localCustomerWriter = party.partyType == PartyPolicy.PartyType.CUSTOMER.wire &&
            requestCompanyId != null && PosApi.currentSessionUserId?.let {
                OfflineDeviceKeyStore(appContext).isApprovedPrimaryWriter(requestCompanyId, it)
            } == true
        viewLifecycleOwner.lifecycleScope.launch {
            val localPayments = if (localSupplierWriter) withContext(Dispatchers.IO) {
                PosDb.get(appContext).dao().localSupplierAdvancePayments(requestCompanyId!!, party.id)
            } else emptyList()
            val localPaymentSettlements = if (localSupplierWriter && localPayments.isNotEmpty()) withContext(Dispatchers.IO) {
                PosDb.get(appContext).dao().localSupplierAdvanceSettlementsForPayments(
                    requestCompanyId!!, localPayments.map { it.clientRef },
                ).groupBy { it.paymentClientRef }
            } else emptyMap()
            val localReceipts = if (localCustomerWriter) withContext(Dispatchers.IO) {
                PosDb.get(appContext).dao().localCustomerReceipts(requestCompanyId!!, party.id)
            } else emptyList()
            val localReceiptSettlements = if (localCustomerWriter) withContext(Dispatchers.IO) {
                val dao = PosDb.get(appContext).dao()
                if (localReceipts.isEmpty()) emptyMap()
                else dao.localCustomerReceiptSettlementsForReceipts(
                    requestCompanyId!!, localReceipts.map { it.clientRef },
                ).groupBy { it.receiptClientRef }
            } else emptyMap()
            val ledger = SuspendFallbackPolicy.capture {
                withContext(Dispatchers.IO) { PosApi.fetchPartyLedger(party.id) }
            }.getOrNull()
            if (!isAdded) return@launch
            if (!CustomerLookupPolicy.isCurrentScope(
                    requestCompanyId,
                    requestSessionId,
                    PosApi.currentCompanyId,
                    PosApi.customerLookupSessionId,
                )
            ) return@launch
            if (ledger == null) {
                if (localCustomerWriter) {
                    showLocalCustomerReceiptHistory(party, localReceipts, localReceiptSettlements)
                    return@launch
                }
                if (localSupplierWriter && localPayments.isNotEmpty()) {
                    showLocalSupplierAdvanceHistory(party, localPayments, localPaymentSettlements)
                    return@launch
                }
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.parties_ledger_title)
                    .setMessage(R.string.parties_ledger_load_failed)
                    .setNegativeButton(R.string.close, null)
                    .setPositiveButton(R.string.company_users_retry) { _, _ ->
                        showLedger(party, onPartyUpdated)
                    }
                    .show()
                return@launch
            }

            val content = DialogPartyLedgerBinding.inflate(layoutInflater)
            val money = PartyTransactionPolicy::formatPaise
            content.partyLedgerSummary.text = getString(
                R.string.parties_ledger_summary,
                masterRecordName(ledger.party.name),
                money(ledger.outstandingPaise),
                ledger.asOf,
            )
            content.partyLedgerAging.text = getString(
                R.string.parties_ledger_aging,
                money(ledger.aging["0_30"] ?: 0L),
                money(ledger.aging["31_60"] ?: 0L),
                money(ledger.aging["61_90"] ?: 0L),
                money(ledger.aging["90_plus"] ?: 0L),
            )
            content.partyLedgerEntries.text = if (ledger.entries.isEmpty()) {
                getString(R.string.parties_ledger_empty)
            } else {
                ledger.entries.joinToString("\n") { entry ->
                    val mode = entry.mode?.let { " · ${displayName(it)}" }.orEmpty()
                    val receiptNumber = entry.paymentInNo?.let { " · $it" }.orEmpty()
                    val settlement = if (entry.discountPaise > 0 && entry.cashAmountPaise != null) {
                        "${money(entry.amountPaise)} (cash ${money(entry.cashAmountPaise)}, discount ${money(entry.discountPaise)})"
                    } else money(entry.amountPaise)
                    "${IndianDatePolicy.display(entry.date)} · ${displayName(entry.type.replace('_', ' '))}$mode$receiptNumber · $settlement → ${money(entry.balancePaise)}\n${entry.narration}"
                }
            }
            if (localPayments.isNotEmpty()) {
                val localText = buildString {
                    append("\n\nLocal supplier advances\n")
                    localPayments.forEach { payment ->
                        append(IndianDatePolicy.display(payment.date))
                        append(" · ").append(displayName(payment.mode))
                        append(" · ").append(money(payment.amountPaise))
                        val modes = localPaymentSettlements[payment.clientRef].orEmpty()
                        if (modes.isNotEmpty()) {
                            append("\n  ")
                            append(modes.joinToString(" · ") { "${displayName(it.mode)} ${money(it.amountPaise)}" })
                        }
                        if (payment.narration.isNotBlank()) append("\n").append(payment.narration)
                        append('\n')
                    }
                }.trimEnd()
                content.partyLedgerEntries.append(localText)
            }
            if (localReceipts.isNotEmpty()) {
                val localText = buildString {
                    append("\n\nLocal customer receipts\n")
                    localReceipts.forEach { receipt ->
                        append(IndianDatePolicy.display(receipt.date))
                        append(" · ").append(displayName(receipt.mode))
                        append(" · ").append(receipt.paymentInNo)
                        append(" · ").append(money(receipt.amountPaise))
                        val modes = localReceiptSettlements[receipt.clientRef].orEmpty()
                        if (modes.isNotEmpty()) {
                            append("\n  ")
                            append(modes.joinToString(" · ") { "${displayName(it.mode)} ${money(it.amountPaise)}" })
                        }
                        if (receipt.narration.isNotBlank()) append("\n").append(receipt.narration)
                        append('\n')
                    }
                }.trimEnd()
                content.partyLedgerEntries.append(localText)
            }

            val isCustomer = party.partyType == PartyPolicy.PartyType.CUSTOMER.wire
            val action = if (isCustomer) R.string.parties_record_receipt else R.string.parties_record_payment
            val dialog = MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.parties_ledger_title)
                .setView(content.root)
                .setPositiveButton(R.string.close, null)
                .setNeutralButton(action, null)
                .setNegativeButton(R.string.parties_edit, null)
                .create()
            dialog.setOnShowListener {
                content.partyViewDetails.setOnClickListener {
                    dialog.dismiss()
                    shell.openPartyDetails(party)
                }
                dialog.getButton(android.app.AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                    dialog.dismiss()
                    showTransaction(party)
                }
                dialog.getButton(android.app.AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
                    dialog.dismiss()
                    showEdit(party, onPartyUpdated)
                }
            }
            dialog.show()
        }
    }

    private fun showLocalSupplierAdvanceHistory(
        party: PosApi.Party,
        payments: List<LocalSupplierAdvancePaymentEntity>,
        settlements: Map<String, List<com.example.pos.data.LocalSupplierAdvanceSettlementEntity>>,
    ) {
        val rows = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(12))
        }
        if (payments.isEmpty()) {
            rows.addView(TextView(requireContext()).apply {
                text = "No local supplier advances have been recorded."
                setPadding(0, dp(12), 0, dp(12))
            })
        } else {
            payments.forEach { payment ->
                Sections.row(
                    rows,
                    R.drawable.ic_nav_books,
                    "${IndianDatePolicy.display(payment.date)} · ${displayName(payment.mode)}",
                    buildString {
                        settlements[payment.clientRef].orEmpty().takeIf { it.isNotEmpty() }?.let { rows ->
                            append(rows.joinToString(" · ") { "${displayName(it.mode)} ${IndianNumberPolicy.currencyFromPaise(it.amountPaise)}" })
                            append("\n")
                        }
                        append(payment.narration.ifBlank { payment.clientRef })
                    },
                    IndianNumberPolicy.currencyFromPaise(payment.amountPaise),
                )
            }
        }
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(getString(R.string.parties_ledger_title) + " · ${masterRecordName(party.name)}")
            .setView(androidx.core.widget.NestedScrollView(requireContext()).apply { addView(rows) })
            .setNegativeButton(R.string.close, null)
            .setPositiveButton(R.string.parties_record_payment, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                dialog.dismiss()
                showTransaction(party)
            }
        }
        dialog.show()
    }

    private fun showLocalCustomerReceiptHistory(
        party: PosApi.Party,
        receipts: List<LocalCustomerReceiptEntity>,
        settlements: Map<String, List<com.example.pos.data.LocalCustomerReceiptSettlementEntity>>,
    ) {
        val rows = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(12))
        }
        if (receipts.isEmpty()) {
            rows.addView(TextView(requireContext()).apply {
                text = "No local customer receipts have been recorded."
                setPadding(0, dp(12), 0, dp(12))
            })
        } else {
            receipts.forEach { receipt ->
                Sections.row(
                    rows,
                    R.drawable.ic_nav_books,
                    "${IndianDatePolicy.display(receipt.date)} · ${displayName(receipt.mode)} · ${receipt.paymentInNo}",
                    buildString {
                        settlements[receipt.clientRef].orEmpty().takeIf { it.isNotEmpty() }?.let { rows ->
                            append(rows.joinToString(" · ") { "${displayName(it.mode)} ${IndianNumberPolicy.currencyFromPaise(it.amountPaise)}" })
                            append("\n")
                        }
                        append(receipt.narration.ifBlank { receipt.clientRef })
                    },
                    IndianNumberPolicy.currencyFromPaise(receipt.amountPaise),
                )
            }
        }
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(getString(R.string.parties_ledger_title) + " · ${masterRecordName(party.name)}")
            .setView(androidx.core.widget.NestedScrollView(requireContext()).apply { addView(rows) })
            .setNegativeButton(R.string.close, null)
            .setPositiveButton(R.string.parties_record_receipt, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                dialog.dismiss()
                showTransaction(party)
            }
        }
        dialog.show()
    }

    private fun showEdit(party: PosApi.Party, onPartyUpdated: (PosApi.Party) -> Unit) {
        // Party groups are optional metadata. Open the editor without waiting for
        // their network read so core party edits remain responsive on slow links.
        showEditDialog(party, onPartyUpdated)
    }

    private fun showEditDialog(
        party: PosApi.Party,
        onPartyUpdated: (PosApi.Party) -> Unit,
    ) {
        val companyId = PosApi.currentCompanyId
        val sessionId = PosApi.currentSessionScopeId
        val content = DialogPartyCreateBinding.inflate(layoutInflater)
        var type = if (party.partyType == PartyPolicy.PartyType.SUPPLIER.wire) {
            PartyPolicy.PartyType.SUPPLIER
        } else {
            PartyPolicy.PartyType.CUSTOMER
        }
        content.partyCustomer.isChecked = type == PartyPolicy.PartyType.CUSTOMER
        content.partySupplier.isChecked = type == PartyPolicy.PartyType.SUPPLIER
        content.partyName.setText(masterRecordName(party.name))
        content.partyGstin.setText(party.gstin.orEmpty())
        content.partyPhone.setText(party.phone.orEmpty())
        var selectedGroupId = party.groupId
        var availableGroups: List<PosApi.PartyGroup>? = null
        content.partyGroup.setText(getString(R.string.party_group_loading), false)
        content.partyGroup.isEnabled = false
        content.partyGroup.setOnItemClickListener { _, _, position, _ ->
            selectedGroupId = availableGroups?.getOrNull(position - 1)?.id
        }
        fun bindPartyGroups(groups: List<PosApi.PartyGroup>) {
            availableGroups = groups
            val groupLabels = buildList {
                add(getString(R.string.party_group_none))
                groups.forEach { add(displayName(it.name)) }
            }
            content.partyGroup.setAdapter(
                ArrayAdapter(requireContext(), android.R.layout.simple_dropdown_item_1line, groupLabels)
            )
            val selectedGroupIndex = groups.indexOfFirst { it.id == selectedGroupId }
            content.partyGroup.setText(
                if (selectedGroupIndex >= 0) groupLabels[selectedGroupIndex + 1]
                else groupLabels.first(),
                false,
            )
            content.partyGroup.isEnabled = true
        }
        fun showGroupsUnavailable() {
            content.partyGroup.setText(getString(R.string.party_group_select_hint), false)
            content.partyGroup.isEnabled = false
        }
        content.partyType.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            type = if (checkedId == R.id.party_supplier) PartyPolicy.PartyType.SUPPLIER
            else PartyPolicy.PartyType.CUSTOMER
        }

        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.parties_edit)
            .setView(content.root)
            .setPositiveButton(R.string.parties_edit_action, null)
            .setNeutralButton(R.string.party_delete_action, null)
            .setNegativeButton(R.string.close, null)
            .create()
        fun editorScopeIsCurrent(): Boolean = PartyGroupPolicy.canApplyEditorResult(
            editorVisible = dialog.isShowing,
            selectedCompany = companyId,
            selectedSession = sessionId,
            currentCompany = PosApi.currentCompanyId,
            currentSession = PosApi.currentSessionScopeId,
        )
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (!editorScopeIsCurrent()) {
                    dialog.dismiss()
                    return@setOnClickListener
                }
                val code = party.code
                val name = masterRecordName(content.partyName.text?.toString().orEmpty())
                val gstin = content.partyGstin.text?.toString().orEmpty()
                val phone = content.partyPhone.text?.toString().orEmpty()
                val problem = PartyPolicy.validate(code, name, gstin)
                if (problem != null) {
                    content.partyStatus.visibility = View.VISIBLE
                    content.partyStatus.text = problem
                    return@setOnClickListener
                }
                content.partyStatus.visibility = View.VISIBLE
                content.partyStatus.setText(R.string.parties_editing)
                viewLifecycleOwner.lifecycleScope.launch {
                    val result = withContext(Dispatchers.IO) {
                        PosApi.updateParty(party.id, code, name, type, gstin, phone, selectedGroupId)
                    }
                    if (!isAdded || !editorScopeIsCurrent()) {
                        dialog.dismiss()
                        return@launch
                    }
                    when (result) {
                        is PosApi.WriteResult.Ok -> {
                            Sections.success(b.root, getString(R.string.parties_updated))
                            dialog.dismiss()
                            onPartyUpdated(
                                party.copy(
                                    code = code.trim(),
                                    name = name.trim(),
                                    partyType = type.wire,
                                    gstin = gstin.trim().ifBlank { null },
                                    phone = phone.trim().ifBlank { null },
                                    groupId = selectedGroupId,
                                ),
                            )
                        }
                        is PosApi.WriteResult.NotSignedIn ->
                            content.partyStatus.setText(R.string.parties_edit_not_signed_in)
                        is PosApi.WriteResult.NetworkError ->
                            content.partyStatus.setText(R.string.parties_edit_network_error)
                        is PosApi.WriteResult.Rejected ->
                            content.partyStatus.text = getString(R.string.parties_edit_failed, result.message)
                    }
                }
            }
            dialog.getButton(android.app.AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.party_delete_confirm_title)
                    .setMessage(R.string.party_delete_confirm_message)
                    .setPositiveButton(R.string.party_delete_action) { _, _ ->
                        if (!editorScopeIsCurrent()) {
                            dialog.dismiss()
                            return@setPositiveButton
                        }
                        viewLifecycleOwner.lifecycleScope.launch {
                            val result = withContext(Dispatchers.IO) {
                                PosApi.deactivateParty(party.id)
                            }
                            if (!isAdded || !editorScopeIsCurrent()) {
                                dialog.dismiss()
                                return@launch
                            }
                            when (result) {
                                is PosApi.WriteResult.Ok -> {
                                    dialog.dismiss()
                                    Sections.success(b.root, getString(R.string.party_deactivated))
                                    render()
                                }
                                is PosApi.WriteResult.NotSignedIn ->
                                    showImportReport(getString(R.string.parties_not_signed_in))
                                is PosApi.WriteResult.NetworkError ->
                                    showImportReport(getString(R.string.parties_network_error))
                                is PosApi.WriteResult.Rejected ->
                                    showImportReport(getString(R.string.party_deactivate_failed, result.message))
                            }
                        }
                    }
                    .setNegativeButton(R.string.close, null)
                    .show()
            }
        }
        dialog.show()

        viewLifecycleOwner.lifecycleScope.launch {
            val groups = withContext(Dispatchers.IO) { PosApi.fetchPartyGroups() }
            if (!isAdded || !editorScopeIsCurrent()) {
                dialog.dismiss()
                return@launch
            }
            if (groups == null) showGroupsUnavailable() else bindPartyGroups(groups)
        }
    }

    private fun showTransaction(party: PosApi.Party) {
        val isCustomer = party.partyType == PartyPolicy.PartyType.CUSTOMER.wire
        val kind = if (isCustomer) PartyTransactionPolicy.Kind.RECEIPT else PartyTransactionPolicy.Kind.PAYMENT
        val companyId = PosApi.currentCompanyId
        val sessionId = PosApi.currentSessionScopeId
        val appContext = requireContext().applicationContext
        val actorUserId = PosApi.currentSessionUserId
        val localSupplierWriter = !isCustomer && companyId != null && actorUserId != null &&
            OfflineDeviceKeyStore(appContext).isApprovedPrimaryWriter(companyId, actorUserId)
        val localCustomerWriter = isCustomer && companyId != null && actorUserId != null &&
            OfflineDeviceKeyStore(appContext).isApprovedPrimaryWriter(companyId, actorUserId)
        val content = DialogPartyTransactionBinding.inflate(layoutInflater)
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        var mode = PartyTransactionPolicy.Mode.CASH
        var allocationDocuments: List<PartyTransactionPolicy.OpenDocument>? = null
        var allocationDate: String? = null
        var selectedAllocations: List<PartyTransactionPolicy.InvoiceAllocation>? = null
        var selectedSettlements: List<LocalReceiptSettlement>? = null
        val cachedShop = PosApi.cachedShopForCurrentScope()
        val localSupplierOnAccountEnabled = localSupplierWriter &&
            LocalSupplierAdvancePolicy.canPostOnAccount(cachedShop?.linkPaymentsToInvoicesEnabled)
        var discountEnabled = !localSupplierWriter && !localCustomerWriter && cachedShop?.discountDuringPaymentEnabled == true
        var linkPaymentsEnabled = localCustomerWriter ||
            (!localSupplierWriter && !localCustomerWriter && (cachedShop?.linkPaymentsToInvoicesEnabled ?: true))
        fun companySessionIsCurrent(): Boolean = CustomerLookupPolicy.isCurrentScope(
            companyId, sessionId, PosApi.currentCompanyId, PosApi.currentSessionScopeId,
        )
        fun updateDiscountVisibility() {
            val visible = discountEnabled && linkPaymentsEnabled && PosApi.isAdmin
            content.partyTransactionDiscountLayout.visibility = if (visible) View.VISIBLE else View.GONE
            content.partyTransactionDiscountPreview.visibility = if (visible) View.VISIBLE else View.GONE
        }
        fun updateAllocationVisibility() {
            content.partyTransactionAllocate.visibility = if (linkPaymentsEnabled) View.VISIBLE else View.GONE
            if (linkPaymentsEnabled) {
                content.partyTransactionAllocationSummary.visibility =
                    if (selectedAllocations == null) View.GONE else View.VISIBLE
            } else {
                allocationDocuments = emptyList()
                allocationDate = today
                selectedAllocations = emptyList()
                content.partyTransactionAllocationSummary.visibility = View.VISIBLE
                content.partyTransactionAllocationSummary.setText(R.string.party_allocation_disabled_on_account)
            }
            updateDiscountVisibility()
        }
        content.partyModeCash.isChecked = true
        content.partyTransactionDate.setText(today)
        content.partyChequeDate.setText(today)
        updateAllocationVisibility()
        fun updateDiscountPreview() {
            val total = PartyTransactionPolicy.amountToPaise(content.partyTransactionAmount.text?.toString().orEmpty())
            val discountText = content.partyTransactionDiscount.text?.toString().orEmpty()
            val discount = if (discountText.isBlank()) 0L else PartyTransactionPolicy.amountToPaise(discountText)
            content.partyTransactionDiscountPreview.text = if (total != null && discount != null && discount < total) {
                getString(R.string.party_transaction_cash_after_discount, formatPaise(total - discount))
            } else {
                getString(R.string.party_transaction_discount_help)
            }
        }
        val discountWatcher = object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = updateDiscountPreview()
            override fun afterTextChanged(s: android.text.Editable?) = Unit
        }
        content.partyTransactionAmount.addTextChangedListener(discountWatcher)
        content.partyTransactionDiscount.addTextChangedListener(discountWatcher)
        fun updateChequeFields() {
            val visibility = if (mode == PartyTransactionPolicy.Mode.CHEQUE) View.VISIBLE else View.GONE
            content.partyChequeNumberLayout.visibility = visibility
            content.partyChequeBankLayout.visibility = visibility
            content.partyChequeDateLayout.visibility = visibility
        }
        content.partyTransactionMode.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            selectedSettlements = null
            content.partyTransactionSplitSummary.visibility = View.GONE
            mode = when (checkedId) {
                R.id.party_mode_bank -> PartyTransactionPolicy.Mode.BANK
                R.id.party_mode_upi -> PartyTransactionPolicy.Mode.UPI
                R.id.party_mode_card -> PartyTransactionPolicy.Mode.CARD
                R.id.party_mode_cheque -> PartyTransactionPolicy.Mode.CHEQUE
                else -> PartyTransactionPolicy.Mode.CASH
            }
            updateChequeFields()
        }
        content.partyTransactionSplit.visibility = if (localCustomerWriter || localSupplierOnAccountEnabled) View.VISIBLE else View.GONE
        content.partyTransactionSplit.setOnClickListener {
            val amountPaise = PartyTransactionPolicy.amountToPaise(content.partyTransactionAmount.text?.toString().orEmpty())
            if (amountPaise == null) {
                content.partyTransactionStatus.visibility = View.VISIBLE
                content.partyTransactionStatus.setText(R.string.party_split_settlement_invalid)
                return@setOnClickListener
            }
            if (mode == PartyTransactionPolicy.Mode.CHEQUE) {
                content.partyTransactionMode.check(R.id.party_mode_cash)
            }
            showReceiptSplitSettlementEditor(amountPaise, selectedSettlements) { rows ->
                selectedSettlements = rows
                val rendered = rows.joinToString(" · ") { "${it.mode}: ${formatPaise(it.amountPaise)}" }
                content.partyTransactionSplitSummary.visibility = View.VISIBLE
                content.partyTransactionSplitSummary.text = getString(R.string.party_split_settlement_summary, rendered)
                content.partyTransactionStatus.visibility = View.GONE
            }
        }
        content.partyTransactionAllocate.setOnClickListener {
            if (!linkPaymentsEnabled) return@setOnClickListener
            if (!companySessionIsCurrent()) return@setOnClickListener
            val amountPaise = PartyTransactionPolicy.amountToPaise(
                content.partyTransactionAmount.text?.toString().orEmpty(),
            )
            val txnDate = content.partyTransactionDate.text?.toString().orEmpty()
            if (amountPaise == null || !PartyTransactionPolicy.isValidIsoDate(txnDate)) {
                content.partyTransactionStatus.visibility = View.VISIBLE
                content.partyTransactionStatus.text = getString(R.string.party_allocation_invalid)
                return@setOnClickListener
            }
            content.partyTransactionStatus.visibility = View.VISIBLE
            content.partyTransactionStatus.setText(R.string.parties_posting_transaction)
            viewLifecycleOwner.lifecycleScope.launch {
                val documents = withContext(Dispatchers.IO) {
                    if (localCustomerWriter) fetchLocalCustomerOpenAllocationDocuments(companyId!!, party.id, txnDate)
                    else fetchOpenAllocationDocuments(party.id, isCustomer, txnDate)
                }
                if (!isAdded || !companySessionIsCurrent()) return@launch
                if (documents == null) {
                    content.partyTransactionStatus.setText(R.string.party_allocation_load_failed)
                    return@launch
                }
                allocationDocuments = documents
                allocationDate = txnDate
                showAllocationEditor(amountPaise, documents, selectedAllocations) { allocations ->
                    selectedAllocations = allocations
                    val allocated = allocations.sumOf { it.amountPaise }
                    content.partyTransactionAllocationSummary.visibility = View.VISIBLE
                    content.partyTransactionAllocationSummary.text = getString(
                        R.string.party_allocation_saved,
                        formatPaise(allocated), formatPaise(amountPaise - allocated),
                    )
                    content.partyTransactionStatus.visibility = View.GONE
                }
                if (documents.isEmpty()) content.partyTransactionStatus.setText(R.string.party_allocation_none)
                else content.partyTransactionStatus.visibility = View.GONE
            }
        }

        val clientRef = UUID.randomUUID().toString()
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(if (isCustomer) R.string.parties_record_receipt else R.string.parties_record_payment)
            .setView(content.root)
            .setPositiveButton(R.string.parties_post_transaction, null)
            .setNegativeButton(R.string.close, null)
            .create()
        fun transactionScopeIsCurrent(): Boolean = dialog.isShowing && companySessionIsCurrent()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (!transactionScopeIsCurrent()) {
                    dialog.dismiss()
                    return@setOnClickListener
                }
                if (localSupplierWriter && !localSupplierOnAccountEnabled) {
                    content.partyTransactionStatus.visibility = View.VISIBLE
                    content.partyTransactionStatus.setText(R.string.party_supplier_payment_requires_on_account)
                    return@setOnClickListener
                }
                val amount = content.partyTransactionAmount.text?.toString().orEmpty()
                val date = content.partyTransactionDate.text?.toString().orEmpty()
                val narration = content.partyTransactionNarration.text?.toString().orEmpty()
                val problem = PartyTransactionPolicy.validate(kind, amount, date, narration)
                if (problem != null) {
                    content.partyTransactionStatus.visibility = View.VISIBLE
                    content.partyTransactionStatus.text = problem
                    return@setOnClickListener
                }
                val cheque = if (mode == PartyTransactionPolicy.Mode.CHEQUE) {
                    val number = content.partyChequeNumber.text?.toString().orEmpty()
                    val chequeDate = content.partyChequeDate.text?.toString().orEmpty()
                    val bank = content.partyChequeBank.text?.toString().orEmpty()
                    val chequeIssue = when {
                        !number.trim().matches(Regex("^[0-9]{1,20}$")) -> R.string.pos_cheque_error_number
                        !PartyTransactionPolicy.isValidIsoDate(chequeDate) -> R.string.pos_cheque_error_date
                        bank.trim().isEmpty() || bank.trim().length > 100 -> R.string.pos_cheque_error_bank
                        else -> null
                    }
                    val details = PartyTransactionPolicy.chequeDetails(number, chequeDate, bank)
                    if (chequeIssue != null || details == null) {
                        content.partyTransactionStatus.visibility = View.VISIBLE
                        content.partyTransactionStatus.setText(chequeIssue ?: R.string.pos_cheque_error_bank)
                        return@setOnClickListener
                    }
                    details
                } else null
                val amountPaise = PartyTransactionPolicy.amountToPaise(amount) ?: return@setOnClickListener
                val discountText = content.partyTransactionDiscount.text?.toString().orEmpty()
                val discountPaise = if (discountText.isBlank()) 0L
                    else PartyTransactionPolicy.amountToPaise(discountText)
                if (discountPaise == null || discountPaise < 0 || discountPaise >= amountPaise) {
                    content.partyTransactionStatus.visibility = View.VISIBLE
                    content.partyTransactionStatus.setText(R.string.party_transaction_discount_invalid)
                    return@setOnClickListener
                }
                content.partyTransactionStatus.visibility = View.VISIBLE
                content.partyTransactionStatus.setText(R.string.parties_posting_transaction)
                viewLifecycleOwner.lifecycleScope.launch {
                    val allocationsAndDocuments = if (localCustomerWriter) withContext(Dispatchers.IO) {
                        val documents = fetchLocalCustomerOpenAllocationDocuments(requireNotNull(companyId), party.id, date)
                        documents?.let { rows ->
                            rows to (selectedAllocations ?: PartyTransactionPolicy.fifoProposal(amountPaise, rows))
                        }
                    } else if (!LocalCustomerReceiptPolicy.shouldLoadAllocationDocuments(
                            localCustomerWriter, linkPaymentsEnabled,
                        )
                    ) {
                        emptyList<PartyTransactionPolicy.OpenDocument>() to
                            emptyList<PartyTransactionPolicy.InvoiceAllocation>()
                    } else withContext(Dispatchers.IO) {
                        val documents = allocationDocuments.takeIf { allocationDate == date }
                            ?: fetchOpenAllocationDocuments(party.id, isCustomer, date)
                        documents?.let { rows ->
                            val allocations = selectedAllocations
                                ?: PartyTransactionPolicy.fifoProposal(amountPaise, rows)
                            rows to allocations
                        }
                    }
                    if (!isAdded || !transactionScopeIsCurrent()) {
                        dialog.dismiss()
                        return@launch
                    }
                    if (allocationsAndDocuments == null) {
                        content.partyTransactionStatus.setText(R.string.party_allocation_load_failed)
                        return@launch
                    }
                    val (documents, allocations) = allocationsAndDocuments
                    if (!PartyTransactionPolicy.validAllocations(amountPaise, documents, allocations)) {
                        content.partyTransactionStatus.setText(R.string.party_allocation_invalid)
                        return@launch
                    }
                    if (localCustomerWriter && allocations.isEmpty() &&
                        !LocalCustomerReceiptPolicy.canPostUnallocatedReceipt(cachedShop?.linkPaymentsToInvoicesEnabled)
                    ) {
                        content.partyTransactionStatus.visibility = View.VISIBLE
                        content.partyTransactionStatus.setText(R.string.party_customer_receipt_requires_allocation)
                        return@launch
                    }
                    if (discountPaise > 0 && !PartyTransactionPolicy.validFullSettlement(
                            amountPaise, documents, allocations,
                        )
                    ) {
                        content.partyTransactionStatus.visibility = View.VISIBLE
                        content.partyTransactionStatus.setText(R.string.party_transaction_discount_full_invoice)
                        return@launch
                    }
                    allocationDocuments = documents
                    allocationDate = date
                    selectedAllocations = allocations
                    val allocated = allocations.sumOf { it.amountPaise }
                    content.partyTransactionAllocationSummary.visibility = View.VISIBLE
                    content.partyTransactionAllocationSummary.text = getString(
                        R.string.party_allocation_saved,
                        formatPaise(allocated), formatPaise(amountPaise - allocated),
                    )
                    val result = withContext(Dispatchers.IO) {
                        if (localSupplierWriter || localCustomerWriter) {
                            if (localCustomerWriter && discountPaise != 0L) {
                                return@withContext PosApi.WriteResult.Rejected(409, "Settlement discounts are not enabled for local customer receipts")
                            }
                            if (localSupplierWriter && (discountPaise != 0L || allocations.isNotEmpty())) {
                                return@withContext PosApi.WriteResult.Rejected(409, "Local supplier payments are on-account only; invoice allocation and discount are not enabled")
                            }
                            val scope = requireNotNull(companyId)
                            val actor = requireNotNull(actorUserId)
                            val db = PosDb.get(appContext)
                            if (db.dao().localBootstrapState(scope)?.ready != true) {
                                PosApi.WriteResult.Rejected(409, "Complete company setup is required before local posting")
                            } else if (localSupplierWriter) {
                                try {
                                    LocalLedgerRepository(db).postSupplierAdvancePayment(
                                        LocalSupplierAdvanceDraft(
                                            scope = scope,
                                            clientRef = clientRef,
                                            amountPaise = amountPaise,
                                            date = date,
                                            mode = if (selectedSettlements == null) mode.wire else "split",
                                            narration = narration,
                                            actorUserId = actor,
                                            partyId = party.id,
                                            partyName = party.name,
                                            cheque = cheque,
                                            settlements = selectedSettlements.orEmpty(),
                                            postedAtMillis = System.currentTimeMillis(),
                                            linkPaymentsToInvoicesEnabled = cachedShop?.linkPaymentsToInvoicesEnabled,
                                        ),
                                    )
                                    PosApi.WriteResult.Ok
                                } catch (failure: IllegalArgumentException) {
                                    PosApi.WriteResult.Rejected(400, failure.message ?: "Supplier payment is invalid")
                                } catch (failure: IllegalStateException) {
                                    PosApi.WriteResult.Rejected(409, failure.message ?: "Supplier payment could not be posted")
                                }
                            } else {
                                try {
                                    val paymentIn = LocalLedgerRepository(db).postCustomerReceipt(
                                        LocalCustomerReceiptDraft(
                                            scope = scope,
                                            clientRef = clientRef,
                                            amountPaise = amountPaise,
                                            date = date,
                                            mode = if (selectedSettlements == null) mode.wire else "split",
                                            narration = narration,
                                            actorUserId = actor,
                                            partyId = party.id,
                                            partyName = party.name,
                                            paymentInSeries = cachedShop?.paymentInSeries ?: "RCV",
                                            financialYearStart = cachedShop?.financialYearStart ?: "04-01",
                                            linkPaymentsToInvoicesEnabled = cachedShop?.linkPaymentsToInvoicesEnabled,
                                            cheque = cheque,
                                            allocations = allocations,
                                            settlements = selectedSettlements.orEmpty(),
                                            postedAtMillis = System.currentTimeMillis(),
                                        ),
                                    )
                                    PosApi.WriteResult.Ok
                                } catch (failure: IllegalArgumentException) {
                                    PosApi.WriteResult.Rejected(400, failure.message ?: "Customer receipt is invalid")
                                } catch (failure: IllegalStateException) {
                                    PosApi.WriteResult.Rejected(409, failure.message ?: "Customer receipt could not be posted")
                                }
                            }
                        } else if (isCustomer) {
                            PosApi.recordPartyReceipt(
                                party.id, mode, amountPaise, date, clientRef, narration, cheque, allocations, discountPaise,
                            )
                        } else {
                            PosApi.recordPartyPayment(
                                party.id, mode, amountPaise, date, clientRef, narration, cheque, allocations, discountPaise,
                            )
                        }
                    }
                    if (!isAdded || !transactionScopeIsCurrent()) {
                        dialog.dismiss()
                        return@launch
                    }
                    when (result) {
                        is PosApi.WriteResult.Ok -> {
                            Sections.success(b.root, getString(R.string.parties_transaction_posted))
                            dialog.dismiss()
                            showLedger(party)
                        }
                        is PosApi.WriteResult.NotSignedIn ->
                            content.partyTransactionStatus.setText(R.string.parties_not_signed_in)
                        is PosApi.WriteResult.NetworkError ->
                            content.partyTransactionStatus.setText(R.string.parties_network_error)
                        is PosApi.WriteResult.Rejected ->
                            content.partyTransactionStatus.text = getString(R.string.parties_transaction_failed, result.message)
                    }
                }
            }
        }
        dialog.show()
        if (!localSupplierWriter && !localCustomerWriter) {
            viewLifecycleOwner.lifecycleScope.launch {
                val current = withContext(Dispatchers.IO) { PosApi.fetchShop() }
                if (!isAdded || !dialog.isShowing || !companySessionIsCurrent()) return@launch
                if (current != null) {
                    discountEnabled = current.discountDuringPaymentEnabled
                    val wasLinkingEnabled = linkPaymentsEnabled
                    linkPaymentsEnabled = current.linkPaymentsToInvoicesEnabled
                    if (!wasLinkingEnabled && linkPaymentsEnabled) {
                        allocationDocuments = null
                        allocationDate = null
                        selectedAllocations = null
                    }
                    updateAllocationVisibility()
                }
            }
        }
    }

    private fun fetchOpenAllocationDocuments(
        partyId: Int,
        isCustomer: Boolean,
        asOfDate: String,
    ): List<PartyTransactionPolicy.OpenDocument>? {
        val source = if (isCustomer) "invoices" else "purchases"
        val raw = PosApi.fetchReport(
            "/reports/party-invoice-balances?from=1970-01-01&to=$asOfDate&as_of=$asOfDate",
        ) ?: return null
        return runCatching {
            val rows = JSONObject(raw).optJSONArray(source) ?: return null
            buildList {
                for (index in 0 until rows.length()) {
                    val row = rows.optJSONObject(index) ?: continue
                    if (row.optInt("party_id") != partyId) continue
                    val outstanding = row.optLong("outstanding_paise")
                    if (outstanding <= 0L) continue
                    val reference = if (isCustomer) row.optString("sale_ref")
                    else row.optLong("purchase_id").takeIf { it > 0 }?.toString().orEmpty()
                    if (reference.isBlank()) continue
                    add(PartyTransactionPolicy.OpenDocument(
                        reference,
                        row.optString(if (isCustomer) "invoice_date" else "purchase_date"),
                        outstanding,
                    ))
                }
            }.sortedWith(compareBy<PartyTransactionPolicy.OpenDocument> { it.date }.thenBy { it.reference })
        }.getOrNull()
    }

    private suspend fun fetchLocalCustomerOpenAllocationDocuments(
        companyId: String,
        partyId: Int,
        asOfDate: String,
    ): List<PartyTransactionPolicy.OpenDocument>? = runCatching {
        PosDb.get(requireContext().applicationContext).dao().localCustomerOpenInvoices(companyId, partyId.toString(), asOfDate)
            .map { PartyTransactionPolicy.OpenDocument(it.reference, it.date, it.outstandingPaise) }
    }.getOrNull()

    private fun showAllocationEditor(
        amountPaise: Long,
        documents: List<PartyTransactionPolicy.OpenDocument>,
        current: List<PartyTransactionPolicy.InvoiceAllocation>?,
        onSave: (List<PartyTransactionPolicy.InvoiceAllocation>) -> Unit,
    ) {
        if (documents.isEmpty()) return
        val saved = current?.associateBy { it.documentRef }
            ?: PartyTransactionPolicy.fifoProposal(amountPaise, documents).associateBy { it.documentRef }
        val fields = mutableListOf<Pair<PartyTransactionPolicy.OpenDocument, EditText>>()
        val rows = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(8))
        }
        rows.addView(TextView(requireContext()).apply {
            text = getString(R.string.party_allocation_help)
            setPadding(0, 0, 0, dp(8))
        })
        for (document in documents) {
            rows.addView(TextView(requireContext()).apply {
                text = getString(
                    R.string.party_allocation_row,
                    document.reference,
                    document.date,
                    IndianNumberPolicy.currencyFromPaise(document.outstandingPaise),
                )
                setPadding(0, dp(8), 0, 0)
            })
            val input = com.google.android.material.textfield.TextInputEditText(requireContext()).apply {
                hint = getString(R.string.party_allocation_amount_hint)
                inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
                val value = saved[document.reference]?.amountPaise
                if (value != null && value > 0) setText(BigDecimal.valueOf(value, 2).toPlainString())
            }
            val field = com.google.android.material.textfield.TextInputLayout(requireContext()).apply {
                addView(input)
            }
            rows.addView(field)
            fields += document to input
        }
        val scroll = ScrollView(requireContext()).apply {
            addView(rows)
            layoutParams = LinearLayout.LayoutParams(-1, dp(420))
        }
        val editor = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.party_allocation_title)
            .setView(scroll)
            .setNegativeButton(R.string.close, null)
            .setPositiveButton(android.R.string.ok, null)
            .create()
        editor.setOnShowListener {
            editor.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val allocations = mutableListOf<PartyTransactionPolicy.InvoiceAllocation>()
                for ((document, field) in fields) {
                    val value = field.text?.toString()?.trim().orEmpty()
                    if (value.isEmpty()) continue
                    val paise = PartyTransactionPolicy.amountToPaise(value)
                        ?: run {
                            field.error = getString(R.string.party_allocation_invalid)
                            return@setOnClickListener
                        }
                    field.error = null
                    allocations += PartyTransactionPolicy.InvoiceAllocation(document.reference, paise)
                }
                if (!PartyTransactionPolicy.validAllocations(amountPaise, documents, allocations)) {
                    rows.announceForAccessibility(getString(R.string.party_allocation_invalid))
                    return@setOnClickListener
                }
                editor.dismiss()
                onSave(allocations)
            }
        }
        editor.show()
    }

    private fun showReceiptSplitSettlementEditor(
        receiptAmountPaise: Long,
        current: List<LocalReceiptSettlement>?,
        onSave: (List<LocalReceiptSettlement>) -> Unit,
    ) {
        val context = requireContext()
        val rows = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(8))
        }
        rows.addView(TextView(context).apply {
            text = getString(R.string.party_split_settlement_edit)
            setPadding(0, 0, 0, dp(8))
        })
        val modes = listOf("cash" to R.string.party_mode_cash, "bank" to R.string.party_mode_bank,
            "upi" to R.string.party_mode_upi, "card" to R.string.party_mode_card)
        val previous = current.orEmpty().associateBy { it.mode }
        val fields = modes.map { (mode, label) ->
            rows.addView(TextView(context).apply {
                setText(label)
                setPadding(0, dp(6), 0, 0)
            })
            val input = com.google.android.material.textfield.TextInputEditText(context).apply {
                inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
                previous[mode]?.let { setText(BigDecimal.valueOf(it.amountPaise, 2).toPlainString()) }
            }
            rows.addView(com.google.android.material.textfield.TextInputLayout(context).apply { addView(input) })
            mode to input
        }
        val scroll = ScrollView(context).apply {
            addView(rows)
            layoutParams = LinearLayout.LayoutParams(-1, dp(380))
        }
        val editor = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.party_split_settlement_action)
            .setView(scroll)
            .setNegativeButton(R.string.close, null)
            .setPositiveButton(android.R.string.ok, null)
            .create()
        editor.setOnShowListener {
            editor.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val settlements = mutableListOf<LocalReceiptSettlement>()
                for ((mode, field) in fields) {
                    val raw = field.text?.toString()?.trim().orEmpty()
                    if (raw.isEmpty()) continue
                    val amount = PartyTransactionPolicy.amountToPaise(raw)
                    if (amount == null) {
                        field.error = getString(R.string.party_split_settlement_invalid)
                        return@setOnClickListener
                    }
                    settlements += LocalReceiptSettlement(mode, amount)
                }
                val valid = runCatching {
                    LocalCustomerReceiptPolicy.validateSettlements(receiptAmountPaise, settlements)
                }.isSuccess
                if (!valid) {
                    rows.announceForAccessibility(getString(R.string.party_split_settlement_invalid))
                    return@setOnClickListener
                }
                editor.dismiss()
                onSave(settlements)
            }
        }
        editor.show()
    }

    private fun formatPaise(value: Long): String =
        IndianNumberPolicy.currencyFromPaise(value)

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun importCsv(uri: Uri) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.party_import_opening_direction_title)
            .setMessage(R.string.party_import_opening_direction_hint)
            .setPositiveButton(R.string.party_import_opening_direction_debit) { _, _ ->
                importCsv(uri, "customer", "dr")
            }
            .setNeutralButton(R.string.party_import_opening_direction_credit) { _, _ ->
                importCsv(uri, "customer", "cr")
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun importCsv(uri: Uri, partyType: String, openingBalanceDir: String) {
        val companyId = PosApi.currentCompanyId
        val sessionId = PosApi.currentSessionScopeId
        val progress = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.party_import)
            .setMessage(R.string.party_import_preview_working)
            .setCancelable(false)
            .create()
        progress.show()
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val upload = withContext(Dispatchers.IO) {
                    val upload = ImportFileReader.read(requireContext(), uri)
                    upload
                }
                if (!isAdded || !CustomerLookupPolicy.isCurrentScope(
                        companyId, sessionId, PosApi.currentCompanyId, PosApi.currentSessionScopeId,
                    )
                ) return@launch
                val result = withContext(Dispatchers.IO) {
                    if (!CustomerLookupPolicy.isCurrentScope(
                            companyId, sessionId, PosApi.currentCompanyId, PosApi.currentSessionScopeId,
                        )
                    ) PosApi.PartyImportResult.NotSignedIn
                    else PosApi.previewParties(upload.bytes, upload.contentType, partyType, openingBalanceDir)
                }
                progress.dismiss()
                if (!isAdded || !CustomerLookupPolicy.isCurrentScope(
                        companyId, sessionId, PosApi.currentCompanyId, PosApi.currentSessionScopeId,
                    )
                ) return@launch
                when (result) {
                    is PosApi.PartyImportResult.Preview -> showPartyImportPreview(
                        result, upload, partyType, openingBalanceDir, companyId, sessionId,
                    )
                    is PosApi.PartyImportResult.Ok -> showImportReport(getString(R.string.party_import_preview_failed))
                    PosApi.PartyImportResult.NotSignedIn ->
                        showImportReport(getString(R.string.parties_not_signed_in))
                    is PosApi.PartyImportResult.NetworkError ->
                        showImportReport(getString(R.string.party_import_network_error, result.message))
                    is PosApi.PartyImportResult.Rejected -> showImportReport(
                        getString(
                            R.string.party_import_failed,
                            ImportReportPolicy.failureText(result.message, result.issues),
                        ),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                progress.dismiss()
                if (isAdded && CustomerLookupPolicy.isCurrentScope(
                        companyId, sessionId, PosApi.currentCompanyId, PosApi.currentSessionScopeId,
                    )
                ) showImportReport(e.message ?: getString(R.string.party_import_empty))
            } finally {
                progress.dismiss()
            }
        }
    }

    private fun showPartyImportPreview(
        preview: PosApi.PartyImportResult.Preview,
        upload: ImportFileReader.Upload,
        partyType: String,
        openingBalanceDir: String,
        companyId: String?,
        sessionId: String?,
    ) {
        val lines = buildList {
            add(getString(R.string.party_import_preview_counts, preview.newRows, preview.updatedRows, preview.issues.size))
            preview.rowSummary.forEach { add(it) }
            if (preview.issues.isNotEmpty()) {
                add("")
                add(ImportReportPolicy.summary(preview.issues, maxShown = preview.issues.size))
            }
        }.joinToString("\n")
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.party_import_preview_title)
            .setMessage(lines)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.party_import_confirm, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).isEnabled =
                preview.newRows + preview.updatedRows > 0
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (!CustomerLookupPolicy.isCurrentScope(
                        companyId, sessionId, PosApi.currentCompanyId, PosApi.currentSessionScopeId,
                    )
                ) {
                    dialog.dismiss()
                    return@setOnClickListener
                }
                dialog.dismiss()
                importPartiesConfirmed(upload, partyType, openingBalanceDir, companyId, sessionId)
            }
        }
        dialog.show()
    }

    private fun importPartiesConfirmed(
        upload: ImportFileReader.Upload,
        partyType: String,
        openingBalanceDir: String,
        companyId: String?,
        sessionId: String?,
    ) {
        if (!CustomerLookupPolicy.isCurrentScope(
                companyId, sessionId, PosApi.currentCompanyId, PosApi.currentSessionScopeId,
            )
        ) return
        val progress = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.party_import)
            .setMessage(R.string.party_import_working)
            .setCancelable(false)
            .create()
        progress.show()
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    if (!CustomerLookupPolicy.isCurrentScope(
                            companyId, sessionId, PosApi.currentCompanyId, PosApi.currentSessionScopeId,
                        )
                    ) PosApi.PartyImportResult.NotSignedIn
                    else PosApi.importParties(upload.bytes, upload.contentType, partyType, openingBalanceDir)
                }
                progress.dismiss()
                if (!isAdded || !CustomerLookupPolicy.isCurrentScope(
                        companyId, sessionId, PosApi.currentCompanyId, PosApi.currentSessionScopeId,
                    )
                ) return@launch
                when (result) {
                    is PosApi.PartyImportResult.Ok -> {
                        searchQuery = ""
                        selectedType = null
                        launch { refreshImportedCustomerCache(companyId, sessionId) }
                        val message = getString(
                            R.string.party_import_success,
                            result.created,
                            result.updated,
                            result.totalRows,
                            result.errors,
                            ImportReportPolicy.summary(result.issues + result.warnings).let {
                                if (it.isBlank()) "" else "\n$it"
                            },
                        )
                        render()
                        showImportReport(message)
                    }
                    PosApi.PartyImportResult.NotSignedIn ->
                        showImportReport(getString(R.string.parties_not_signed_in))
                    is PosApi.PartyImportResult.NetworkError ->
                        showImportReport(getString(R.string.party_import_network_error, result.message))
                    is PosApi.PartyImportResult.Rejected ->
                        showImportReport(
                            getString(
                                R.string.party_import_failed,
                                ImportReportPolicy.failureText(result.message, result.issues),
                            ),
                        )
                    is PosApi.PartyImportResult.Preview ->
                        showImportReport(getString(R.string.party_import_preview_failed))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                progress.dismiss()
                if (isAdded && CustomerLookupPolicy.isCurrentScope(
                        companyId, sessionId, PosApi.currentCompanyId, PosApi.currentSessionScopeId,
                    )
                ) showImportReport(e.message ?: getString(R.string.party_import_empty))
            } finally {
                progress.dismiss()
            }
        }
    }

    /** Keep the POS's offline customer list aligned with customers just imported. */
    private suspend fun refreshImportedCustomerCache(expectedCompanyId: String?, expectedSessionId: String?) {
        if (!CustomerLookupPolicy.isCurrentScope(
                expectedCompanyId, expectedSessionId, PosApi.currentCompanyId, PosApi.currentSessionScopeId,
            )
        ) return
        val scope = PosApi.customerCacheScope ?: return
        val sessionId = PosApi.customerLookupSessionId ?: return
        val result = SuspendFallbackPolicy.capture {
            withContext(Dispatchers.IO) { PosApi.fetchCustomers() }
        }.getOrNull() ?: return
        if (result !is PosApi.CustomerLookupResult.Loaded ||
            result.sessionId != sessionId ||
            scope != PosApi.customerCacheScope ||
            !CustomerLookupPolicy.isCurrentScope(
                expectedCompanyId, expectedSessionId, PosApi.currentCompanyId, PosApi.currentSessionScopeId,
            )
        ) return

        SuspendFallbackPolicy.capture {
            PosDb.get(requireContext()).dao().replaceCustomerCache(
                scope,
                result.customers.map { CustomerEntity(scope, it.id, it.code, it.name) },
            )
        }
    }

    private fun showImportReport(message: CharSequence) {
        if (!isAdded) return
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.import_report_title)
            .setMessage(message)
            .setPositiveButton(R.string.close, null)
            .show()
    }

    private fun saveTemplate(uri: Uri, csv: String) {
        runCatching { ImportTemplatePolicy.write(requireContext(), uri, csv) }
            .onSuccess {
                Sections.success(b.root, getString(R.string.import_template_saved))
            }
            .onFailure {
                Toast.makeText(requireContext(), R.string.import_template_save_failed, Toast.LENGTH_LONG).show()
            }
    }

    private fun launchDocumentPicker(launch: () -> Unit) {
        val shell = activity as? ShellActivity
        if (shell == null) launch() else shell.launchDocumentPicker(launch)
    }

    companion object {
        private const val ARG_CREATE_ON_OPEN = "create_party_on_open"
        private const val ARG_IMPORT_ON_OPEN = "import_party_on_open"
        private const val ARG_OPEN_LEDGER_PARTY_ID = "open_ledger_party_id"

        fun newInstance(createOnOpen: Boolean = false, importOnOpen: Boolean = false) = PartiesFragment().apply {
            arguments = Bundle().apply {
                putBoolean(ARG_CREATE_ON_OPEN, createOnOpen)
                putBoolean(ARG_IMPORT_ON_OPEN, importOnOpen)
            }
        }

        fun newInstanceForLedger(partyId: Int) = PartiesFragment().apply {
            arguments = Bundle().apply { putInt(ARG_OPEN_LEDGER_PARTY_ID, partyId) }
        }
    }
}
