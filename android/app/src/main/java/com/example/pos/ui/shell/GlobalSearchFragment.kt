package com.example.pos.ui.shell

import android.os.Bundle
import android.view.View
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import com.example.pos.R
import com.example.pos.data.PosDb
import com.example.pos.data.ProductEntity
import com.example.pos.databinding.FragmentPageBinding
import com.example.pos.databinding.ViewGlobalSearchBinding
import com.example.pos.net.PosApi
import com.example.pos.party.CustomerLookupPolicy
import com.example.pos.party.PartyPolicy
import com.example.pos.search.GlobalSearchPolicy
import com.example.pos.ui.displayName
import com.example.pos.ui.masterRecordName
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * One search box over the cached item catalogue and, for a signed-in
 * owner/admin, the server party list. Reached from Home, like Vyapar's
 * toolbar search opening a dedicated results screen. It filters data the
 * existing Stock/Parties screens already fetch; it adds no server endpoint.
 */
class GlobalSearchFragment : BindingFragment<FragmentPageBinding>(FragmentPageBinding::inflate) {

    private var query = ""
    private var items: List<ProductEntity> = emptyList()
    private var parties: List<PosApi.Party> = emptyList()
    private var partiesAccessible = false
    private var itemsLoadFailed = false
    private var partiesLoadFailed = false
    private var itemsLoading = false
    private var partiesLoading = false
    private var partyDataSessionId: String? = null
    private var partyDataCompanyScope: String? = null
    private var loadGeneration = 0L
    private var loadJob: Job? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        b.header.headerTitle.setText(R.string.search_title)
        b.header.headerSubtitle.setText(R.string.search_subtitle)
        configurePullToRefresh(b.root) { load() }

        val box = ViewGlobalSearchBinding.inflate(layoutInflater, b.pageBody, false)
        b.pageBody.addView(box.root)
        box.searchQuery.doAfterTextChanged {
            query = it?.toString().orEmpty()
            render()
        }
        box.searchQuery.requestFocus()

