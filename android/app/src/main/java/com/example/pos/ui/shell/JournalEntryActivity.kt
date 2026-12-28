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
import com.example.pos.data.LocalLedgerAccountEntity
import com.example.pos.data.PosDb
import com.example.pos.ledger.LocalInvoiceNumberPolicy
import com.example.pos.ledger.LocalJournalLine
import com.example.pos.ledger.LocalJournalVoucherDraft
import com.example.pos.ledger.VoucherReferenceDisplayPolicy
import com.example.pos.ledger.LocalLedgerRepository
import com.example.pos.ledger.LocalManualJournalPolicy
import com.example.pos.net.PosApi
import com.example.pos.sync.OfflineDeviceKeyStore
import com.example.pos.ui.IndianNumberPolicy
import com.example.pos.ui.ThemeManager
import com.example.pos.ui.displayName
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
    private data class Row(val side: Int, var accountCode: String, val card: MaterialCardView, val amount: TextInputEditText)

    private lateinit var root: LinearLayout
    private lateinit var content: LinearLayout
    private val chart = mutableListOf<PosApi.JournalAccount>()
    private val postable = mutableListOf<PosApi.JournalAccount>()
    private val selectable = mutableListOf<PosApi.JournalAccount>()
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
                val loaded = if (cached.isNotEmpty()) cached else PosApi.fetchJournalAccounts().orEmpty().also { fetched ->
                    if (scope.isNotBlank() && fetched.isNotEmpty()) {
                        dao.mergeLocalLedgerAccounts(scope, fetched.filterNot { it.isGroup }.map {
                            LocalLedgerAccountEntity(scope, it.code, it.name, it.type)
                        })
                    }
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
                loaded
            }
            if (isFinishing || isDestroyed || !scopeIsCurrent()) return@launch
            if (loaded.isEmpty()) {
                showFailure(getString(R.string.journal_entry_accounts_unavailable), retry = { recreate() })
                return@launch
            }
            chart.clear()
            chart += loaded
            postable.clear()
            postable += loaded.filterNot { it.isGroup || LocalManualJournalPolicy.isControlAccount(it.code) }
            selectable.clear()
            selectable += loaded.filterNot { LocalManualJournalPolicy.isControlAccount(it.code) }
                .sortedWith(compareBy<PosApi.JournalAccount> { it.parentCode != null }.thenBy { it.code })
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
        content.addView(dateLayout(getString(R.string.journal_entry_narration), narration))
        addRow(0)
        addRow(1)
        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(16), dp(8), dp(16), dp(12))
        }
        footer.addView(MaterialButton(this).apply {
            setText(R.string.journal_entry_add)
            setOnClickListener { save(date.text?.toString().orEmpty(), narration.text?.toString().orEmpty()) }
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
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val row = Row(side, fallback.code, MaterialCardView(this), amount)
        body.addView(selected)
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
        rows += row
        (if (side == 0) debitRows else creditRows)?.addView(row.card, pageParams(top = 4, bottom = 8))
    }

    private fun chooseLedger(row: Row, button: MaterialButton? = null) {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(8))
        }
        val search = EditText(this).apply { hint = getString(R.string.journal_entry_search_ledger); setSingleLine(true) }
        val list = android.widget.ListView(this)
        val matches = selectable.toMutableList()
        val adapter = android.widget.ArrayAdapter(this, android.R.layout.simple_list_item_1, matches.map(::accountSearchLabel))
        list.adapter = adapter
        content.addView(search)
        content.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(360)))
        val dialog = MaterialAlertDialogBuilder(this).setTitle(R.string.journal_entry_search_ledger)
            .setView(content).setNegativeButton(R.string.close, null).create()
        search.doAfterTextChanged { text ->
            val query = text?.toString()?.trim().orEmpty()
            matches.clear()
            matches += selectable.filter { accountLabel(it).contains(query, true) || it.code.contains(query, true) }
            adapter.clear()
            adapter.addAll(matches.map(::accountSearchLabel))
        }
        list.setOnItemClickListener { _, _, position, _ ->
            val chosen = matches.getOrNull(position) ?: return@setOnItemClickListener
            if (chosen.isGroup) {
                val child = postable.firstOrNull { it.parentCode == chosen.code }
                if (child != null) {
                    row.accountCode = child.code
                    button?.text = "Search ledger · ${accountLabel(child)}"
                    dialog.dismiss()
                } else createChartAccount(chosen.code) { created ->
                    row.accountCode = created.code
                    button?.text = "Search ledger · ${accountLabel(created)}"
                    dialog.dismiss()
                }
            } else {
                row.accountCode = chosen.code
                button?.text = "Search ledger · ${accountLabel(chosen)}"
                dialog.dismiss()
            }
        }
        dialog.show()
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
                selectable += refreshed.filterNot { LocalManualJournalPolicy.isControlAccount(it.code) }
                postable.clear()
                postable += refreshed.filterNot { it.isGroup || LocalManualJournalPolicy.isControlAccount(it.code) }
                createChartAccount(parentCode, onCreated)
            }
            return
        }
        val parentNames = chart.associate { it.code to displayName(it.name) }
        val name = input("Account name", InputType.TYPE_CLASS_TEXT)
        val group = android.widget.Spinner(this).apply {
            adapter = android.widget.ArrayAdapter(this@JournalEntryActivity, android.R.layout.simple_spinner_item, heads.map {
                val ownName = displayName(it.name)
                it.parentCode?.let { parent -> "${parentNames[parent].orEmpty()} · $ownName" } ?: ownName
            }).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
            minimumHeight = dp(52)
            if (parentCode != null) setSelection(heads.indexOfFirst { it.code == parentCode }.coerceAtLeast(0))
        }
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(dateLayout("Account name", name))
            addView(group)
        }
        val dialog = MaterialAlertDialogBuilder(this).setTitle(R.string.journal_entry_add_chart_account)
            .setView(form).setNegativeButton(R.string.cancel, null).setPositiveButton(R.string.order_save, null).create()
        dialog.setOnShowListener {
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val clean = name.text?.toString()?.trim().orEmpty()
                val selectedHead = heads.getOrNull(group.selectedItemPosition)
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

    private fun save(dateText: String, narrationText: String) {
        val entryDate = runCatching {
            java.time.LocalDate.parse(dateText.trim(), java.time.format.DateTimeFormatter.ofPattern("dd-MMM-uuuu", java.util.Locale.ENGLISH)).toString()
        }.getOrNull() ?: dateText.trim().takeIf { runCatching { java.time.LocalDate.parse(it) }.isSuccess }
        val lines = rows.mapNotNull { row ->
            val amount = runCatching {
                BigDecimal(row.amount.text?.toString()?.trim().orEmpty()).movePointRight(2).setScale(0, RoundingMode.UNNECESSARY).longValueExact()
            }.getOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
            if (row.side == 0) PosApi.JournalLineInput(row.accountCode, amount, 0L)
            else PosApi.JournalLineInput(row.accountCode, 0L, amount)
        }
        val debit = runCatching { lines.fold(0L) { sum, line -> Math.addExact(sum, line.debitPaise) } }.getOrDefault(Long.MAX_VALUE)
        val credit = runCatching { lines.fold(0L) { sum, line -> Math.addExact(sum, line.creditPaise) } }.getOrDefault(Long.MIN_VALUE)
        val repeated = lines.groupingBy { it.accountCode }.eachCount().values.any { it > 1 }
        if (entryDate == null || narrationText.isBlank() || lines.size != rows.size || lines.size < 2 || debit <= 0 || debit != credit || repeated) {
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
                if (db.dao().localBootstrapState(scope)?.ready != true) return@withContext "Complete company setup before posting."
                try {
                    val clientRef = "journal-${java.util.UUID.randomUUID()}"
                    val validated = LocalManualJournalPolicy.validate(
                        clientRef, entryDate, narrationText,
                        lines.map { LocalJournalLine(it.accountCode, it.debitPaise, it.creditPaise) },
                        db.dao().localLedgerAccounts(scope).map { it.accountCode }.toSet(),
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
                .setItems(entries.map {
                    "${it.date} · ${VoucherReferenceDisplayPolicy.reference(it.reference) ?: getString(R.string.journal_entry_title)} · ${it.narration}"
                }.toTypedArray()) { _, index ->
                    entries.getOrNull(index)?.let { entry ->
                        MaterialAlertDialogBuilder(this@JournalEntryActivity)
                            .setTitle(VoucherReferenceDisplayPolicy.reference(entry.reference) ?: getString(R.string.journal_entry_title))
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
    private fun accountSearchLabel(account: PosApi.JournalAccount) = "${if (account.isGroup) "Group" else "Ledger"} · ${accountLabel(account)}"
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
