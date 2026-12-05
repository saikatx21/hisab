package com.example.pos.ui.shell

import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import androidx.room.withTransaction
import com.example.pos.R
import com.example.pos.data.PosDb
import com.example.pos.net.PosApi
import com.example.pos.ui.displayName
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.math.BigDecimal
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Five-tab home workbench. Recent activity and balances always come from saved company data. */
class HomeFragment : BindingFragment<com.example.pos.databinding.FragmentHomeBinding>(
    com.example.pos.databinding.FragmentHomeBinding::inflate,
) {
    private data class Transaction(
        val kind: String,
        val number: String,
        val date: String,
        val mode: String,
        val totalPaise: Long,
    )
    private data class QuickLink(val icon: Int, val label: Int, val action: () -> Unit)

    private var transactions: List<Transaction> = emptyList()
    private var parties: List<PosApi.Party> = emptyList()
    private var balances: Map<Int, Long> = emptyMap()
    private var transactionLoadFailed = false
    private var partyLoadFailed = false
    private var balancesAvailable = false
    private var activeTab = R.id.home_tab_transactions
    private var filter = 0
    private var loadGeneration = 0L
    private var resettingSearchForTabChange = false

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        activeTab = savedInstanceState?.getInt(KEY_ACTIVE_TAB)
            ?.takeIf { it == R.id.home_tab_transactions || it == R.id.home_tab_parties }
            ?: R.id.home_tab_transactions
        b.homeTabs.check(activeTab)
        updateSectionIndicator()
        b.homeScroll.onHorizontalSwipe = { towardParties ->
            b.homeTabs.check(if (towardParties) R.id.home_tab_parties else R.id.home_tab_transactions)
        }
        b.homeFab.setOnClickListener {
            if (activeTab == R.id.home_tab_parties) shell.openParties(create = true)
            else shell.navigateTo(ShellDestination.SELL)
        }
        b.homeSyncStatus.setOnClickListener { shell.openSalesQueue() }
        b.homeSettings.setOnClickListener { shell.navigateTo(ShellDestination.MORE) }
        b.homeSearch.setText("")
        b.homeSearch.doAfterTextChanged {
            if (!resettingSearchForTabChange) renderContent()
        }
        b.homeFilter.setOnClickListener { showFilter() }
        b.homeTabs.addOnButtonCheckedListener { _, checkedId, checked ->
            if (!checked) return@addOnButtonCheckedListener
            activeTab = checkedId
            filter = 0
            resettingSearchForTabChange = true
            b.homeSearch.setText("")
            resettingSearchForTabChange = false
            updateSectionIndicator()
            renderContent(animateTabTransition = true)
        }
        b.homeActivity.removeAllViews()
        Sections.empty(
            b.homeActivity,
            R.drawable.ic_cloud,
            getString(R.string.loading_title),
            getString(R.string.home_transactions_unavailable),
        )
        renderQuickLinks()
        renderContent()
    }

    override fun onResume() {
        super.onResume()
        loadHomeData()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(KEY_ACTIVE_TAB, activeTab)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroyView() {
        loadGeneration++
        super.onDestroyView()
    }

    private fun loadHomeData() {
        val request = ++loadGeneration
        b.companyIdentity.text = getString(
            if (PosApi.signedIn) R.string.home_company_loading else R.string.home_company_signed_out,
        )
        val firstDay = Calendar.getInstance().apply {
            set(Calendar.DAY_OF_MONTH, 1)
        }.let(::dateKey)
        val today = dateKey(Calendar.getInstance())
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val context = requireContext().applicationContext
                val result = withContext(Dispatchers.IO) {
                    coroutineScope {
                        val profile = async { if (PosApi.signedIn) PosApi.fetchCompanyProfile() else null }
                        val sales = async {
                            if (!PosApi.signedIn || !PosApi.isAdmin) null
                            else PosApi.fetchReport("/reports/sales-register?from=$firstDay&to=$today")
                        }
                        val partiesRequest = async {
                            if (!PosApi.signedIn || !PosApi.isAdmin) null
                            else PosApi.fetchParties()
                        }
                        val customerBalances = async {
                            if (!PosApi.signedIn || !PosApi.isAdmin) null
                            else PosApi.fetchPartyBalances("customer")
                        }
                        val supplierBalances = async {
                            if (!PosApi.signedIn || !PosApi.isAdmin) null
                            else PosApi.fetchPartyBalances("supplier")
                        }
                        val queue = runCatching {
                            PosDb.switchCatalogScope(context, PosApi.currentCompanyId)
                            val db = PosDb.get(context)
                            db.withTransaction { db.dao().pendingCount() to db.dao().failedCount() }
                        }.getOrNull()
                        val customers = customerBalances.await()
                        val suppliers = supplierBalances.await()
                        HomeData(
                            profile = profile.await(),
                            salesJson = sales.await(),
                            parties = partiesRequest.await(),
                            balances = customers.orEmpty() + suppliers.orEmpty(),
                            balancesAvailable = customers != null && suppliers != null,
                            queue = queue,
                        )
                    }
                }
                if (!isAdded || request != loadGeneration) return@launch
                b.companyIdentity.text = result.profile?.let {
                    displayName(it.legalName.ifBlank { getString(R.string.company_title) })
                } ?: getString(
                    if (PosApi.signedIn) R.string.home_company_loading else R.string.home_company_signed_out,
                )
                transactions = parseTransactions(result.salesJson)
                transactionLoadFailed = PosApi.signedIn && PosApi.isAdmin && result.salesJson == null
                parties = result.parties.orEmpty()
                balances = result.balances.associate { it.party.id to it.outstandingPaise }
                balancesAvailable = result.balancesAvailable
                partyLoadFailed = PosApi.signedIn && PosApi.isAdmin && result.parties == null
                b.homeSyncStatus.contentDescription = result.queue?.let { (pending, failed) ->
                    getString(
                        when {
                            failed > 0 -> R.string.home_sync_rejected
                            pending > 0 -> R.string.home_sync_pending
                            else -> R.string.home_sync_clear
                        },
                        if (failed > 0) failed else pending,
                    )
                } ?: getString(R.string.sync_status_content_description)
                renderContent()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                if (!isAdded || request != loadGeneration) return@launch
                transactionLoadFailed = true
                partyLoadFailed = true
                renderContent()
            }
        }
    }

    private data class HomeData(
        val profile: PosApi.CompanyProfile?,
        val salesJson: String?,
        val parties: List<PosApi.Party>?,
        val balances: List<PosApi.PartyBalance>,
        val balancesAvailable: Boolean,
        val queue: Pair<Int, Int>?,
    )

    private fun renderQuickLinks() {
        b.homeQuickLinks.removeAllViews()
        val heading = text(getString(R.string.home_quick_links_title), R.style.TextAppearance_Hisab_Label)
        heading.setPadding(dp(3), dp(8), 0, dp(2))
        b.homeQuickLinks.addView(heading)
        val row = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        b.homeQuickLinks.addView(row)
        val links = if (activeTab == R.id.home_tab_parties) {
            listOf(
                QuickLink(R.drawable.ic_nav_books, R.string.home_quick_party_statement) { shell.openParties() },
                QuickLink(R.drawable.ic_nav_stock, R.string.home_quick_import_party) { shell.openParties(openImport = true) },
                QuickLink(R.drawable.ic_people, R.string.home_quick_party_tools) { shell.openParties() },
                QuickLink(R.drawable.ic_nav_more, R.string.nav_more) { shell.navigateTo(ShellDestination.MORE) },
            )
        } else {
            listOf(
                QuickLink(R.drawable.ic_nav_sell, R.string.home_quick_add_transaction) { shell.navigateTo(ShellDestination.SELL) },
                QuickLink(R.drawable.ic_nav_books, R.string.home_quick_sales_report) { shell.navigateTo(ShellDestination.BOOKS) },
                QuickLink(R.drawable.ic_palette, R.string.home_quick_transaction_settings) { shell.navigateTo(ShellDestination.MORE) },
                QuickLink(R.drawable.ic_nav_more, R.string.nav_more) { shell.navigateTo(ShellDestination.MORE) },
            )
        }
        links.forEach { (icon, label, action) ->
            val tile = MaterialCardView(requireContext()).apply {
                radius = dp(14).toFloat()
                cardElevation = 0f
                strokeWidth = dp(1)
                setStrokeColor(ContextCompat.getColor(context, R.color.color_border))
                setCardBackgroundColor(ContextCompat.getColor(context, R.color.color_surface_container))
                isClickable = true
                isFocusable = true
                foreground = context.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground)).let {
                    try { it.getDrawable(0) } finally { it.recycle() }
                }
                setOnClickListener { action() }
            }
            val content = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(4), dp(8), dp(4), dp(8))
                minimumHeight = dp(74)
            }
            val iconView = android.widget.ImageView(requireContext()).apply {
                setImageResource(icon)
                imageTintList = android.content.res.ColorStateList.valueOf(
                    ContextCompat.getColor(context, R.color.color_brand_navy),
                )
                layoutParams = LinearLayout.LayoutParams(dp(22), dp(22))
            }
            content.addView(iconView)
            val labelView = text(getString(label), R.style.TextAppearance_Hisab_Label).apply {
                gravity = Gravity.CENTER
                maxLines = 2
                setPadding(0, dp(4), 0, 0)
            }
            content.addView(labelView)
            tile.addView(content)
            row.addView(tile, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
            })
        }
    }

    private fun renderContent(animateTabTransition: Boolean = false) {
        if (!isAdded) return
        renderQuickLinks()
        val term = b.homeSearch.text?.toString().orEmpty().trim()
        b.homeActivity.removeAllViews()
        b.homeSecondaryLinks.removeAllViews()
        if (activeTab == R.id.home_tab_parties) renderParties(term) else renderTransactions(term)
        if (animateTabTransition) animateTabContents()
    }

    private fun animateTabContents() {
        val enteringFrom = if (activeTab == R.id.home_tab_parties) dp(24).toFloat() else -dp(24).toFloat()
        listOf(b.homeQuickLinks, b.homeActivity).forEach { content ->
            content.animate().cancel()
            content.translationX = enteringFrom
            content.alpha = 0.45f
            content.animate()
                .translationX(0f)
                .alpha(1f)
                .setDuration(180)
                .start()
        }
    }

    private fun updateSectionIndicator() {
        val isParties = activeTab == R.id.home_tab_parties
        b.homeSearchLayout.hint = getString(
            if (isParties) R.string.home_party_search else R.string.home_transaction_search,
        )
        b.homeFab.setText(if (isParties) R.string.home_add_party else R.string.home_start_sale)
        b.homeSectionIndicator.setText(
            if (isParties) R.string.home_viewing_parties else R.string.home_viewing_transactions,
        )
    }

    private fun renderTransactions(term: String) {
        val title = text(getString(R.string.home_recent_transactions), R.style.TextAppearance_Hisab_SectionTitle)
        title.setPadding(dp(3), dp(12), 0, dp(4))
        b.homeActivity.addView(title)
        if (!PosApi.signedIn || !PosApi.isAdmin) {
            Sections.empty(
                b.homeActivity,
                R.drawable.ic_lock,
                getString(R.string.signin_required_title),
                getString(R.string.signin_required_body),
            )
            return
        }
        if (transactionLoadFailed) {
            Sections.empty(b.homeActivity, R.drawable.ic_info, getString(R.string.home_activity_unavailable_title), getString(R.string.home_transactions_unavailable))
            return
        }
        val filtered = transactions.asReversed().filter { txn ->
            (filter == 0 || (filter == 1 && txn.kind == "sale") || (filter == 2 && txn.kind == "credit_note")) &&
                listOf(txn.number, txn.date, txn.mode, txn.kind).any { it.contains(term, ignoreCase = true) }
        }.take(8)
        if (filtered.isEmpty()) {
            Sections.empty(
                b.homeActivity,
                R.drawable.ic_nav_books,
                getString(R.string.home_no_transactions_title),
                getString(R.string.home_no_transactions_body),
            )
            return
        }
        filtered.forEach { txn -> b.homeActivity.addView(transactionCard(txn)) }
        linkRow(b.homeSecondaryLinks, R.string.home_open_sales_report) { shell.navigateTo(ShellDestination.BOOKS) }
    }

    private fun renderParties(term: String) {
        val title = text(getString(R.string.home_recent_parties), R.style.TextAppearance_Hisab_SectionTitle)
        title.setPadding(dp(3), dp(12), 0, dp(4))
        b.homeActivity.addView(title)
        if (!PosApi.signedIn || !PosApi.isAdmin) {
            Sections.empty(
                b.homeActivity,
                R.drawable.ic_lock,
                getString(R.string.signin_required_title),
                getString(R.string.home_parties_requires_admin),
            )
            return
        }
        if (partyLoadFailed) {
            Sections.empty(b.homeActivity, R.drawable.ic_info, getString(R.string.home_activity_unavailable_title), getString(R.string.home_transactions_unavailable))
            return
        }
        val filtered = parties.filter { party ->
            (filter == 0 || (filter == 1 && party.partyType == "customer") || (filter == 2 && party.partyType == "supplier")) &&
                listOf(party.name, party.code, party.phone.orEmpty()).any { it.contains(term, ignoreCase = true) }
        }.take(8)
        if (filtered.isEmpty()) {
            Sections.empty(b.homeActivity, R.drawable.ic_people, getString(R.string.home_no_parties_title), getString(R.string.home_no_parties_body))
            return
        }
        filtered.forEach { party -> b.homeActivity.addView(partyCard(party)) }
        linkRow(b.homeSecondaryLinks, R.string.home_open_party_list) { shell.openParties() }
    }

    private fun transactionCard(txn: Transaction): View = MaterialCardView(requireContext()).apply {
        radius = dp(14).toFloat()
        cardElevation = 0f
        strokeWidth = dp(1)
        setStrokeColor(ContextCompat.getColor(context, R.color.color_border))
        setCardBackgroundColor(ContextCompat.getColor(context, R.color.color_surface_container))
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(13), dp(12), dp(13), dp(12))
        }
        val top = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val name = text(
            txn.number.ifBlank { getString(if (txn.kind == "sale") R.string.home_document_type_sale else R.string.home_document_type_credit_note) },
            R.style.TextAppearance_Hisab_Title,
        )
        top.addView(name, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        top.addView(text(txn.date, R.style.TextAppearance_Hisab_Label))
        content.addView(top)
        val middle = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(8))
        }
        val kind = text(getString(if (txn.kind == "sale") R.string.home_document_type_sale else R.string.home_document_type_credit_note), R.style.TextAppearance_Hisab_Label)
        middle.addView(kind, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        middle.addView(text(
            if (txn.mode.isBlank()) "" else getString(R.string.home_payment_mode, txn.mode.replaceFirstChar { it.uppercase() }),
            R.style.TextAppearance_Hisab_Label,
        ))
        content.addView(middle)
        val total = text(money(txn.totalPaise), R.style.TextAppearance_Hisab_Title)
        total.gravity = Gravity.END
        content.addView(total)
        addView(content)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(8)
        }
    }

    private fun partyCard(party: PosApi.Party): View = MaterialCardView(requireContext()).apply {
        radius = dp(14).toFloat()
        cardElevation = 0f
        strokeWidth = dp(1)
        setStrokeColor(ContextCompat.getColor(context, R.color.color_border))
        setCardBackgroundColor(ContextCompat.getColor(context, R.color.color_surface_container))
        isClickable = true
        isFocusable = true
        setOnClickListener { shell.openParties() }
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(11), dp(12), dp(11))
        }
        val left = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        left.addView(text(displayName(party.name), R.style.TextAppearance_Hisab_Title))
        left.addView(text(
            listOfNotNull(party.code.takeIf(String::isNotBlank), party.partyType.replaceFirstChar { it.uppercase() }).joinToString(" · "),
            R.style.TextAppearance_Hisab_Label,
        ))
        row.addView(left, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val amount = balances[party.id]
        val balanceColumn = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END }
        val amountText = text(
            if (!balancesAvailable) getString(R.string.home_balance_unavailable)
            else money(amount ?: 0L),
            R.style.TextAppearance_Hisab_Title,
        ).apply {
            if (balancesAvailable && (amount ?: 0L) > 0L) setTextColor(ContextCompat.getColor(
                context,
                if (party.partyType == "customer") R.color.color_credit else R.color.color_debit,
            ))
        }
        balanceColumn.addView(amountText)
        balanceColumn.addView(text(
            getString(when {
                !balancesAvailable -> R.string.home_balance_unavailable
                amount == null || amount == 0L -> R.string.home_party_settled
                party.partyType == "customer" && amount > 0L -> R.string.home_balance_get
                party.partyType == "supplier" && amount > 0L -> R.string.home_balance_give
                party.partyType == "customer" -> R.string.home_customer_credit
                else -> R.string.home_supplier_advance
            }),
            R.style.TextAppearance_Hisab_Label,
        ))
        row.addView(balanceColumn)
        addView(row)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(8)
        }
    }

    private fun linkRow(parent: LinearLayout, label: Int, action: () -> Unit) {
        val button = MaterialButton(requireContext(), null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = getString(label)
            isAllCaps = false
            minHeight = dp(48)
            setOnClickListener { action() }
        }
        parent.addView(button)
    }

    private fun showFilter() {
        val labels = if (activeTab == R.id.home_tab_parties) {
            arrayOf(getString(R.string.home_filter_all), getString(R.string.home_filter_customers), getString(R.string.home_filter_suppliers))
        } else {
            arrayOf(getString(R.string.home_filter_all), getString(R.string.home_filter_sales), getString(R.string.home_filter_credit_notes))
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.home_filter_content_description)
            .setSingleChoiceItems(labels, filter) { dialog, selected ->
                filter = selected
                renderContent()
                dialog.dismiss()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun parseTransactions(raw: String?): List<Transaction> = runCatching {
        val docs = JSONObject(raw.orEmpty()).optJSONArray("documents") ?: return emptyList()
        List(docs.length()) { index ->
            val doc = docs.getJSONObject(index)
            Transaction(
                kind = doc.optString("document_type"),
                number = doc.optString("document_no").takeUnless { it == "null" }.orEmpty()
                    .ifBlank { doc.optString("document_ref") },
                date = doc.optString("document_date").take(10).let(::displayDate),
                mode = doc.optString("payment_mode").takeUnless { it == "null" }.orEmpty(),
                totalPaise = doc.optLong("total_paise"),
            )
        }
    }.getOrDefault(emptyList())

    private fun money(paise: Long): String {
        val number = NumberFormat.getCurrencyInstance(Locale("en", "IN")).apply { maximumFractionDigits = 2 }
        return number.format(BigDecimal.valueOf(paise, 2))
    }

    private fun displayDate(value: String): String = runCatching {
        val parsed = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).parse(value) ?: return value
        SimpleDateFormat("dd MMM, yy", Locale("en", "IN")).format(parsed)
    }.getOrDefault(value)

    private fun dateKey(calendar: Calendar): String {
        val formatter = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).apply {
            timeZone = TimeZone.getTimeZone("Asia/Kolkata")
        }
        return formatter.format(calendar.time)
    }

    private fun text(value: String, appearance: Int): TextView = TextView(requireContext()).apply {
        text = value
        setTextAppearance(appearance)
        maxLines = 2
        ellipsize = android.text.TextUtils.TruncateAt.END
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private companion object {
        const val KEY_ACTIVE_TAB = "home_active_content_tab"
    }
}