        render()
        load()
    }

    override fun onDestroyView() {
        loadJob?.cancel()
        loadJob = null
        super.onDestroyView()
    }

    private fun load() {
        loadJob?.cancel()
        val request = ++loadGeneration
        val requestSessionId = PosApi.customerLookupSessionId
        val requestCompanyScope = PosApi.customerCacheScope
        partiesAccessible = PosApi.signedIn && PosApi.isAdmin
        if (partyDataSessionId != requestSessionId || partyDataCompanyScope != requestCompanyScope) {
            parties = emptyList()
            partiesLoadFailed = false
            partyDataSessionId = requestSessionId
            partyDataCompanyScope = requestCompanyScope
        }
        itemsLoading = true
        partiesLoading = partiesAccessible
        render()
        loadJob = viewLifecycleOwner.lifecycleScope.launch {
            try {
                partiesAccessible = PosApi.signedIn && PosApi.isAdmin
                if (partyDataSessionId != requestSessionId || partyDataCompanyScope != requestCompanyScope) {
                    parties = emptyList()
                    partiesLoadFailed = false
                    partyDataSessionId = requestSessionId
                    partyDataCompanyScope = requestCompanyScope
                }
                try {
                    items = withContext(Dispatchers.IO) { PosDb.get(requireContext()).dao().products() }
                    itemsLoadFailed = false
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    itemsLoadFailed = true
                }
                if (!partiesAccessible) {
                    parties = emptyList()
                    partiesLoadFailed = false
                    partiesLoading = false
                } else {
                    try {
                        val loadedParties = withContext(Dispatchers.IO) { PosApi.fetchParties() }
                        if (isCurrentPartyScope(requestCompanyScope, requestSessionId)) {
                            if (loadedParties == null) {
                                partiesLoadFailed = true
                            } else {
                                parties = loadedParties
                                partiesLoadFailed = false
                            }
                        } else {
                            parties = emptyList()
                            partiesAccessible = PosApi.signedIn && PosApi.isAdmin
                            partiesLoadFailed = partiesAccessible
                            partyDataSessionId = PosApi.customerLookupSessionId
                            partyDataCompanyScope = PosApi.customerCacheScope
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        if (isCurrentPartyScope(requestCompanyScope, requestSessionId)) {
                            partiesLoadFailed = true
                        } else {
                            parties = emptyList()
                            partiesAccessible = PosApi.signedIn && PosApi.isAdmin
                            partiesLoadFailed = partiesAccessible
                            partyDataSessionId = PosApi.customerLookupSessionId
                            partyDataCompanyScope = PosApi.customerCacheScope
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                itemsLoadFailed = true
            } finally {
                if (request == loadGeneration) {
                    itemsLoading = false
                    partiesLoading = false
                    finishPullToRefresh()
                }
            }
            if (isAdded && request == loadGeneration) render()
        }
    }

    private fun isCurrentPartyScope(companyScope: String?, sessionId: String?): Boolean =
        CustomerLookupPolicy.isCurrentScope(
            companyScope, sessionId, PosApi.customerCacheScope, PosApi.customerLookupSessionId,
        ) && PosApi.signedIn && PosApi.isAdmin

    /** Keeps the search box (child 0) and rebuilds the result sections below it. */
    private fun render() {
        while (b.pageBody.childCount > 1) b.pageBody.removeViewAt(1)

        val term = query.trim()
        if (term.isEmpty()) {
            Sections.empty(
                Sections.section(b.pageBody, getString(R.string.search_results)),
                R.drawable.ic_cloud,
                getString(R.string.search_prompt_title),
                getString(R.string.search_prompt_body),
            )
            return
        }

        val matchedItems = items.filter {
            GlobalSearchPolicy.matchesItem(it.name, it.code, it.barcode, it.taxCode, it.id, term)
        }
        val matchedParties = parties.filter {
            PartyPolicy.matchesListFilter(it.name, it.code, it.phone, it.partyType, term, null)
        }

        val itemsSection = Sections.section(b.pageBody, getString(R.string.search_section_items))
        if (itemsLoadFailed && !itemsLoading) {
            Sections.row(
                itemsSection,
                R.drawable.ic_cloud,
                getString(R.string.search_load_failed_title),
                getString(R.string.search_load_failed_body),
            ) { load() }
        }
        if (matchedItems.isEmpty() && itemsLoading) {
            Sections.loading(
                itemsSection,
                getString(R.string.search_items_loading_title),
                getString(R.string.search_items_loading_body),
            )
        } else if (matchedItems.isEmpty() && !itemsLoadFailed) {
            Sections.empty(
                itemsSection, R.drawable.ic_nav_stock,
                getString(R.string.search_no_matches_title), getString(R.string.search_no_matches_body),
            )
        } else {
            matchedItems.take(MAX_RESULTS).forEach { item ->
                Sections.row(itemsSection, R.drawable.ic_nav_stock, masterRecordName(item.name), item.code) {
                    shell.openItemDetails(item)
                }
            }
        }

        val partiesSection = Sections.section(b.pageBody, getString(R.string.search_section_parties))
        when {
            !partiesAccessible -> Sections.empty(
                partiesSection, R.drawable.ic_lock,
                getString(R.string.signin_required_title), getString(R.string.parties_requires_admin),
            )
            partiesLoading && matchedParties.isEmpty() -> Sections.loading(
                partiesSection,
                getString(R.string.search_parties_loading_title),
                getString(R.string.search_parties_loading_body),
            )
            partiesLoadFailed -> {
                Sections.row(
                    partiesSection,
                    R.drawable.ic_cloud,
                    getString(R.string.search_load_failed_title),
                    getString(R.string.search_load_failed_body),
                ) { load() }
                matchedParties.take(MAX_RESULTS).forEach { party ->
                    Sections.row(partiesSection, R.drawable.ic_lock, masterRecordName(party.name), displayName(party.partyType)) {
                        shell.openPartyDetails(party)
                    }
                }
            }
            matchedParties.isEmpty() -> Sections.empty(
                partiesSection, R.drawable.ic_nav_stock,
                getString(R.string.search_no_matches_title), getString(R.string.search_no_matches_body),
            )
            else -> matchedParties.take(MAX_RESULTS).forEach { party ->
                Sections.row(partiesSection, R.drawable.ic_lock, masterRecordName(party.name), displayName(party.partyType)) {
                    shell.openPartyDetails(party)
                }
            }
        }
    }

    private companion object {
        /** Keeps a long result set from stalling the main thread laying out rows. */
        const val MAX_RESULTS = 25
    }
}
