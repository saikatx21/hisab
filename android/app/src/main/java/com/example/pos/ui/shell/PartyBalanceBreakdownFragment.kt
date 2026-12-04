package com.example.pos.ui.shell

import android.os.Bundle
import android.view.View
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import com.example.pos.R
import com.example.pos.databinding.FragmentPageBinding
import com.example.pos.net.PosApi
import com.example.pos.ui.displayName
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.math.BigDecimal
import java.text.NumberFormat
import java.util.Locale

/** Interactive dashboard drill-down; party rows open the existing ledger actions. */
class PartyBalanceBreakdownFragment : BindingFragment<FragmentPageBinding>(FragmentPageBinding::inflate) {
    private val partyType: String get() = requireArguments().getString(ARG_PARTY_TYPE).orEmpty()

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val isCustomer = partyType == "customer"
        b.header.headerTitle.setText(
            if (isCustomer) R.string.dashboard_debtor_detail_title else R.string.dashboard_creditor_detail_title,
        )
        b.header.headerSubtitle.setText(R.string.dashboard_party_balance_subtitle)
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
        Sections.empty(rows, R.drawable.ic_cloud, getString(R.string.loading_title), getString(R.string.dashboard_loading))

        viewLifecycleOwner.lifecycleScope.launch {
            val session = PosApi.customerLookupSessionId
            val balances = withContext(Dispatchers.IO) { PosApi.fetchPartyBalances(partyType) }
            if (!isAdded) return@launch
            if (session != PosApi.customerLookupSessionId || !PosApi.isAdmin) {
                b.pageBody.removeAllViews()
                Sections.empty(
                    b.pageBody,
                    R.drawable.ic_lock,
                    getString(R.string.dashboard_login_title),
                    getString(R.string.dashboard_login_body),
                )
                return@launch
            }
            if (balances == null) {
                b.pageBody.removeAllViews()
                Sections.empty(
                    b.pageBody,
                    R.drawable.ic_cloud,
                    getString(R.string.dashboard_party_balance_failed),
                    getString(R.string.dashboard_party_balance_subtitle),
                )
                return@launch
            }

            fun renderRows(query: String = search.text?.toString().orEmpty()) {
                rows.removeAllViews()
                val shown = balances.filter {
                    it.party.name.contains(query, ignoreCase = true) ||
                        it.party.code.contains(query, ignoreCase = true)
                }
                if (shown.isEmpty()) {
                    Sections.empty(
                        rows,
                        R.drawable.ic_nav_books,
                        getString(R.string.dashboard_party_balance_empty_title),
                        getString(R.string.dashboard_party_balance_empty_body),
                    )
                    return
                }
                shown.forEach { balance ->
                    Sections.row(
                        rows,
                        R.drawable.ic_nav_books,
                        displayName(balance.party.name),
                        balance.party.code,
                        formatPaise(balance.outstandingPaise),
                    ) { shell.openPartyLedger(balance.party.id) }
                }
            }
            renderRows()
            search.doAfterTextChanged { renderRows(it?.toString().orEmpty()) }
        }
    }

    private fun formatPaise(value: Long): String = NumberFormat.getCurrencyInstance(Locale("en", "IN"))
        .format(BigDecimal.valueOf(value, 2))

    companion object {
        private const val ARG_PARTY_TYPE = "party_type"

        fun newInstance(partyType: String) = PartyBalanceBreakdownFragment().apply {
            arguments = Bundle().apply { putString(ARG_PARTY_TYPE, partyType) }
        }
    }
}
