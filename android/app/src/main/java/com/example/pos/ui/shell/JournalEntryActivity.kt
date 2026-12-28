package com.example.pos.ui.shell

import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import com.example.pos.R
import com.example.pos.data.CachedPartyEntity
import com.example.pos.data.LocalLedgerAccountEntity
import com.example.pos.data.PosDb
import com.example.pos.ledger.LocalInvoiceNumberPolicy
import com.example.pos.ledger.LocalJournalLine
import com.example.pos.ledger.LocalJournalVoucherDraft
import com.example.pos.ledger.LocalLedgerRepository
import com.example.pos.ledger.LocalManualJournalPolicy
import com.example.pos.net.PosApi
import com.example.pos.sync.OfflineDeviceKeyStore
import com.example.pos.ui.IndianNumberPolicy
import com.example.pos.ui.ThemeManager
import com.example.pos.ui.displayName
import com.example.pos.ui.masterRecordName
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import java.math.BigDecimal
import java.math.RoundingMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Dedicated full-screen journal voucher editor. */
class JournalEntryActivity : AppCompatActivity() {
    private data class Row(
        val side: Int,
        var accountCode: String,
        val card: MaterialCardView,
        val amount: TextInputEditText,
        val partyButton: MaterialButton,
        var partyId: Int? = null,
    )

    private data class InitialData(
        val accounts: List<PosApi.JournalAccount>,
        val parties: List<PosApi.Party>,
        val partyListAvailable: Boolean,
    )

