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
import java.text.DateFormat
import java.util.Calendar
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** A device workspace, not a substitute for company-wide ledger reports. */
class HomeFragment : BindingFragment<FragmentHomeBinding>(FragmentHomeBinding::inflate) {

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        b.greeting.text = greetingFor(Calendar.getInstance().get(Calendar.HOUR_OF_DAY))
        b.today.text = DateFormat.getDateInstance(DateFormat.FULL).format(Date())

        quickAction(b.qaSell, R.drawable.ic_nav_sell, R.string.qa_sell, R.string.qa_sell_hint, ShellDestination.SELL)
        quickAction(b.qaStock, R.drawable.ic_nav_stock, R.string.qa_stock, R.string.qa_stock_hint, ShellDestination.STOCK)
        quickAction(b.qaBooks, R.drawable.ic_nav_books, R.string.qa_books, R.string.qa_books_hint, ShellDestination.BOOKS)
        quickAction(b.qaMore, R.drawable.ic_palette, R.string.qa_settings, R.string.qa_settings_hint, ShellDestination.MORE)
        b.dashboardSnapshot.snapshotCachedMetric.setOnClickListener {
            shell.navigateTo(ShellDestination.STOCK)
        }
        b.dashboardSnapshot.snapshotPendingMetric.setOnClickListener {
            shell.navigateTo(ShellDestination.SELL)
        }
        b.dashboardSnapshot.snapshotRejectedMetric.setOnClickListener {
            shell.navigateTo(ShellDestination.SELL)
        }
    }

    override fun onResume() {
        super.onResume()
        renderSnapshotLoading()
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
        with(b.dashboardSnapshot) {
            snapshotProgress.isVisible = true
            snapshotLoading.isVisible = true
            snapshotMetrics.isVisible = false
            snapshotEmpty.root.isVisible = false
        }
    }

    private fun renderSnapshot(cachedItems: Int, pendingSales: Int, rejectedSales: Int) {
        if (cachedItems == 0 && pendingSales == 0 && rejectedSales == 0) {
            renderSnapshotEmpty()
            return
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

    private fun renderSnapshotEmpty() {
        with(b.dashboardSnapshot) {
            snapshotProgress.isVisible = false
            snapshotLoading.isVisible = false
            snapshotMetrics.isVisible = false
            snapshotEmpty.emptyIcon.setImageResource(R.drawable.ic_nav_stock)
            snapshotEmpty.emptyTitle.setText(R.string.home_snapshot_empty_title)
            snapshotEmpty.emptyBody.setText(R.string.home_snapshot_empty_body)
            snapshotEmpty.root.isVisible = true
        }
    }

    private fun renderSnapshotError() {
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
