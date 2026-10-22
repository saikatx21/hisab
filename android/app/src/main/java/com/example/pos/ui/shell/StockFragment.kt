package com.example.pos.ui.shell

import android.os.Bundle
import android.view.View
import android.view.WindowManager
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.pos.R
import com.example.pos.data.PosDb
import com.example.pos.data.ProductEntity
import com.example.pos.databinding.FragmentStockBinding
import com.example.pos.net.PosApi
import com.example.pos.ui.displayName
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Reads the existing device cache, not the admin-only stock valuation report. */
class StockFragment : BindingFragment<FragmentStockBinding>(FragmentStockBinding::inflate) {

    private var catalog: List<ProductEntity> = emptyList()
    private val adapter = CatalogAdapter(::showDetails)
    private var loaded = false

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        loaded = false
        b.header.headerTitle.setText(R.string.stock_title)
        b.header.headerSubtitle.setText(R.string.stock_subtitle)
        b.catalogueList.layoutManager = LinearLayoutManager(requireContext())
        b.catalogueList.adapter = adapter
        b.catalogueSearch.doAfterTextChanged { render() }
        b.filters.setOnCheckedStateChangeListener { _, _ -> render() }
        b.refreshCatalog.setOnClickListener { refreshCatalog() }
        b.empty.emptyIcon.setImageResource(R.drawable.ic_nav_stock)
    }

    override fun onDestroyView() {
        b.catalogueList.adapter = null
        super.onDestroyView()
    }

    override fun onResume() {
        super.onResume()
        loaded = false
        empty(getString(R.string.loading_title), getString(R.string.stock_cache_scope))
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                catalog = PosDb.get(requireContext()).dao().products()
                loaded = true
                render()
                if (catalogLoadAction(PosApi.configured) == CatalogLoadAction.CACHE_THEN_REFRESH) {
                    // Stock is also an online catalogue screen. Load the Room
                    // cache immediately, then refresh it without requiring the
                    // operator to discover the button first. A successful load
                    // seeds the same cache used by Sell, so the next offline
                    // visit still has items.
                    refreshCatalog()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                empty(getString(R.string.local_data_error_title), getString(R.string.local_data_error_body))
            }
        }
    }

    private fun render() {
        if (!loaded) return
        val term = b.catalogueSearch.text?.toString().orEmpty().trim()
        val shown = catalog.filter { item ->
            val matchesKind = when (b.filters.checkedChipId) {
                R.id.filter_goods -> item.kind == "good"
                R.id.filter_services -> item.kind == "service"
                R.id.filter_unavailable -> item.kind == "good" && item.stock != null && item.stock <= 0
                else -> true
            }
            matchesKind && listOf(item.name, item.code, item.barcode, item.taxCode, item.id)
                .any { it?.contains(term, ignoreCase = true) == true }
        }
        adapter.submitList(shown)
        b.catalogueStatus.text = getString(R.string.stock_results, shown.size, catalog.size)
        if (shown.isEmpty()) {
            empty(
                getString(if (catalog.isEmpty()) R.string.stock_empty_title else R.string.stock_no_matches),
                getString(if (catalog.isEmpty()) R.string.stock_empty_body else R.string.stock_adjust_search),
            )
        } else {
            b.empty.root.isVisible = false
            b.catalogueList.isVisible = true
        }
    }

    /** Refreshes the device cache without making the Stock screen a valuation report. */
    private fun refreshCatalog() {
        if (!PosApi.configured) {
            Snackbar.make(b.root, R.string.stock_refresh_not_configured, Snackbar.LENGTH_LONG).show()
            return
        }

        b.refreshCatalog.isEnabled = false
        b.catalogueStatus.setText(R.string.stock_refreshing)
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val fresh = withContext(Dispatchers.IO) { PosApi.fetchProducts() }
                withContext(Dispatchers.IO) {
                    PosDb.get(requireContext()).dao().replaceCatalog(fresh)
                }
                catalog = fresh
                loaded = true
                render()
                Snackbar.make(b.root, R.string.stock_refresh_success, Snackbar.LENGTH_SHORT).show()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Keep the last known cache visible. A failed refresh must not
                // turn a usable offline catalogue into an empty screen.
                render()
                Snackbar.make(b.root, R.string.stock_refresh_failed, Snackbar.LENGTH_LONG).show()
            }
            b.refreshCatalog.isEnabled = true
        }
    }

    private fun empty(title: String, body: String) {
        b.catalogueList.isVisible = false
        b.empty.root.isVisible = true
        b.empty.emptyTitle.text = title
        b.empty.emptyBody.text = body
    }

    private fun showDetails(item: ProductEntity) {
        val quantity = when {
            item.kind == "service" -> getString(R.string.item_non_stock)
            item.stock == null -> getString(R.string.item_stock_unknown)
            else -> getString(R.string.item_cached_quantity, item.stock, item.unit)
        }
        val details = buildString {
            append(getString(R.string.item_detail_id, item.id)).append("\n\n")
            append(getString(R.string.item_detail_price, cachedPrice(item))).append("\n")
            append(getString(when (item.priceMode) {
                "inclusive" -> R.string.item_price_inclusive
                "exclusive" -> R.string.item_price_exclusive
                else -> R.string.item_price_shop_default
            })).append("\n")
            append(getString(R.string.item_detail_stock, quantity)).append("\n")
            if (item.taxCode.isNotBlank()) append(getString(R.string.item_detail_tax_code, item.taxCode)).append("\n")
            item.barcode?.let { append(getString(R.string.item_detail_barcode, it)).append("\n") }
            append("\n").append(getString(R.string.stock_cache_scope))
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(displayName(item.name))
            .setMessage(details)
            .setPositiveButton(R.string.close, null)
            .show()
            .window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
}
