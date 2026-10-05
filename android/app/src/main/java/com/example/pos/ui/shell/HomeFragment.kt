package com.example.pos.ui.shell

import android.os.Bundle
import android.view.View
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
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
    }

    override fun onResume() {
        super.onResume()
        val card = b.deviceStatus
        card.removeAllViews()
        val rows = Sections.section(card, getString(R.string.home_device_status))
        Sections.empty(rows, R.drawable.ic_cloud, getString(R.string.loading_title), getString(R.string.home_device_scope))
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val db = PosDb.get(requireContext())
                val snapshot = db.withTransaction {
                    val dao = db.dao()
                    Triple(dao.products().size, dao.pendingCount(), dao.failedCount())
                }
                rows.removeAllViews()
                Sections.row(rows, R.drawable.ic_nav_stock, getString(R.string.home_cached_items), getString(R.string.home_catalogue_hint), snapshot.first.toString()) {
                    shell.navigateTo(ShellDestination.STOCK)
                }
                Sections.row(rows, R.drawable.ic_cloud, getString(R.string.home_pending_sales), getString(R.string.home_pending_hint), snapshot.second.toString())
                Sections.row(rows, R.drawable.ic_info, getString(R.string.home_rejected_sales), getString(R.string.home_rejected_hint), snapshot.third.toString())
                Sections.row(rows, null, getString(R.string.home_device_scope))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                rows.removeAllViews()
                Sections.empty(rows, R.drawable.ic_info, getString(R.string.local_data_error_title), getString(R.string.local_data_error_body))
            }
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
