package com.example.pos.ui.shell

import android.os.Bundle
import android.view.View
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import com.example.pos.R
import com.example.pos.databinding.FragmentPageBinding
import com.example.pos.net.PosApi
import com.example.pos.party.CustomerLookupPolicy
import com.example.pos.ui.IndianNumberPolicy
import com.example.pos.ui.displayName
import com.example.pos.ui.masterRecordName
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Interactive party report and dashboard drill-down; rows open the existing party ledger. */
class PartyBalanceBreakdownFragment : BindingFragment<FragmentPageBinding>(FragmentPageBinding::inflate) {
    private val partyType: String get() = requireArguments().getString(ARG_PARTY_TYPE).orEmpty()

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val isAllParties = partyType == PARTY_TYPE_ALL
        val isCustomer = partyType == "customer"
        b.header.headerTitle.setText(
            when {
                isAllParties -> R.string.parties_report_all
                isCustomer -> R.string.dashboard_debtor_detail_title
                else -> R.string.dashboard_creditor_detail_title
            },
        )
        b.header.headerSubtitle.setText(
            if (isAllParties) R.string.parties_report_all_subtitle else R.string.dashboard_party_balance_subtitle,
        )
        if (!PosApi.signedIn || !PosApi.isAdmin) {
            Sections.empty(
                b.pageBody,
                R.drawable.ic_lock,
                getString(R.string.dashboard_login_title),
                getString(R.string.dashboard_login_body),
            )
            return
        }

        val searchLayout = TextInputLayout(requireContext()).apply {
            hint = getString(R.string.dashboard_party_balance_search)
        }
        val search = TextInputEditText(requireContext()).apply { isSingleLine = true }
        searchLayout.addView(search)
        b.pageBody.addView(searchLayout)
        val rows = Sections.section(b.pageBody, getString(R.string.dashboard_party_balance_section))
        Sections.loading(rows, getString(R.string.loading_title), getString(R.string.dashboard_loading))

        search.doAfterTextChanged { rerenderPartyRows?.invoke(it?.toString().orEmpty()) }
        configurePullToRefresh(b.root) { loadReport(isAllParties, search, rows) }
        loadReport(isAllParties, search, rows)
    }

    private var reportLoadGeneration = 0L
    private var rerenderPartyRows: ((String) -> Unit)? = null

    private fun loadReport(isAllParties: Boolean, search: TextInputEditText, rows: android.widget.LinearLayout) {
        val generation = ++reportLoadGeneration
        rerenderPartyRows = null
        viewLifecycleOwner.lifecycleScope.launch {
            try {
        val companyScope = PosApi.customerCacheScope
        val session = PosApi.customerLookupSessionId
        val report = withContext(Dispatchers.IO) {
            if (!isAllParties) {
                val balances = SuspendFallbackPolicy.capture {
                    PosApi.fetchPartyBalances(partyType)
                }.getOrNull()
                PartyBalanceReport(
                    parties = balances?.map { it.party },
                    balances = balances?.associate { it.party.id to it.outstandingPaise },
                    complete = balances != null,
                )
            } else {
                coroutineScope {
                    // Keep each request independent so an unexpected exception
                    // in one endpoint still reaches the screen's Retry state.
                    val partiesRequest = async {
                        SuspendFallbackPolicy.capture { PosApi.fetchParties() }.getOrNull()
                    }
                    val customerBalancesRequest = async {
                        SuspendFallbackPolicy.capture {
                            PosApi.fetchPartyBalances("customer")
                        }.getOrNull()
                    }
                    val supplierBalancesRequest = async {
                        SuspendFallbackPolicy.capture {
                            PosApi.fetchPartyBalances("supplier")
                        }.getOrNull()
                    }
                    val parties = partiesRequest.await()
                    val customerBalances = customerBalancesRequest.await()
                    val supplierBalances = supplierBalancesRequest.await()
                    PartyBalanceReport(
                        parties = parties,
                        balances = if (customerBalances != null && supplierBalances != null) {
                            (customerBalances + supplierBalances).associate {
                                it.party.id to it.outstandingPaise
                            }
                        } else null,
                        complete = parties != null && customerBalances != null && supplierBalances != null,
                    )
                }
            }
        }
        if (!isAdded || generation != reportLoadGeneration) return@launch
        val isCurrentScope = CustomerLookupPolicy.isCurrentScope(
            companyScope, session, PosApi.customerCacheScope, PosApi.customerLookupSessionId,
        )
        if (!isCurrentScope || !PosApi.isAdmin) {
            b.pageBody.removeAllViews()
            Sections.empty(
                b.pageBody,
                R.drawable.ic_lock,
                getString(R.string.dashboard_login_title),
                getString(R.string.dashboard_login_body),
            )
            return@launch
        }
        if (!report.complete || report.parties == null || report.balances == null) {
            rows.removeAllViews()
            Sections.empty(
                rows,
                R.drawable.ic_cloud,
                getString(if (isAllParties) R.string.parties_report_all_failed else R.string.dashboard_party_balance_failed),
                getString(if (isAllParties) R.string.parties_report_all_subtitle else R.string.dashboard_party_balance_subtitle),
            )
            Sections.row(
                rows,
                R.drawable.ic_cloud,
                getString(R.string.company_users_retry),
                onClick = { loadReport(isAllParties, search, rows) },
            )
            return@launch
        }

        fun renderRows(query: String = search.text?.toString().orEmpty()) {
            rows.removeAllViews()
            val shown = report.parties.filter {
                it.name.contains(query, ignoreCase = true) ||
                    it.code.contains(query, ignoreCase = true)
            }
            if (shown.isEmpty()) {
                Sections.empty(
                    rows,
                    R.drawable.ic_nav_books,
                    getString(if (isAllParties) R.string.parties_report_all_empty_title else R.string.dashboard_party_balance_empty_title),
                    getString(if (isAllParties) R.string.parties_report_all_empty_body else R.string.dashboard_party_balance_empty_body),
                )
                return
            }
            shown.forEach { party ->
                val subtitle = if (isAllParties) {
                    listOfNotNull(
                        displayName(party.partyType),
                        party.code.takeIf(String::isNotBlank),
                    ).joinToString(" · ")
                } else party.code
                // The Worker balance report omits zero balances; a missing
                // ID here therefore represents the server's zero result.
                Sections.row(
                    rows,
                    R.drawable.ic_nav_books,
                    masterRecordName(party.name),
                    subtitle,
                    formatPaise(report.balances[party.id] ?: 0L),
                ) { shell.openPartyLedger(party.id) }
            }
        }
        rerenderPartyRows = { query -> renderRows(query) }
        renderRows()

            } finally {
                if (generation == reportLoadGeneration) finishPullToRefresh()
            }
        }
    }

    private fun formatPaise(value: Long): String = IndianNumberPolicy.currencyFromPaise(value)

    private data class PartyBalanceReport(
        val parties: List<PosApi.Party>?,
        val balances: Map<Int, Long>?,
        val complete: Boolean,
    )

    companion object {
        private const val ARG_PARTY_TYPE = "party_type"
        private const val PARTY_TYPE_ALL = "all"

        fun newInstance(partyType: String) = PartyBalanceBreakdownFragment().apply {
            arguments = Bundle().apply { putString(ARG_PARTY_TYPE, partyType) }
        }
    }
}
