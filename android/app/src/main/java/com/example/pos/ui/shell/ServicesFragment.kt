package com.example.pos.ui.shell

import android.os.Bundle
import android.view.View
import androidx.lifecycle.lifecycleScope
import com.example.pos.R
import com.example.pos.data.PosDb
import com.example.pos.data.ProductEntity
import com.example.pos.databinding.FragmentPageBinding
import com.example.pos.net.PosApi
import com.example.pos.net.ServiceItem
import com.example.pos.net.ServiceProject
import com.example.pos.net.ServiceRateCard
import com.example.pos.net.ServiceTimesheet
import com.example.pos.ui.displayName
import com.example.pos.ui.masterRecordName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Job

/**
 * Phase 3 service workspace. This screen reads service master/capture data and
 * never posts a voucher. Billing, WIP and revenue-recognition actions remain
 * separate flows behind the server's accounting gates.
 */
class ServicesFragment : BindingFragment<FragmentPageBinding>(FragmentPageBinding::inflate) {

    private var cachedServices: List<ProductEntity> = emptyList()
    private var cachedLoadFailed = false
    private var remoteLoading = false
    private var remoteServices: List<ServiceItem>? = null
    private var rateCards: List<ServiceRateCard>? = null
    private var projects: List<ServiceProject>? = null
    private var timesheets: List<ServiceTimesheet>? = null
    private var loadJob: Job? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        b.header.headerTitle.setText(R.string.services_title)
        b.header.headerSubtitle.setText(R.string.services_subtitle)
        configurePullToRefresh(b.root) { loadWorkspace() }
    }

    override fun onResume() {
        super.onResume()
        loadWorkspace()
    }

    override fun onDestroyView() {
        loadJob?.cancel()
        loadJob = null
        super.onDestroyView()
    }

    private fun loadWorkspace() {
        loadJob?.cancel()
        // The Phase 3 GET routes require inventory.read, which the configured
        // till token already carries. Keep this main-phase read workspace
        // independent from the separately developed beta session-auth flow.
        val canReadServer = PosApi.configured
        cachedServices = emptyList()
        cachedLoadFailed = false
        remoteLoading = canReadServer
        remoteServices = null
        rateCards = null
        projects = null
        timesheets = null
        render()

        loadJob = viewLifecycleOwner.lifecycleScope.launch {
            try {
                try {
                    cachedServices = withContext(Dispatchers.IO) {
                        PosDb.get(requireContext()).dao().products().filter { it.kind == "service" }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    cachedLoadFailed = true
                }

                if (canReadServer) {
                    // Fetch sections independently: a permission or network problem
                    // in one endpoint must not hide data already returned by others.
                    val serviceJob = async(Dispatchers.IO) {
                        captureServiceListRead { PosApi.fetchServiceItems() }
                    }
                    val rateCardJob = async(Dispatchers.IO) {
                        captureServiceListRead { PosApi.fetchServiceRateCards() }
                    }
                    val projectJob = async(Dispatchers.IO) {
                        captureServiceListRead { PosApi.fetchServiceProjects() }
                    }
                    val timesheetJob = async(Dispatchers.IO) {
                        captureServiceListRead { PosApi.fetchServiceTimesheets() }
                    }
                    remoteServices = serviceJob.await()
                    rateCards = rateCardJob.await()
                    projects = projectJob.await()
                    timesheets = timesheetJob.await()
                    remoteLoading = false
                }

                if (!isAdded) return@launch
                render()
            } finally {
                finishPullToRefresh()
            }
        }
    }

    private fun render() {
        b.pageBody.removeAllViews()
        renderAccess()
        renderCachedServices()

        if (PosApi.configured) {
            renderRemoteServices()
            renderRateCards()
            renderProjects()
            renderTimesheets()
        }
    }

    private fun renderAccess() {
        val access = Sections.section(b.pageBody, getString(R.string.services_section_access))
        when {
            !PosApi.configured -> Sections.empty(
                access,
                R.drawable.ic_cloud,
                getString(R.string.services_connection_title),
                getString(R.string.services_connection_body),
            )
            else -> Sections.empty(
                access,
                R.drawable.ic_cloud,
                getString(R.string.services_connected_title),
                getString(R.string.services_connected_body),
            )
        }
    }

    private fun renderCachedServices() {
        val section = Sections.section(b.pageBody, getString(R.string.services_section_catalogue))
        when {
            cachedLoadFailed -> {
                Sections.empty(
                    section,
                    R.drawable.ic_cloud,
                    getString(R.string.services_cache_failed_title),
                    getString(R.string.services_cache_failed_body),
                )
                Sections.row(
                    section,
                    R.drawable.ic_cloud,
                    getString(R.string.company_users_retry),
                    onClick = ::loadWorkspace,
                )
            }
            cachedServices.isEmpty() -> Sections.empty(
                section,
                R.drawable.ic_nav_stock,
                getString(R.string.services_cache_empty_title),
                getString(R.string.services_cache_empty_body),
            )
            else -> cachedServices.forEach { item ->
                Sections.row(
                    section,
                    R.drawable.ic_nav_stock,
                    masterRecordName(item.name),
                    getString(
                        R.string.services_cache_item_subtitle,
                        item.taxCode.ifBlank { "SAC not set" },
                        formatServicePaise(item.pricePaise),
                    ),
                )
            }
        }
    }

    private fun renderRemoteServices() {
        val section = Sections.section(b.pageBody, getString(R.string.services_section_master))
        if (remoteLoading) {
            Sections.loading(section, getString(R.string.loading_title), getString(R.string.services_loading))
            return
        }
        when {
            remoteServices == null -> {
                Sections.empty(
                    section,
                    R.drawable.ic_cloud,
                    getString(R.string.services_load_failed_title),
                    getString(R.string.services_load_failed_body),
                )
                Sections.row(
                    section,
                    R.drawable.ic_cloud,
                    getString(R.string.company_users_retry),
                    onClick = ::loadWorkspace,
                )
            }
            remoteServices!!.isEmpty() -> Sections.empty(
                section,
                R.drawable.ic_nav_stock,
                getString(R.string.services_server_empty_title),
                getString(R.string.services_server_empty_body),
            )
            else -> remoteServices!!.forEach { item ->
                val basis = item.billingBasis?.replace('_', ' ')?.let(::displayName)
                    ?: getString(R.string.services_basis_unassigned)
                Sections.row(
                    section,
                    R.drawable.ic_nav_stock,
                    masterRecordName(item.name),
                    "${item.id} · $basis · ${formatServiceGstRate(item.gstRateBps)} GST",
                    trailing = formatServicePaise(item.pricePaise),
                )
            }
        }
    }

    private fun renderRateCards() {
        val section = Sections.section(b.pageBody, getString(R.string.services_section_rate_cards))
        if (renderLoadingOrFailure(section, rateCards)) return
        if (rateCards!!.isEmpty()) {
            Sections.empty(section, R.drawable.ic_nav_stock, getString(R.string.services_rate_cards_empty_title), getString(R.string.services_rate_cards_empty_body))
        } else {
            rateCards!!.forEach { card ->
                val tier = card.clientTier?.let(::displayName) ?: getString(R.string.services_default_tier)
                Sections.row(
                    section,
                    R.drawable.ic_cloud,
                    card.productId,
                    "$tier · ${displayName(card.rateUnit.replace('_', ' '))} · ${card.effectiveFrom}–${card.effectiveTo ?: "…"}",
                    trailing = formatServicePaise(card.ratePaise),
                )
            }
        }
    }

    private fun renderProjects() {
        val section = Sections.section(b.pageBody, getString(R.string.services_section_projects))
        if (renderLoadingOrFailure(section, projects)) return
        if (projects!!.isEmpty()) {
            Sections.empty(section, R.drawable.ic_nav_stock, getString(R.string.services_projects_empty_title), getString(R.string.services_projects_empty_body))
        } else {
            projects!!.forEach { project ->
                val budget = project.budgetPaise?.let(::formatServicePaise)
                    ?: getString(R.string.services_budget_not_set)
                Sections.row(
                    section,
                    R.drawable.ic_nav_stock,
                    displayName(project.name),
                    "${project.code} · ${displayName(project.status.replace('_', ' '))} · $budget",
                )
            }
        }
    }

    private fun renderTimesheets() {
        val section = Sections.section(b.pageBody, getString(R.string.services_section_timesheets))
        if (renderLoadingOrFailure(section, timesheets)) return
        if (timesheets!!.isEmpty()) {
            Sections.empty(section, R.drawable.ic_nav_stock, getString(R.string.services_timesheets_empty_title), getString(R.string.services_timesheets_empty_body))
        } else {
            timesheets!!.forEach { entry ->
                val state = if (entry.billable) getString(R.string.services_billable) else getString(R.string.services_non_billable)
                val billed = if (entry.billed) getString(R.string.services_billed) else getString(R.string.services_unbilled)
                Sections.row(
                    section,
                    R.drawable.ic_cloud,
                    entry.workDate,
                    "${formatServiceMinutes(entry.minutes)} · $state · $billed",
                    trailing = entry.ratePaise?.let(::formatServicePaise),
                )
            }
        }
    }

    /** Returns true when a list is still loading or failed and was rendered. */
    private fun <T> renderLoadingOrFailure(
        container: android.widget.LinearLayout,
        values: List<T>?,
    ): Boolean {
        if (remoteLoading) {
            Sections.loading(container, getString(R.string.loading_title), getString(R.string.services_loading))
            return true
        }
        if (values == null) {
            Sections.empty(container, R.drawable.ic_cloud, getString(R.string.services_load_failed_title), getString(R.string.services_load_failed_body))
            Sections.row(
                container,
                R.drawable.ic_cloud,
                getString(R.string.company_users_retry),
                onClick = ::loadWorkspace,
            )
            return true
        }
        return false
    }
}
