package com.example.pos.ui.shell

import android.os.Bundle
import android.view.View
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.lifecycle.lifecycleScope
import androidx.room.withTransaction
import com.example.pos.R
import com.example.pos.data.PosDb
import com.example.pos.data.ProductEntity
import com.example.pos.databinding.FragmentHomeBinding
import com.example.pos.databinding.ViewQuickActionBinding
import com.example.pos.net.PosApi
import com.example.pos.ui.displayName
import java.text.DateFormat
import java.util.Calendar
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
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
        b.homeSellAction.root.setOnClickListener { shell.navigateTo(ShellDestination.SELL) }
        b.homeSyncStatus.setOnClickListener { shell.openSalesQueue() }
        b.homePartiesEntry.root.setOnClickListener { shell.openParties() }
        b.homeStockInfo.root.setOnClickListener { shell.navigateTo(ShellDestination.STOCK) }

        quickAction(b.qaStock, R.drawable.ic_nav_stock, R.string.qa_stock, R.string.qa_stock_hint, ShellDestination.STOCK)
        quickAction(b.qaBooks, R.drawable.ic_nav_books, R.string.qa_books, R.string.qa_books_hint, ShellDestination.BOOKS)
        quickAction(b.qaMore, R.drawable.ic_palette, R.string.qa_settings, R.string.qa_settings_hint, ShellDestination.MORE)
    }

    override fun onResume() {
        super.onResume()
        renderStockInfoLoading()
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
                val context = requireContext()
                val snapshot = withContext(Dispatchers.IO) {
                    PosDb.switchCatalogScope(context, PosApi.currentCompanyId)
                    val db = PosDb.get(context)
                    db.withTransaction {
                        val dao = db.dao()
                        Triple(dao.products(), dao.pendingCount(), dao.failedCount())
                    }
                }
                if (!isAdded) return@launch
                renderStockInfo(snapshot.first)
                b.homeSyncStatusText.text = when {
                    snapshot.third > 0 -> getString(R.string.home_sync_rejected, snapshot.third)
                    snapshot.second > 0 -> getString(R.string.home_sync_pending, snapshot.second)
                    else -> getString(R.string.home_sync_clear)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!isAdded) return@launch
                renderStockInfoError()
                b.homeSyncStatusText.setText(R.string.home_sync_error)
            }
        }
    }

    private fun renderStockInfoLoading() {
        b.homeSyncStatusText.setText(R.string.home_sync_checking)
        b.homeStockInfo.homeStockInfoStatus.setText(R.string.home_stock_info_loading)
        b.homeStockInfo.homeStockItemCount.text = "—"
        b.homeStockInfo.homeStockInCount.text = "—"
        b.homeStockInfo.homeStockOutCount.text = "—"
    }

    private fun renderStockInfo(products: List<ProductEntity>) {
        val goods = products.filter { it.kind == "good" }
        val inStock = goods.count { it.stockMilli != null && it.stockMilli > 0 }
        val outOfStock = goods.count { it.stockMilli == 0L }
        b.homeStockInfo.homeStockItemCount.text = products.size.toString()
        b.homeStockInfo.homeStockInCount.text = inStock.toString()
        b.homeStockInfo.homeStockOutCount.text = outOfStock.toString()
        b.homeStockInfo.homeStockInfoStatus.setText(R.string.home_stock_info_scope)
        b.homeStockInfo.root.contentDescription = getString(
            R.string.home_stock_info_content_description,
            products.size,
            inStock,
            outOfStock,
        )
    }

    private fun renderStockInfoError() {
        b.homeStockInfo.homeStockInfoStatus.setText(R.string.home_stock_info_error)
        b.homeStockInfo.homeStockItemCount.text = "—"
        b.homeStockInfo.homeStockInCount.text = "—"
        b.homeStockInfo.homeStockOutCount.text = "—"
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