    private lateinit var root: LinearLayout
    private lateinit var content: LinearLayout
    private val chart = mutableListOf<PosApi.JournalAccount>()
    private val postable = mutableListOf<PosApi.JournalAccount>()
    private val selectable = mutableListOf<PosApi.JournalAccount>()
    private val parties = mutableListOf<PosApi.Party>()
    private var partyListAvailable = false
    private val rows = mutableListOf<Row>()
    private var companyId: String? = null
    private var sessionId: String? = null
    private var debitRows: LinearLayout? = null
    private var creditRows: LinearLayout? = null
    private var debitTotal: TextView? = null
    private var creditTotal: TextView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager(this).apply(this)
        super.onCreate(savedInstanceState)
        window.setFlags(
            android.view.WindowManager.LayoutParams.FLAG_SECURE,
            android.view.WindowManager.LayoutParams.FLAG_SECURE,
        )
        PosApi.restoreSession(this)
        companyId = PosApi.currentCompanyId
        sessionId = PosApi.customerLookupSessionId
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ContextCompat.getColor(this@JournalEntryActivity, R.color.color_surface_base))
        }
        setContentView(root)
        if (!PosApi.signedIn || !PosApi.isAdmin) {
            Toast.makeText(this, R.string.home_add_transaction_admin_required, Toast.LENGTH_LONG).show()
            finish()
            return
        }
        showLoading()
        lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                val scope = companyId.orEmpty()
                val dao = PosDb.get(applicationContext).dao()
                val cached = dao.localLedgerAccounts(scope).map { PosApi.JournalAccount(it.accountCode, it.name, it.type) }
                val fetched = if (PosApi.configured) PosApi.fetchJournalAccounts() else null
                val loadedAccounts = fetched?.takeIf { it.isNotEmpty() } ?: cached
                if (!fetched.isNullOrEmpty() && scope.isNotBlank()) {
                    dao.mergeLocalLedgerAccounts(scope, fetched.filterNot { it.isGroup }.map {
                        LocalLedgerAccountEntity(scope, it.code, it.name, it.type)
                    })
                }
                val cachedPartyRows = dao.companyParties(scope)
                val fetchedParties = if (PosApi.configured) PosApi.fetchParties() else null
                val loadedParties = fetchedParties ?: cachedPartyRows.map { row ->
                    PosApi.Party(row.id, row.code, row.name, row.partyType, row.gstin, row.phone, row.groupId,
                        openingBalancePaise = row.openingBalancePaise, openingBalanceDir = row.openingBalanceDir,
                        openingBalanceAsOn = row.openingBalanceAsOn)
                }
                if (fetchedParties != null && scope.isNotBlank()) {
                    dao.upsertCompanyParties(fetchedParties.map { party ->
                        CachedPartyEntity(
                            scope = scope,
                            id = party.id,
                            code = party.code,
                            name = party.name,
                            partyType = party.partyType,
                            gstin = party.gstin,
                            phone = party.phone,
                            groupId = party.groupId,
                            lastTransactionDate = party.lastTransactionDate,
                            openingBalancePaise = party.openingBalancePaise,
                            openingBalanceDir = party.openingBalanceDir,
                            openingBalanceAsOn = party.openingBalanceAsOn,
                        )
                    })
                }
                if (scope.isNotBlank()) {
                    val date = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kolkata"))
                    val settings = dao.localShopSnapshot(scope)?.settingsJson.orEmpty()
                    val fyStart = runCatching { org.json.JSONObject(settings).optString("financial_year_start", "04-01") }.getOrDefault("04-01")
                    val fy = runCatching { LocalInvoiceNumberPolicy.financialYear(date, fyStart) }.getOrNull()
                    if (fy != null && dao.localVoucherCounter(scope, fy, "JV") == null) {
                        PosApi.fetchOfflineJournalCounter(date.toString())?.takeIf { it.companyId == scope }?.let { counter ->
                            dao.refreshLocalVoucherCounter(scope, counter.financialYear, "JV", counter.nextNumber, postedType = "journal", isLocked = counter.isLocked)
                        }
                    }
                }
                InitialData(
                    accounts = loadedAccounts,
                    parties = loadedParties,
                    partyListAvailable = fetchedParties != null || cachedPartyRows.isNotEmpty(),
                )
            }
            if (isFinishing || isDestroyed || !scopeIsCurrent()) return@launch
            if (loaded.accounts.isEmpty()) {
                showFailure(getString(R.string.journal_entry_accounts_unavailable), retry = { recreate() })
                return@launch
            }
            chart.clear()
            chart += loaded.accounts
            postable.clear()
            postable += loaded.accounts.filterNot { it.isGroup }
            selectable.clear()
            selectable += loaded.accounts
                .sortedWith(compareBy<PosApi.JournalAccount> { it.parentCode != null }.thenBy { it.code })
            parties.clear()
            parties += loaded.parties
            partyListAvailable = loaded.partyListAvailable
            if (postable.isEmpty()) {
                showFailure(getString(R.string.journal_entry_accounts_unavailable), retry = { recreate() })
            } else renderEditor()
        }
    }

    private fun showLoading() {
        root.removeAllViews()
        root.addView(header())
        root.addView(TextView(this).apply {
            text = getString(R.string.report_loading_body)
            setPadding(dp(20), dp(24), dp(20), dp(24))
        })
    }

    private fun showFailure(message: String, retry: () -> Unit) {
        root.removeAllViews()
        root.addView(header())
        root.addView(TextView(this).apply {
            text = message
            setPadding(dp(20), dp(24), dp(20), dp(16))
        })
        root.addView(MaterialButton(this).apply {
            setText(R.string.company_users_retry)
            setOnClickListener { retry() }
        }, pageParams())
    }

    private fun header(): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(12), dp(8), dp(16), dp(8))
        addView(MaterialButton(this@JournalEntryActivity, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            setText(R.string.close)
            setOnClickListener { finish() }
        })
        addView(TextView(this@JournalEntryActivity).apply {
            text = getString(R.string.journal_entry_title)
            setTextAppearance(R.style.TextAppearance_Hisab_Title)
            setPadding(dp(12), 0, 0, 0)
        })
    }

    private fun renderEditor() {
        root.removeAllViews()
        root.addView(header())
        val scroll = androidx.core.widget.NestedScrollView(this).apply { isFillViewport = true }
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(16))
        }
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        val banner = MaterialCardView(this).apply {
            radius = dp(16).toFloat()
            cardElevation = 0f
            strokeWidth = dp(1)
            setStrokeColor(ContextCompat.getColor(context, R.color.color_border))
            setCardBackgroundColor(ContextCompat.getColor(context, R.color.color_surface_container))
            setContentPadding(dp(16), dp(14), dp(16), dp(14))
        }
        banner.addView(TextView(this).apply {
            text = getString(R.string.journal_entry_new_voucher)
            setTextAppearance(R.style.TextAppearance_Hisab_Title)
        })
        content.addView(banner, pageParams(bottom = 12))
        val date = input(getString(R.string.journal_entry_date), InputType.TYPE_CLASS_TEXT).apply {
            setText(java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kolkata")).format(
                java.time.format.DateTimeFormatter.ofPattern("dd-MMM-uuuu", java.util.Locale.ENGLISH),
            ))
        }
        content.addView(dateLayout(getString(R.string.journal_entry_date), date))
        content.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            setText(R.string.journal_entry_add_chart_account)
            setTextColor(MaterialColors.getColor(context, com.google.android.material.R.attr.colorPrimary, 0))
            setOnClickListener { createChartAccount(null) }
        }, pageParams(top = 4, bottom = 8))
        section(getString(R.string.journal_entry_debit_lines), "Dr")
        debitRows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(debitRows)
        content.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            setText(R.string.journal_entry_add_debit)
            setOnClickListener { addRow(0) }
        }, pageParams(bottom = 8))
        section(getString(R.string.journal_entry_credit_lines), "Cr")
        creditRows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(creditRows)
        content.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            setText(R.string.journal_entry_add_credit)
            setOnClickListener { addRow(1) }
        }, pageParams(bottom = 8))
        val totals = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.panel_background)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        totals.addView(TextView(this).apply {
            text = getString(R.string.journal_entry_total)
            setTextAppearance(R.style.TextAppearance_Hisab_Title)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        debitTotal = TextView(this).apply { gravity = Gravity.END }
        creditTotal = TextView(this).apply { gravity = Gravity.END }
        totals.addView(debitTotal, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        totals.addView(creditTotal, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        content.addView(totals, pageParams(top = 8, bottom = 8))
        val narration = input(getString(R.string.journal_entry_narration), InputType.TYPE_CLASS_TEXT)
        narration.setSingleLine(false)
        val narrationField = dateLayout(getString(R.string.journal_entry_narration), narration)
        content.addView(narrationField)
        addRow(0)
        addRow(1)
        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(16), dp(8), dp(16), dp(12))
        }
        footer.addView(MaterialButton(this).apply {
            setText(R.string.journal_entry_add)
            setOnClickListener {
                save(date.text?.toString().orEmpty(), narrationField.editText?.text?.toString().orEmpty(), narrationField)
            }
        }, LinearLayout.LayoutParams(0, dp(52), 1f))
        footer.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            setText(R.string.journal_entry_history)
            setOnClickListener { showHistory() }
        }, LinearLayout.LayoutParams(0, dp(52), 1f).apply { leftMargin = dp(8) })
        root.addView(footer)
        updateTotals()
    }

    private fun addRow(side: Int) {
        if (rows.size >= 100) return
        val fallback = postable.getOrNull(if (side == 1) minOf(1, postable.lastIndex) else 0) ?: postable.first()
        val selected = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Search ledger · ${accountLabel(fallback)}"
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
        }
        val amount = input(getString(R.string.journal_entry_amount), InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL).apply {
            setSingleLine(true)
            doAfterTextChanged { updateTotals() }
        }
        val party = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            visibility = View.GONE
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
        }
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val row = Row(side, fallback.code, MaterialCardView(this), amount, party)
        body.addView(selected)
        body.addView(party, pageParams(top = 4))
        body.addView(amountLayout(amount))
        row.card.apply {
            radius = dp(12).toFloat()
            cardElevation = 0f
            strokeWidth = dp(1)
            setStrokeColor(ContextCompat.getColor(context, R.color.color_border))
            setCardBackgroundColor(ContextCompat.getColor(context, R.color.color_surface_container))
            setContentPadding(dp(12), dp(8), dp(12), dp(8))
            addView(body)
        }
        // Keep the picker on the card and bind after row state exists.
        selected.setOnClickListener { chooseLedger(row, selected) }
        party.setOnClickListener { chooseParty(row) }
        updatePartyButton(row)
        rows += row
        (if (side == 0) debitRows else creditRows)?.addView(row.card, pageParams(top = 4, bottom = 8))
    }

    private fun chooseLedger(row: Row, button: MaterialButton? = null) {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(4), dp(20), dp(8))
        }
        val searchLayout = TextInputLayout(this).apply {
            hint = getString(R.string.journal_entry_search_ledger)
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
            endIconMode = TextInputLayout.END_ICON_CLEAR_TEXT
        }
        val search = TextInputEditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine(true)
        }
        searchLayout.addView(search)
        content.addView(searchLayout)
        content.addView(TextView(this).apply {
            setText(R.string.journal_entry_picker_help)
            setTextAppearance(R.style.TextAppearance_Hisab_Label)
            setPadding(dp(2), dp(8), dp(2), dp(4))
        })
        var currentGroupCode: String? = null
        lateinit var refreshMatches: () -> Unit
        val groupNavigation = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val backToChart = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            setText(R.string.journal_entry_picker_all_accounts)
            setOnClickListener {
                currentGroupCode = null
                search.setText("")
                refreshMatches()
            }
        }
        val groupName = TextView(this).apply {
            setTextAppearance(R.style.TextAppearance_Hisab_Label)
            setPadding(dp(8), 0, 0, 0)
        }
        groupNavigation.addView(backToChart)
        groupNavigation.addView(groupName)
        content.addView(groupNavigation)
        val list = android.widget.ListView(this)
        val matches = mutableListOf<PosApi.JournalAccount>()
        val adapter = android.widget.ArrayAdapter(this, android.R.layout.simple_list_item_1, matches.map(::accountSearchLabel))
        list.adapter = adapter
        val empty = TextView(this).apply {
            setText(R.string.journal_entry_picker_empty)
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(16), dp(16), dp(16))
            visibility = View.GONE
        }
        content.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(320)))
        content.addView(empty, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(320)))
        val addLedgerToGroup = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            setText(R.string.journal_entry_picker_add_ledger)
            visibility = View.GONE
        }
        content.addView(addLedgerToGroup)
        val dialog = MaterialAlertDialogBuilder(this).setTitle(R.string.journal_entry_search_ledger)
            .setView(content).setNegativeButton(R.string.close, null).create()
        fun groupLabel(code: String?): String = code?.let { selectedCode ->
            chart.firstOrNull { it.code == selectedCode }?.let(::accountLabel).orEmpty()
        }.orEmpty()
        refreshMatches = {
            val query = search.text?.toString()?.trim().orEmpty()
            val candidates = currentGroupCode?.let { parent ->
                selectable.filter { it.parentCode == parent }
            } ?: selectable
            matches.clear()
            matches += candidates.filter {
                accountLabel(it).contains(query, true) || it.code.contains(query, true)
            }
            adapter.clear()
            adapter.addAll(matches.map(::accountSearchLabel))
            val inGroup = currentGroupCode != null
            val groupHasNoChildren = inGroup && candidates.isEmpty()
            backToChart.visibility = if (inGroup) View.VISIBLE else View.GONE
            groupName.text = if (inGroup) groupLabel(currentGroupCode) else ""
            groupNavigation.visibility = if (inGroup) View.VISIBLE else View.GONE
            list.visibility = if (matches.isEmpty()) View.GONE else View.VISIBLE
            empty.visibility = if (matches.isEmpty()) View.VISIBLE else View.GONE
            addLedgerToGroup.visibility = if (groupHasNoChildren) View.VISIBLE else View.GONE
        }
        addLedgerToGroup.setOnClickListener {
            currentGroupCode?.let { parent -> createChartAccount(parent) { created ->
                row.accountCode = created.code
                row.partyId = null
                button?.text = getString(R.string.journal_entry_selected_ledger, accountLabel(created))
                dialog.dismiss()
                updatePartyButton(row)
                if (LocalManualJournalPolicy.partyTypeForControlAccount(created.code) != null) chooseParty(row)
            } }
        }
        refreshMatches()
        search.doAfterTextChanged { text ->
            refreshMatches()
        }
        list.setOnItemClickListener { _, _, position, _ ->
            val chosen = matches.getOrNull(position) ?: return@setOnItemClickListener
            if (chosen.isGroup) {
                currentGroupCode = chosen.code
                search.setText("")
                refreshMatches()
            } else {
                row.accountCode = chosen.code
                row.partyId = null
                button?.text = getString(R.string.journal_entry_selected_ledger, accountLabel(chosen))
                dialog.dismiss()
                updatePartyButton(row)
                if (LocalManualJournalPolicy.partyTypeForControlAccount(chosen.code) != null) chooseParty(row)
            }
        }
        dialog.show()
    }

    private fun updatePartyButton(row: Row) {
        val requiredType = LocalManualJournalPolicy.partyTypeForControlAccount(row.accountCode)
        if (requiredType == null) {
            row.partyId = null
            row.partyButton.visibility = View.GONE
            return
        }
        row.partyButton.visibility = View.VISIBLE
        val party = parties.firstOrNull { it.id == row.partyId && it.partyType == requiredType }
        val label = getString(if (requiredType == "supplier") R.string.party_type_supplier else R.string.party_type_customer)
        row.partyButton.text = party?.let { getString(R.string.journal_entry_selected_party, masterRecordName(it.name)) }
            ?: getString(R.string.journal_entry_choose_party, label)
    }

    private fun chooseParty(row: Row) {
        val requiredType = LocalManualJournalPolicy.partyTypeForControlAccount(row.accountCode) ?: return
        val label = getString(if (requiredType == "supplier") R.string.party_type_supplier else R.string.party_type_customer)
        val available = parties.filter { it.partyType == requiredType }.sortedBy { it.name.lowercase(java.util.Locale.ROOT) }
        if (available.isEmpty()) {
            val message = if (partyListAvailable) {
                getString(R.string.journal_entry_party_picker_empty, label.lowercase(java.util.Locale.ROOT))
            } else getString(R.string.journal_entry_party_picker_unavailable)
            MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.journal_entry_party_picker_title, label))
                .setMessage(message)
                .setPositiveButton(R.string.close, null)
                .show()
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.journal_entry_party_picker_title, label))
            .setItems(available.map { masterRecordName(it.name) }.toTypedArray()) { _, index ->
                val chosen = available.getOrNull(index) ?: return@setItems
                row.partyId = chosen.id
                updatePartyButton(row)
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun createChartAccount(parentCode: String?, onCreated: (PosApi.JournalAccount) -> Unit = {}) {
        val heads = chart.filter { it.isGroup }.sortedWith(compareBy<PosApi.JournalAccount> { it.parentCode != null }.thenBy { it.code })
        if (heads.isEmpty()) {
            lifecycleScope.launch {
                val refreshed = withContext(Dispatchers.IO) { PosApi.fetchJournalAccounts() }
                if (!scopeIsCurrent() || isFinishing || isDestroyed) return@launch
                if (refreshed.isNullOrEmpty() || refreshed.none { it.isGroup }) {
                    Snackbar.make(root, "Account groups are unavailable. Ask the administrator to update the Worker chart.", Snackbar.LENGTH_LONG).show()
                    return@launch
                }
                chart.clear()
                chart += refreshed
                selectable.clear()
                selectable += refreshed
                postable.clear()
                postable += refreshed.filterNot { it.isGroup }
                createChartAccount(parentCode, onCreated)
            }
            return
        }
        val parentNames = chart.associate { it.code to displayName(it.name) }
        val headLabels = heads.map { head ->
            val ownName = displayName(head.name)
            val parentName = head.parentCode?.let { parentNames[it] }
            parentName?.let { "$it · " }.orEmpty() + ownName
        }
        val name = input("Account name", InputType.TYPE_CLASS_TEXT)
        val group = com.google.android.material.textfield.MaterialAutoCompleteTextView(this).apply {
            setAdapter(android.widget.ArrayAdapter(this@JournalEntryActivity, android.R.layout.simple_list_item_1, headLabels))
            inputType = InputType.TYPE_NULL
            keyListener = null
            val selectedIndex = heads.indexOfFirst { it.code == parentCode }.coerceAtLeast(0)
            setText(headLabels.getOrNull(selectedIndex).orEmpty(), false)
            minimumHeight = dp(52)
        }
        val groupLayout = TextInputLayout(this).apply {
            hint = getString(R.string.journal_entry_account_head)
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
            endIconMode = TextInputLayout.END_ICON_DROPDOWN_MENU
            addView(group)
        }
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(dateLayout(getString(R.string.journal_entry_account_name), name))
            addView(groupLayout)
            addView(TextView(this@JournalEntryActivity).apply {
                setText(R.string.journal_entry_group_explanation)
                setTextAppearance(R.style.TextAppearance_Hisab_Label)
                setPadding(dp(2), dp(6), dp(2), 0)
            })
        }
        val dialog = MaterialAlertDialogBuilder(this).setTitle(R.string.journal_entry_add_chart_account)
            .setView(form).setNegativeButton(R.string.cancel, null).setPositiveButton(R.string.order_save, null).create()
        dialog.setOnShowListener {
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val clean = name.text?.toString()?.trim().orEmpty()
                val selectedHead = heads.getOrNull(headLabels.indexOf(group.text?.toString()))
                if (clean.isEmpty() || selectedHead == null) {
                    name.error = "Enter an account name and choose an account head"
                    return@setOnClickListener
                }
                val save = dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
                save.isEnabled = false
                lifecycleScope.launch {
                    val created = withContext(Dispatchers.IO) {
                        val response = PosApi.createJournalAccount(clean, selectedHead.code)
                        if (response.result == PosApi.WriteResult.Ok && response.account != null) {
                            val scope = companyId.orEmpty()
                            PosDb.get(applicationContext).dao().mergeLocalLedgerAccounts(
                                scope,
                                listOf(LocalLedgerAccountEntity(scope, response.account.code, response.account.name, response.account.type)),
                            )
                        }
                        response
                    }
                    if (isFinishing || isDestroyed || !scopeIsCurrent()) return@launch
                    val account = created.account
                    if (created.result == PosApi.WriteResult.Ok && account != null) {
                        chart += account
                        postable += account
                        selectable += account
                        dialog.dismiss()
                        onCreated(account)
                    } else {
                        save.isEnabled = true
                        val message = (created.result as? PosApi.WriteResult.Rejected)?.message
                            ?: "Account creation failed. Check the connection and try again."
                        name.error = message
                    }
                }
            }
        }
        dialog.show()
    }

    private fun save(dateText: String, narrationText: String, narrationField: TextInputLayout) {
        val entryDate = runCatching {
            java.time.LocalDate.parse(dateText.trim(), java.time.format.DateTimeFormatter.ofPattern("dd-MMM-uuuu", java.util.Locale.ENGLISH)).toString()
        }.getOrNull() ?: dateText.trim().takeIf { runCatching { java.time.LocalDate.parse(it) }.isSuccess }
        val lines = rows.mapNotNull { row ->
            val amount = runCatching {
                BigDecimal(row.amount.text?.toString()?.trim().orEmpty()).movePointRight(2).setScale(0, RoundingMode.UNNECESSARY).longValueExact()
            }.getOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
            if (row.side == 0) LocalJournalLine(row.accountCode, amount, 0L, row.partyId)
            else LocalJournalLine(row.accountCode, 0L, amount, row.partyId)
        }
        val debit = runCatching { lines.fold(0L) { sum, line -> Math.addExact(sum, line.debitPaise) } }.getOrDefault(Long.MAX_VALUE)
        val credit = runCatching { lines.fold(0L) { sum, line -> Math.addExact(sum, line.creditPaise) } }.getOrDefault(Long.MIN_VALUE)
        val repeated = lines.groupingBy { it.accountCode }.eachCount().values.any { it > 1 }
        if (narrationText.isBlank()) {
            narrationField.error = getString(R.string.journal_entry_narration_required)
            narrationField.editText?.requestFocus()
            Snackbar.make(root, R.string.journal_entry_narration_required, Snackbar.LENGTH_LONG).show()
            return
        }
        narrationField.error = null
        if (entryDate == null || lines.size != rows.size || lines.size < 2 || debit <= 0 || debit != credit || repeated) {
            Snackbar.make(root, R.string.journal_entry_balance_error, Snackbar.LENGTH_LONG).show()
            return
        }
        val scope = companyId?.takeIf(String::isNotBlank) ?: return
        val currentSession = sessionId
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                val userId = PosApi.currentSessionUserId ?: return@withContext "Sign in again to post this journal."
                val db = PosDb.get(applicationContext)
                if (!PosApi.isAdmin || !OfflineDeviceKeyStore(applicationContext).isApprovedPrimaryWriter(scope, userId)) {
                    return@withContext "This device is not the approved primary writer."
                }
                try {
                    val clientRef = "journal-${java.util.UUID.randomUUID()}"
                    val validated = LocalManualJournalPolicy.validate(
                        clientRef, entryDate, narrationText,
                        lines,
                        db.dao().localLedgerAccounts(scope).map { it.accountCode }.toSet(),
                        db.dao().companyParties(scope).associate { it.id to it.partyType },
                    )
                    val settings = db.dao().localShopSnapshot(scope)?.settingsJson
                        ?: return@withContext "Company settings are not cached. Refresh the company and retry."
                    val fyStart = org.json.JSONObject(settings).optString("financial_year_start", "04-01")
                    val fy = LocalInvoiceNumberPolicy.financialYear(java.time.LocalDate.parse(entryDate), fyStart)
                    if (db.dao().localVoucherCounter(scope, fy, "JV") == null) return@withContext "Journal numbering is not ready for this financial year."
                    LocalLedgerRepository(db).postNumberedJournal(
                        LocalJournalVoucherDraft(scope, clientRef, "journal", null, narrationText.trim(), entryDate, System.currentTimeMillis(), userId),
                        validated.lines,
                        fy,
                    )
                    null
                } catch (error: Exception) {
                    error.message ?: "Journal entry could not be saved."
                }
            }
            if (isFinishing || isDestroyed || scope != PosApi.currentCompanyId || currentSession != PosApi.customerLookupSessionId) return@launch
            if (result == null) {
                Toast.makeText(this@JournalEntryActivity, R.string.journal_entry_saved, Toast.LENGTH_LONG).show()
                finish()
            } else Snackbar.make(root, result, Snackbar.LENGTH_LONG).show()
        }
    }

    private fun showHistory() {
        val scope = companyId?.takeIf(String::isNotBlank) ?: return
        lifecycleScope.launch {
            val entries = withContext(Dispatchers.IO) { PosDb.get(applicationContext).dao().recentLocalLedgerVouchers(scope, "journal", 100) }
            if (!scopeIsCurrent()) return@launch
            MaterialAlertDialogBuilder(this@JournalEntryActivity)
                .setTitle(R.string.journal_entry_history)
                .setItems(entries.map { "${it.date} · ${it.reference ?: "Journal"} · ${it.narration}" }.toTypedArray()) { _, index ->
                    entries.getOrNull(index)?.let { entry ->
                        MaterialAlertDialogBuilder(this@JournalEntryActivity)
                            .setTitle(entry.reference ?: getString(R.string.journal_entry_title))
                            .setMessage("${entry.date}\n${entry.narration}\n${IndianNumberPolicy.currencyFromPaise(entry.totalPaise)}")
                            .setPositiveButton(R.string.close, null)
                            .show()
                    }
                }
                .setPositiveButton(R.string.close, null)
                .show()
        }
    }

    private fun updateTotals() {
        val debit = rows.filter { it.side == 0 }.sumOf { amountPaise(it.amount.text?.toString().orEmpty()) }
        val credit = rows.filter { it.side == 1 }.sumOf { amountPaise(it.amount.text?.toString().orEmpty()) }
        debitTotal?.text = IndianNumberPolicy.currencyFromPaise(debit)
        creditTotal?.text = IndianNumberPolicy.currencyFromPaise(credit)
    }

    private fun accountLabel(account: PosApi.JournalAccount): String {
        val parent = account.parentCode?.let { code -> chart.firstOrNull { it.code == code }?.let { displayName(it.name) } }
        return parent?.let { "$it · ${displayName(account.name)}" } ?: displayName(account.name)
    }
    private fun accountSearchLabel(account: PosApi.JournalAccount): String = when {
        account.isGroup -> getString(R.string.journal_entry_account_group, accountLabel(account))
        LocalManualJournalPolicy.isControlAccount(account.code) ->
            getString(R.string.journal_entry_control_account_label, accountLabel(account))
        else -> getString(R.string.journal_entry_account_ledger, accountLabel(account))
    }
    private fun amountPaise(raw: String) = runCatching { BigDecimal(raw.trim()).movePointRight(2).setScale(0, RoundingMode.UNNECESSARY).longValueExact() }.getOrDefault(0L)
    private fun input(hint: String, type: Int) = TextInputEditText(this).apply { inputType = type }
    private fun dateLayout(hint: String, edit: TextInputEditText): TextInputLayout = TextInputLayout(this).apply {
        this.hint = hint
        boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
        addView(edit)
    }
    private fun amountLayout(edit: TextInputEditText) = dateLayout(getString(R.string.journal_entry_amount), edit)
    private fun section(label: String, side: String) {
        content.addView(TextView(this).apply {
            text = "$side   $label"
            setTextAppearance(R.style.TextAppearance_Hisab_Title)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setBackgroundResource(R.drawable.panel_background)
        }, pageParams(top = 8, bottom = 4))
    }
    private fun pageParams(top: Int = 0, bottom: Int = 0) = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
    ).apply { topMargin = dp(top); bottomMargin = dp(bottom) }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private fun scopeIsCurrent() = PosApi.signedIn && PosApi.isAdmin && companyId == PosApi.currentCompanyId && sessionId == PosApi.customerLookupSessionId
}
