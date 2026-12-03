package com.example.pos.ui.shell

import android.os.Bundle
import android.view.View
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.room.withTransaction
import com.example.pos.R
import com.example.pos.data.PosDb
import com.example.pos.databinding.FragmentHomeBinding
import com.example.pos.databinding.ViewQuickActionBinding
import com.example.pos.net.PosApi
import com.example.pos.ui.displayName
import java.text.DateFormat
import java.util.Calendar
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A device workspace, not a substitute for company-wide ledger reports. */
class HomeFragment : BindingFragment<FragmentHomeBinding>(FragmentHomeBinding::inflate) {

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        b.greeting.text = greetingFor(Calendar.getInstance().get(Calendar.HOUR_OF_DAY))
        b.today.text = DateFormat.getDateInstance(DateFormat.FULL).format(Date())
        b.companyIdentity.text = getString(
            if (PosApi.signedIn) R.string.home_company_loading else R.string.home_company_signed_out,
        )

        b.homeSearchEntry.root.setOnClickListener { shell.openSearch() }
        b.homeSellAction.root.contentDescription = getString(R.string.home_sell_title)
        b.homeSellAction.root.setOnClickListener {
            shell.navigateTo(ShellDestination.SELL)
        }
        b.homeSyncStatus.setOnClickListener { shell.openSalesQueue() }

        quickAction(b.qaStock, R.drawable.ic_nav_stock, R.string.qa_stock, R.string.qa_stock_hint, ShellDestination.STOCK)
        quickAction(b.qaBooks, R.drawable.ic_nav_books, R.string.qa_books, R.string.qa_books_hint, ShellDestination.BOOKS)
        quickAction(b.qaMore, R.drawable.ic_palette, R.string.qa_settings, R.string.qa_settings_hint, ShellDestination.MORE)
        b.dashboardSnapshot.snapshotCachedMetric.setOnClickListener {
            shell.navigateTo(ShellDestination.STOCK)
        }
        b.dashboardSnapshot.snapshotPendingMetric.setOnClickListener {
            shell.openSalesQueue()
        }
        b.dashboardSnapshot.snapshotRejectedMetric.setOnClickListener {
            shell.openSalesQueue()
        }
    }

    override fun onResume() {
        super.onResume()
        renderSnapshotLoading()
        viewLifecycleOwner.lifecycleScope.launch {
            val profile = withContext(Dispatchers.IO) { PosApi.fetchCompanyProfile() }
            if (!isAdded) return@launch
            b.companyIdentity.text = profile?.let {
                getString(
                    R.string.home_company_identity,
                    displayName(it.legalName.ifBlank { getString(R.string.company_title) }),
                    it.companyCode ?: getString(R.string.company_loading),
                )
            } ?: getString(
                if (PosApi.signedIn) R.string.home_company_loading else R.string.home_company_signed_out,
            )
        }
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val db = PosDb.get(requireContext())
                val snapshot = db.withTransaction {
                    val dao = db.dao()
                    Triple(dao.products().size, dao.pendingCount(), dao.failedCount())
                }
                renderSnapshot(snapshot.first, snapshot.second, snapshot.third)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                renderSnapshotError()
            }
        }
    }

    private fun renderSnapshotLoading() {
        b.homeSyncStatusText.setText(R.string.home_sync_checking)
        with(b.dashboardSnapshot) {
            snapshotProgress.isVisible = true
            snapshotLoading.isVisible = true
            snapshotMetrics.isVisible = false
            snapshotEmpty.root.isVisible = false
        }
    }

    private fun renderSnapshot(cachedItems: Int, pendingSales: Int, rejectedSales: Int) {
        b.homeSyncStatusText.text = when {
            rejectedSales > 0 -> getString(R.string.home_sync_rejected, rejectedSales)
            pendingSales > 0 -> getString(R.string.home_sync_pending, pendingSales)
            else -> getString(R.string.home_sync_clear)
        }
        with(b.dashboardSnapshot) {
            snapshotProgress.isVisible = false
            snapshotLoading.isVisible = false
            snapshotEmpty.root.isVisible = false
            snapshotMetrics.isVisible = true
            snapshotCachedValue.text = cachedItems.toString()
            snapshotPendingValue.text = pendingSales.toString()
            snapshotRejectedValue.text = rejectedSales.toString()
            snapshotCachedMetric.contentDescription = getString(
                R.string.home_snapshot_cached_content_description,
                cachedItems,
            )
            snapshotPendingMetric.contentDescription = getString(
                R.string.home_snapshot_pending_content_description,
                pendingSales,
            )
            snapshotRejectedMetric.contentDescription = getString(
                R.string.home_snapshot_rejected_content_description,
                rejectedSales,
            )
        }
    }

    private fun renderSnapshotError() {
        b.homeSyncStatusText.setText(R.string.home_sync_error)
        with(b.dashboardSnapshot) {
            snapshotProgress.isVisible = false
            snapshotLoading.isVisible = false
            snapshotMetrics.isVisible = false
            snapshotEmpty.emptyIcon.setImageResource(R.drawable.ic_info)
            snapshotEmpty.emptyTitle.setText(R.string.home_snapshot_error_title)
            snapshotEmpty.emptyBody.setText(R.string.home_snapshot_error_body)
            snapshotEmpty.root.isVisible = true
        }
    }

    private fun quickAction(
        tile: ViewQuickActionBinding,
        @DrawableRes icon: Int,
        @StringRes label: Int,
        @StringRes hint: Int,
        dest: ShellDestination,
    ) {
        tile.qaIcon.setImageResource(icon)
        tile.qaLabel.setText(label)
        tile.qaHint.setText(hint)
        tile.root.contentDescription = getString(label)
        tile.root.setOnClickListener { shell.navigateTo(dest) }
    }
}
