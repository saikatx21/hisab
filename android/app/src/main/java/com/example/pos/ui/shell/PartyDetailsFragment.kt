package com.example.pos.ui.shell

import android.os.Bundle
import android.view.View
import androidx.lifecycle.lifecycleScope
import com.example.pos.R
import com.example.pos.data.PosDb
import com.example.pos.ledger.LocalPartyJournalBalancePolicy
import com.example.pos.net.PosApi
import com.example.pos.party.CustomerLookupPolicy
import com.example.pos.ui.IndianDatePolicy
import com.example.pos.party.PartyDetailsPolicy
import com.example.pos.party.PartyTransactionPolicy
import com.example.pos.ui.displayName
import com.example.pos.ui.masterRecordName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Read-only party profile and server-computed statement surface. */
class PartyDetailsFragment : BindingFragment<com.example.pos.databinding.FragmentPageBinding>(
    com.example.pos.databinding.FragmentPageBinding::inflate,
) {
    private val partyId: Int get() = requireArguments().getInt(ARG_ID)
    private val partyName: String get() = requireArguments().getString(ARG_NAME).orEmpty()
    private val partyType: String get() = requireArguments().getString(ARG_TYPE).orEmpty()
    private val partyGstin: String? get() = requireArguments().getString(ARG_GSTIN)
    private val partyPhone: String? get() = requireArguments().getString(ARG_PHONE)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        b.header.headerTitle.setText(R.string.parties_details_title)
        b.header.headerSubtitle.text = displayName(partyType)
        if (!PosApi.configured || !PosApi.signedIn || !PosApi.isAdmin) {
            val access = Sections.section(b.pageBody, getString(R.string.parties_section_access))
            Sections.empty(access, R.drawable.ic_lock, getString(R.string.signin_required_title), getString(R.string.parties_requires_admin))
            return
        }

        configurePullToRefresh(b.root) { loadPartyLedger() }
        loadPartyLedger()
    }

    private var ledgerLoadGeneration = 0L

    private fun loadPartyLedger() {
        if (!isAdded) return
        val generation = ++ledgerLoadGeneration
        b.pageBody.removeAllViews()
        val statement = Sections.section(b.pageBody, getString(R.string.parties_details_statement))
        Sections.loading(statement, getString(R.string.loading_title), getString(R.string.parties_details_loading))
        val requestSessionId = PosApi.customerLookupSessionId
        val requestCompanyScope = PosApi.customerCacheScope
        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val remoteLedger = SuspendFallbackPolicy.capture {
                    withContext(Dispatchers.IO) { PosApi.fetchPartyLedger(partyId) }
                }.getOrNull()
                val localJournalResult = if (remoteLedger != null && !requestCompanyScope.isNullOrBlank()) {
                    SuspendFallbackPolicy.capture {
                        withContext(Dispatchers.IO) {
                            PosDb.get(appContext).dao()
                                .localPartyJournalMovements(requestCompanyScope, partyId, remoteLedger.asOf)
                        }
                    }.getOrNull()
                } else emptyList()
                val localJournalMovements = localJournalResult.orEmpty()
                val adjustedLedger = remoteLedger?.takeIf { localJournalResult != null }?.let { remote ->
                    runCatching {
                        remote.copy(
                            outstandingPaise = Math.addExact(
                                remote.outstandingPaise,
                                LocalPartyJournalBalancePolicy.aggregate(localJournalMovements)[partyId] ?: 0L,
                            ),
                        )
                    }.getOrNull()
                }
                if (!isAdded || generation != ledgerLoadGeneration) return@launch
                val isCurrentScope = CustomerLookupPolicy.isCurrentScope(
                    requestCompanyScope, requestSessionId,
                    PosApi.customerCacheScope, PosApi.customerLookupSessionId,
                )
                if (!isCurrentScope || !PosApi.isAdmin) {
                    b.pageBody.removeAllViews()
                    val access = Sections.section(b.pageBody, getString(R.string.parties_section_access))
                    Sections.empty(access, R.drawable.ic_lock, getString(R.string.signin_required_title), getString(R.string.parties_requires_admin))
                    return@launch
                }
                if (adjustedLedger != null) {
                    HomePartyBalanceCachePolicy.rememberRecentlyViewedParty(
                        requestCompanyScope,
                        requestSessionId,
                        partyId,
                        adjustedLedger.outstandingPaise,
                    )
                }
                b.pageBody.removeAllViews()
                if (adjustedLedger == null) {
                    val failed = Sections.section(b.pageBody, getString(R.string.parties_details_statement))
                    Sections.empty(failed, R.drawable.ic_cloud, getString(R.string.parties_details_title), getString(R.string.parties_details_failed))
                    Sections.row(
                        failed,
                        R.drawable.ic_cloud,
                        getString(R.string.company_users_retry),
                        onClick = { loadPartyLedger() },
                    )
                    return@launch
                }
                val ledger = adjustedLedger
                val profile = Sections.section(b.pageBody, getString(R.string.parties_details_profile))
                Sections.row(profile, null, masterRecordName(partyName.ifBlank { ledger.party.name }), PartyDetailsPolicy.subtitle(partyType.ifBlank { ledger.party.partyType }, partyGstin, partyPhone))
                Sections.row(
                    profile,
                    R.drawable.ic_nav_books,
                    getString(R.string.parties_details_title),
                    getString(R.string.parties_details_summary, PartyTransactionPolicy.formatPaise(ledger.outstandingPaise), ledger.asOf),
                )
                renderPartyActions(ledger.party)
                if (localJournalMovements.isNotEmpty()) {
                    val localJournals = Sections.section(b.pageBody, getString(R.string.party_details_local_journals))
                    localJournalMovements.forEach { movement ->
                        val delta = LocalPartyJournalBalancePolicy.movementDeltaPaise(
                            movement.partyType, movement.accountCode, movement.debitPaise, movement.creditPaise,
                        )
                        if (delta == 0L) return@forEach
                        Sections.row(
                            localJournals,
                            R.drawable.ic_nav_books,
                            "${IndianDatePolicy.display(movement.date)} · ${movement.reference ?: getString(R.string.journal_entry_title)}",
                            movement.narration.ifBlank { null },
                            PartyTransactionPolicy.formatPaise(delta),
                        )
                    }
                }
                Sections.row(
                    profile,
                    R.drawable.ic_nav_books,
                    getString(R.string.report_item_party_activity),
                    getString(R.string.report_item_party_activity_hint),
                ) {
                    (activity as? ShellActivity)?.openPartyItemReport(partyId)
                }
                val aging = Sections.section(b.pageBody, getString(R.string.parties_details_aging))
                Sections.row(aging, R.drawable.ic_nav_books, PartyDetailsPolicy.agingSummary(ledger.aging))
                val entries = Sections.section(b.pageBody, getString(R.string.parties_details_statement))
                if (ledger.entries.isEmpty()) {
                    Sections.empty(entries, R.drawable.ic_nav_books, getString(R.string.parties_details_statement), getString(R.string.parties_details_no_entries))
                } else {
                    ledger.entries.forEach { entry ->
                        val mode = entry.mode?.let { " · ${displayName(it)}" }.orEmpty()
                        Sections.row(
                            entries,
                            R.drawable.ic_nav_books,
                            "${IndianDatePolicy.display(entry.date)} · ${displayName(entry.type.replace('_', ' '))}$mode",
                            entry.narration.ifBlank { null },
                            PartyTransactionPolicy.formatPaise(entry.amountPaise),
                        )
                    }
                }
            } finally {
                if (generation == ledgerLoadGeneration) finishPullToRefresh()
            }
        }
    }

    private fun renderPartyActions(party: PosApi.Party) {
        val shell = activity as? ShellActivity ?: return
        val actions = Sections.section(b.pageBody, getString(R.string.party_details_quick_actions))
        PartyDetailsPolicy.transactionActions(party.partyType).forEach { action ->
            val label = when (action) {
                PartyDetailsPolicy.TransactionAction.PAY_IN -> R.string.home_add_transaction_pay_in
                PartyDetailsPolicy.TransactionAction.PAY_OUT -> R.string.home_add_transaction_payout
                PartyDetailsPolicy.TransactionAction.CASH_SALE -> R.string.party_details_cash_sale
                PartyDetailsPolicy.TransactionAction.CREDIT_SALE -> R.string.party_details_credit_sale
                PartyDetailsPolicy.TransactionAction.PURCHASE -> R.string.home_add_transaction_purchase
                PartyDetailsPolicy.TransactionAction.PURCHASE_ORDER -> R.string.home_add_transaction_purchase_order
                PartyDetailsPolicy.TransactionAction.SALE_ORDER -> R.string.home_add_transaction_sale_order
                PartyDetailsPolicy.TransactionAction.SALE_ASSET -> R.string.home_add_transaction_sale_asset
                PartyDetailsPolicy.TransactionAction.PURCHASE_ASSET -> R.string.home_add_transaction_purchase_asset
                PartyDetailsPolicy.TransactionAction.PARTY_TRANSFER -> R.string.home_add_transaction_party_transfer
                PartyDetailsPolicy.TransactionAction.EXPENSE -> R.string.home_add_transaction_expense
            }
            Sections.row(actions, R.drawable.ic_nav_books, getString(label)) {
                when (action) {
                    PartyDetailsPolicy.TransactionAction.PAY_IN,
                    PartyDetailsPolicy.TransactionAction.PAY_OUT -> shell.openPartyTransactionShortcut(party)
                    PartyDetailsPolicy.TransactionAction.CASH_SALE -> shell.openPartySale(party, credit = false)
                    PartyDetailsPolicy.TransactionAction.CREDIT_SALE -> shell.openPartySale(party, credit = true)
                    PartyDetailsPolicy.TransactionAction.PURCHASE ->
                        shell.openHomeTransactionShortcut(AddTransactionMenuPolicy.Action.PURCHASE)
                    PartyDetailsPolicy.TransactionAction.PURCHASE_ORDER ->
                        shell.openHomeTransactionShortcut(AddTransactionMenuPolicy.Action.PURCHASE_ORDER)
                    PartyDetailsPolicy.TransactionAction.SALE_ORDER ->
                        shell.openHomeTransactionShortcut(AddTransactionMenuPolicy.Action.SALE_ORDER)
                    PartyDetailsPolicy.TransactionAction.SALE_ASSET ->
                        shell.openHomeTransactionShortcut(AddTransactionMenuPolicy.Action.SALE_ASSET)
                    PartyDetailsPolicy.TransactionAction.PURCHASE_ASSET ->
                        shell.openHomeTransactionShortcut(AddTransactionMenuPolicy.Action.PURCHASE_ASSET)
                    PartyDetailsPolicy.TransactionAction.PARTY_TRANSFER ->
                        shell.openHomeTransactionShortcut(AddTransactionMenuPolicy.Action.PARTY_TRANSFER)
                    PartyDetailsPolicy.TransactionAction.EXPENSE ->
                        shell.openHomeTransactionShortcut(AddTransactionMenuPolicy.Action.EXPENSE)
                }
            }
        }
    }

    companion object {
        private const val ARG_ID = "party_id"
        private const val ARG_NAME = "party_name"
        private const val ARG_TYPE = "party_type"
        private const val ARG_GSTIN = "party_gstin"
        private const val ARG_PHONE = "party_phone"

        fun newInstance(party: PosApi.Party) = PartyDetailsFragment().apply {
            arguments = Bundle().apply {
                putInt(ARG_ID, party.id)
                putString(ARG_NAME, party.name)
                putString(ARG_TYPE, party.partyType)
                putString(ARG_GSTIN, party.gstin)
                putString(ARG_PHONE, party.phone)
            }
        }
    }
}
