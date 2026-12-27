package com.example.pos.ui.shell

import android.os.Bundle
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.text.InputType
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.PopupMenu
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.view.isGone
import com.google.zxing.integration.android.IntentIntegrator
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.pos.R
import com.example.pos.data.PosDb
import com.example.pos.data.ProductEntity
import com.example.pos.data.LocalStockAdjustmentEntity
import com.example.pos.databinding.DialogItemCreateBinding
import com.example.pos.databinding.DialogStockAdjustBinding
import com.example.pos.databinding.FragmentStockBinding
import com.example.pos.net.PosApi
import com.example.pos.party.CustomerLookupPolicy
import com.example.pos.stock.StockCatalogRefreshPolicy
import com.example.pos.stock.BulkItemMutationPolicy
import com.example.pos.stock.StockAdjustPolicy
import com.example.pos.stock.StockItemExportLoadPolicy
import com.example.pos.stock.StockItemExportPolicy
import com.example.pos.stock.StockQuantityPolicy
import com.example.pos.stock.StockAdjustmentRetryPolicy
import com.example.pos.ledger.LocalLedgerRepository
import com.example.pos.ledger.LocalStockAdjustmentDraft
import com.example.pos.ledger.LocalStockAdjustmentPolicy
import com.example.pos.sync.OfflineDeviceKeyStore
import com.example.pos.item.ItemCategoryPolicy
import com.example.pos.item.ItemPhotoCachePolicy
import com.example.pos.ui.displayName
import com.example.pos.ui.masterRecordName
import com.example.pos.ui.titleCaseOnBlur
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Reads the existing device cache, not the admin-only stock valuation report. */
class StockFragment : BindingFragment<FragmentStockBinding>(FragmentStockBinding::inflate) {

    private data class StockAdjustmentAttemptKey(
        val companyId: String,
        val sessionId: String?,
        val itemId: String,
    )

    private var catalog: List<ProductEntity> = emptyList()
    private var isShowingInactive = false
    private var selectedItemIds: Set<String> = emptySet()
    private var selectedBrowseValue: String? = null
    private var productStockFilter = 0
    private var selectedLocationId: String? = null
    private var locationStockCompanyId: String? = null
    private var locationStockSnapshot: PosApi.ItemLocationStockSnapshot? = null
    private var stockByLocationAndItem: Map<Pair<String, String>, Long> = emptyMap()
    private var catalogRefreshGeneration = 0L
    private var pendingCreateItemPhoto: Uri? = null
    private var createItemPhotoStatus: TextView? = null
    private val unresolvedStockAdjustmentAttempts = mutableMapOf<
        StockAdjustmentAttemptKey,
        StockAdjustmentRetryPolicy.Request,
    >()
    private val adapter = CatalogAdapter(::showDetails, ::onSelectionChanged) {
        PosApi.signedIn && PosApi.canWriteInventory
    }
    private var loaded = false

    private val importItemsLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        uri?.let { importCsv(it, pendingReconcileExistingStock) }
    }

    private var pendingReconcileExistingStock = false

    private val itemPhotoPicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            pendingCreateItemPhoto = uri
            createItemPhotoStatus?.setText(R.string.item_image_selected)
        }
    }

    private val importStockLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        uri?.let { previewStockReconciliation(it) }
    }

    private var pendingTemplate: String? = null
    private val saveTemplateLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv"),
    ) { uri ->
        val csv = pendingTemplate
        pendingTemplate = null
        if (uri != null && csv != null) saveTemplate(uri, csv)
    }

    // Barcode scanning (F10). Decoded text fills the same search box the
    // existing name/code/barcode filter already reads.
    private val scanLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val scan = IntentIntegrator.parseActivityResult(result.resultCode, result.data)
        scan?.contents?.let { b.catalogueSearch.setText(it) }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        isShowingInactive = false
        selectedItemIds = emptySet()
        adapter.clearSelection()
        loaded = false
        b.header.root.isGone = true
        b.header.headerTitle.isGone = true
        b.header.headerSubtitle.isGone = true
        b.header.headerContent.isGone = true
        b.header.headerMarker.isGone = true
        b.header.catalogueFilter.isGone = true
        b.header.headerSettings.isGone = true
        b.header.headerMore.isGone = true
        b.catalogueList.layoutManager = LinearLayoutManager(requireContext())
        b.catalogueList.adapter = adapter
        PosApi.cachedShopForCurrentScope()?.let(::applyTransactionSettings)
        configurePullToRefresh(b.catalogueRefresh) { refreshCatalog(showSuccess = false) }
        b.catalogueSearch.doAfterTextChanged { render() }
        b.catalogueSearchLayout.setStartIconOnClickListener { launchStockBarcodeScan() }
        b.catalogueLocation.setOnClickListener { showLocationPicker() }
        b.filters.setOnCheckedStateChangeListener { _, _ ->
            selectedBrowseValue = null
            productStockFilter = 0
            adapter.clearSelection()
            render()
        }
        b.catalogueFilterAction.setOnClickListener {
            if (b.filters.checkedChipId == R.id.filter_products || b.filters.checkedChipId == R.id.filter_units) {
                showProductStockFilter()
            } else {
                Snackbar.make(b.root, R.string.stock_filter_products_only, Snackbar.LENGTH_SHORT).show()
            }
        }
        b.catalogueMoreAction.setOnClickListener { showCatalogueMenu() }
        b.catalogueGroupBack.setOnClickListener {
            selectedBrowseValue = null
            render()
        }
        b.createItem.setOnClickListener { showCreateItem() }
        b.stockQuickActions.setOnClickListener { showStockQuickActions() }
        b.stockReportsShortcut.setOnClickListener { showItemReports() }
        b.stockLinkSummary.setOnClickListener {
            (activity as? ShellActivity)?.openBookReport(BookReportKind.STOCK_SUMMARY)
        }
        b.stockLinkItemTools.setOnClickListener { showItemReports() }
        b.stockLinkImport.setOnClickListener { b.importItems.performClick() }
        b.selectionActive.setOnClickListener { applySelectedAvailability(isShowingInactive) }
        b.selectionDelete.setOnClickListener { confirmSelectedDelete() }
        b.selectionCancel.setOnClickListener { adapter.clearSelection() }
        b.importItems.setOnClickListener {
            if (!PosApi.signedIn || !PosApi.canWriteInventory) {
                Snackbar.make(b.root, R.string.item_import_requires_admin, Snackbar.LENGTH_LONG).show()
            } else {
                showUnifiedItemImport()
            }
        }
        b.adjustStock.setOnClickListener { showAdjustPicker() }
        b.importStock.setOnClickListener {
            if (!PosApi.signedIn || !PosApi.canWriteInventory) {
                Snackbar.make(b.root, R.string.stock_adjust_requires_admin, Snackbar.LENGTH_LONG).show()
            } else {
                launchDocumentPicker {
                    importStockLauncher.launch(arrayOf(
                        "text/csv", "application/csv", "application/vnd.ms-excel",
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "application/octet-stream",
                    ))
                }
            }
        }
        b.empty.emptyIcon.setImageResource(R.drawable.ic_nav_stock)
    }

    override fun onDestroyView() {
        b.catalogueList.adapter = null
        super.onDestroyView()
    }

    override fun onResume() {
        super.onResume()
        loaded = false
        loading(getString(R.string.loading_title), getString(R.string.stock_cache_scope))
        val settingsCompanyId = PosApi.currentCompanyId
        val settingsSessionId = PosApi.currentSessionScopeId
        viewLifecycleOwner.lifecycleScope.launch {
            val shop = withContext(Dispatchers.IO) { runCatching { PosApi.fetchShop() }.getOrNull() }
            if (!isAdded || settingsCompanyId != PosApi.currentCompanyId ||
                settingsSessionId != PosApi.currentSessionScopeId
            ) return@launch
            shop?.let(::applyTransactionSettings)
        }
        if (locationStockCompanyId != PosApi.currentCompanyId) {
            locationStockCompanyId = PosApi.currentCompanyId
            locationStockSnapshot = null
            stockByLocationAndItem = emptyMap()
            selectedLocationId = null
        }
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val db = PosDb.get(requireContext())
                withContext(Dispatchers.IO) {
                    PosDb.switchCatalogScope(requireContext(), PosApi.currentCompanyId)
                }
                catalog = db.dao().products()
                if (db.dao().pendingCount() > 0) {
                    selectedLocationId = null
                    locationStockSnapshot = null
                    stockByLocationAndItem = emptyMap()
                }
                loaded = true
                render()
                if (catalogLoadAction(PosApi.configured) == CatalogLoadAction.CACHE_THEN_REFRESH) {
                    // The catalog above is the immediate screen state. Refresh
                    // only updates the Room cache and then the rendered list.
                    refreshCatalog(showSuccess = false)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                empty(getString(R.string.local_data_error_title), getString(R.string.local_data_error_body))
            }
        }
    }

    private fun applyTransactionSettings(shop: PosApi.Shop) {
        adapter.setShowPurchasePrice(shop.displayPurchasePrice)
        b.catalogueSearchLayout.isStartIconVisible = shop.barcodeScanningEnabled
    }

    private fun render() {
        if (!loaded) return
        updateLocationButton()
        val term = b.catalogueSearch.text?.toString().orEmpty().trim()
        val selectedTab = b.filters.checkedChipId
        if (selectedTab == R.id.filter_categories || selectedTab == R.id.filter_units) {
            renderBrowseGroups(selectedTab, term)
            return
        }
        b.catalogueGroupsScroll.isVisible = false
        b.catalogueGroupBack.isVisible = false
        b.catalogueList.isVisible = true
        val displayItems = catalogForSelectedLocation()
        val shown = displayItems.filter { item ->
            val matchesKind = when (b.filters.checkedChipId) {
                R.id.filter_products -> item.kind == "good"
                R.id.filter_services -> item.kind == "service"
                else -> true
            }
            val matchesStock = when (productStockFilter) {
                1 -> item.stockMilli != null && item.stockMilli > 0
                2 -> item.stockMilli != null && item.stockMilli <= 0
                else -> true
            }
            matchesKind && matchesStock && listOf(item.name, item.category, item.unit, item.code, item.barcode, item.taxCode, item.id)
                .any { it?.contains(term, ignoreCase = true) == true }
        }
        adapter.submitList(shown)
        updateSelectionActions()
        b.catalogueStatus.text = getString(R.string.stock_results, shown.size, displayItems.size)
        if (shown.isEmpty()) {
            empty(
                getString(
                    when {
                        isShowingInactive -> R.string.item_view_inactive
                        catalog.isEmpty() -> R.string.stock_empty_title
                        else -> R.string.stock_no_matches
                    },
                ),
                getString(when {
                    isShowingInactive -> R.string.item_inactive_empty
                    catalog.isNotEmpty() -> R.string.stock_adjust_search
                    PosApi.signedIn && PosApi.isAdmin -> R.string.stock_empty_body_admin
                    else -> R.string.stock_empty_body
                }),
            )
        } else {
            b.empty.root.isVisible = false
            b.catalogueList.isVisible = true
        }
    }

    private fun catalogForSelectedLocation(): List<ProductEntity> {
        val locationId = selectedLocationId ?: return catalog
        return catalog.map { item ->
            if (item.kind != "good") item
            else item.copy(stockMilli = stockByLocationAndItem[locationId to item.id] ?: 0L)
        }
    }

    private fun updateLocationButton() {
        b.catalogueLocation.isVisible = true
        val selected = locationStockSnapshot?.locations?.firstOrNull { it.id == selectedLocationId }
        b.catalogueLocation.text = selected?.let { displayName(it.name) }
            ?: getString(R.string.stock_location_all_godowns)
    }

    private fun showLocationPicker() {
        viewLifecycleOwner.lifecycleScope.launch {
            val pendingCount = try {
                withContext(Dispatchers.IO) {
                    PosDb.get(requireContext()).dao().pendingCount()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (isAdded) {
                    Snackbar.make(b.root, R.string.stock_location_unavailable, Snackbar.LENGTH_INDEFINITE)
                        .setAction(R.string.company_users_retry) { showLocationPicker() }
                        .show()
                }
                return@launch
            }
            if (!isAdded) return@launch
            if (pendingCount > 0) {
                Snackbar.make(b.root, R.string.stock_location_pending_sales, Snackbar.LENGTH_LONG).show()
                return@launch
            }
            showLocationPickerForSyncedStock()
        }
    }

    private fun showLocationPickerForSyncedStock() {
        val snapshot = locationStockSnapshot
        if (snapshot == null || locationStockCompanyId != PosApi.currentCompanyId) {
            if (!PosApi.configured || !PosApi.signedIn) {
                Snackbar.make(b.root, R.string.stock_location_unavailable, Snackbar.LENGTH_LONG).show()
                return
            }
            b.catalogueLocation.isEnabled = false
            b.catalogueLocation.setText(R.string.stock_location_loading)
            val expectedCompany = PosApi.currentCompanyId
            val expectedSession = PosApi.customerLookupSessionId
            viewLifecycleOwner.lifecycleScope.launch {
                val loadedSnapshot = try {
                    withContext(Dispatchers.IO) { PosApi.fetchItemLocationStockSnapshot() }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                if (!isAdded) return@launch
                b.catalogueLocation.isEnabled = true
                if (expectedCompany != PosApi.currentCompanyId || expectedSession != PosApi.customerLookupSessionId) {
                    updateLocationButton()
                    return@launch
                }
                val pendingSalesCount = withContext(Dispatchers.IO) {
                    SuspendFallbackPolicy.capture {
                        PosDb.get(requireContext()).dao().pendingCount()
                    }.getOrNull()
                }
                when (StockCatalogRefreshPolicy.pendingQueueState(pendingSalesCount)) {
                    StockCatalogRefreshPolicy.PendingQueueState.UNAVAILABLE -> {
                        updateLocationButton()
                        Snackbar.make(b.root, R.string.stock_location_unavailable, Snackbar.LENGTH_INDEFINITE)
                            .setAction(R.string.company_users_retry) { showLocationPickerForSyncedStock() }
                            .show()
                        return@launch
                    }
                    StockCatalogRefreshPolicy.PendingQueueState.HAS_PENDING_SALES -> {
                        updateLocationButton()
                        Snackbar.make(b.root, R.string.stock_location_pending_sales, Snackbar.LENGTH_LONG).show()
                        return@launch
                    }
                    StockCatalogRefreshPolicy.PendingQueueState.CLEAR -> Unit
                }
                if (loadedSnapshot == null) {
                    updateLocationButton()
                    Snackbar.make(b.root, R.string.stock_location_unavailable, Snackbar.LENGTH_INDEFINITE)
                        .setAction(R.string.company_users_retry) { showLocationPickerForSyncedStock() }
                        .show()
                    return@launch
                }
                locationStockCompanyId = expectedCompany
                locationStockSnapshot = loadedSnapshot
                stockByLocationAndItem = loadedSnapshot.items.associate { stock ->
                    (stock.locationId to stock.itemId) to stock.quantityMilli
                }
                updateLocationButton()
                showLocationPickerForSyncedStock()
            }
            return
        }

        val locations = snapshot.locations
        val labels = buildList {
            add(getString(R.string.stock_location_all_godowns))
            locations.forEach { location ->
                val name = displayName(location.name)
                add(if (location.active) name else getString(R.string.stock_location_inactive, name))
            }
        }.toTypedArray()
        val selectedIndex = selectedLocationId?.let { id -> locations.indexOfFirst { it.id == id } + 1 } ?: 0
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.stock_location_choose)
            .setSingleChoiceItems(labels, selectedIndex) { dialog, which ->
                selectedLocationId = locations.getOrNull(which - 1)?.id
                adapter.clearSelection()
                render()
                dialog.dismiss()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun renderBrowseGroups(selectedTab: Int, term: String) {
        adapter.clearSelection()
        b.itemSelectionActions.isVisible = false
        val isCategory = selectedTab == R.id.filter_categories
        val chosen = selectedBrowseValue
        if (chosen != null) {
            b.catalogueGroupsScroll.isVisible = false
            b.catalogueGroupBack.isVisible = true
            b.catalogueGroupBack.setText(if (isCategory) R.string.stock_browse_all_categories else R.string.stock_browse_all_units)
            b.catalogueList.isVisible = true
            val rows = catalogForSelectedLocation().filter { item ->
                val matchesGroup = if (isCategory) CatalogBrowsePolicy.contains(chosen, item.category)
                    else item.kind == "good" && CatalogBrowsePolicy.contains(chosen, item.unit)
                val matchesStock = when (productStockFilter) {
                    1 -> item.stockMilli != null && item.stockMilli > 0
                    2 -> item.stockMilli != null && item.stockMilli <= 0
                    else -> true
                }
                matchesGroup && matchesStock && listOf(item.name, item.code, item.barcode, item.id)
                    .any { it?.contains(term, ignoreCase = true) == true }
            }
            adapter.submitList(rows)
            b.catalogueStatus.text = getString(R.string.stock_group_items, rows.size)
            if (rows.isEmpty()) {
                empty(getString(R.string.stock_no_matches), getString(R.string.stock_adjust_search))
            } else {
                b.empty.root.isVisible = false
            }
            return
        }

        b.catalogueGroupsScroll.isVisible = true
        b.catalogueGroupBack.isVisible = false
        b.catalogueList.isVisible = false
        b.empty.root.isVisible = false
        b.catalogueGroups.removeAllViews()
        val groups = if (isCategory) {
            CatalogBrowsePolicy.groups(catalog.map { it.category })
        } else {
            CatalogBrowsePolicy.groups(catalog.filter { it.kind == "good" }.map { it.unit })
        }.filter { it.name.contains(term, ignoreCase = true) }

        b.catalogueStatus.text = getString(R.string.stock_group_count, groups.size)
        if (groups.isEmpty()) {
            Sections.empty(
                b.catalogueGroups,
                R.drawable.ic_nav_stock,
                getString(if (isCategory) R.string.stock_categories_empty else R.string.stock_units_empty),
                getString(if (isCategory) R.string.stock_categories_empty_hint else R.string.stock_units_empty_hint),
            )
            return
        }
        val rows = Sections.section(
            b.catalogueGroups,
            getString(if (isCategory) R.string.stock_filter_categories else R.string.stock_filter_units),
        )
        groups.forEach { group ->
            Sections.row(
                rows,
                R.drawable.ic_nav_stock,
                com.example.pos.ui.displayName(group.name),
                trailing = getString(if (isCategory) R.string.stock_category_count else R.string.stock_unit_count, group.count),
            ) {
                selectedBrowseValue = group.name
                render()
            }
        }
    }

    private fun showProductStockFilter() {
        val options = arrayOf(
            getString(R.string.stock_filter_option_everything),
            getString(R.string.stock_filter_option_in_stock),
            getString(R.string.stock_filter_option_out_of_stock),
        )
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.stock_filter_dialog_title)
            .setSingleChoiceItems(options, productStockFilter) { dialog, selected ->
                productStockFilter = selected
                render()
                dialog.dismiss()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** Clear stale filters after writes so newly added catalogue/stock rows are visible. */
    private fun resetCatalogueFilters() {
        if (b.filters.checkedChipId != R.id.filter_products) b.filters.check(R.id.filter_products)
        if (!b.catalogueSearch.text.isNullOrEmpty()) b.catalogueSearch.setText("")
    }

    private fun showStockQuickActions() {
        val context = requireContext()
        fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
        val groups = listOf(
            R.string.stock_tools_inventory to listOf(
                StockQuickAction.CREATE_ITEM,
                StockQuickAction.ADJUST_STOCK,
                StockQuickAction.RECONCILE_STOCK,
            ),
            R.string.stock_tools_catalogue to listOf(
                StockQuickAction.SEARCH_ITEMS,
                StockQuickAction.IMPORT_ITEMS,
                StockQuickAction.SCAN_ITEM,
                StockQuickAction.EXPORT_ITEMS,
            ),
            R.string.stock_tools_insights to listOf(
                StockQuickAction.STOCK_MOVEMENT_REPORT,
                StockQuickAction.STOCK_SUMMARY_REPORT,
                StockQuickAction.ITEM_ACTIVITY_REPORT,
                StockQuickAction.STOCK_REPORTS,
            ),
        )
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 4, 16, 0)
        }
        lateinit var dialog: androidx.appcompat.app.AlertDialog
        groups.forEach { (heading, actions) ->
            content.addView(TextView(context).apply {
                text = getString(heading)
                setPadding(4, 14, 4, 4)
                setTextAppearance(R.style.TextAppearance_Hisab_Section)
            })
            val grid = GridLayout(context).apply {
                columnCount = 3
                setPadding(0, dp(2), 0, 0)
            }
            actions.forEach { action ->
                val tile = MaterialCardView(context).apply {
                    radius = dp(14).toFloat()
                    cardElevation = 0f
                    strokeWidth = dp(1)
                    setStrokeColor(ContextCompat.getColor(context, R.color.color_border))
                    setCardBackgroundColor(ContextCompat.getColor(context, R.color.color_surface_container))
                    isClickable = true
                    isFocusable = true
                    foreground = context.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground)).let {
                        try { it.getDrawable(0) } finally { it.recycle() }
                    }
                    setOnClickListener {
                        dialog.dismiss()
                        when (action) {
                            StockQuickAction.CREATE_ITEM -> b.createItem.performClick()
                            StockQuickAction.SEARCH_ITEMS -> focusCatalogueSearch()
                            StockQuickAction.ADJUST_STOCK -> b.adjustStock.performClick()
                            StockQuickAction.IMPORT_ITEMS -> b.importItems.performClick()
                            StockQuickAction.RECONCILE_STOCK -> b.importStock.performClick()
                            StockQuickAction.SCAN_ITEM -> launchStockBarcodeScan()
                            StockQuickAction.STOCK_MOVEMENT_REPORT -> (activity as? ShellActivity)?.openBookReport(BookReportKind.STOCK_DETAIL)
                            StockQuickAction.STOCK_SUMMARY_REPORT -> (activity as? ShellActivity)?.openBookReport(BookReportKind.STOCK_SUMMARY)
                            StockQuickAction.STOCK_REPORTS -> showItemReports()
                            StockQuickAction.ITEM_ACTIVITY_REPORT -> (activity as? ShellActivity)?.openBookReport(BookReportKind.ITEM_ACTIVITY)
                            StockQuickAction.LOW_STOCK_REPORT -> (activity as? ShellActivity)?.openBookReport(BookReportKind.LOW_STOCK)
                            StockQuickAction.EXPORT_ITEMS -> exportStockItems()
                        }
                    }
                }
                val tileContent = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    setPadding(dp(4), dp(8), dp(4), dp(8))
                    minimumHeight = dp(88)
                }
                val icon = ImageView(context).apply {
                    setImageResource(when (action) {
                        StockQuickAction.STOCK_REPORTS,
                        StockQuickAction.STOCK_MOVEMENT_REPORT,
                        StockQuickAction.STOCK_SUMMARY_REPORT,
                        StockQuickAction.ITEM_ACTIVITY_REPORT,
                        StockQuickAction.LOW_STOCK_REPORT -> R.drawable.ic_nav_books
                        StockQuickAction.EXPORT_ITEMS -> R.drawable.ic_cloud
                        else -> R.drawable.ic_nav_stock
                    })
                    imageTintList = android.content.res.ColorStateList.valueOf(
                        ContextCompat.getColor(context, R.color.color_brand_navy),
                    )
                    layoutParams = LinearLayout.LayoutParams(dp(23), dp(23))
                }
                tileContent.addView(icon)
                tileContent.addView(TextView(context).apply {
                    text = getString(action.label)
                    setTextAppearance(R.style.TextAppearance_Hisab_Label)
                    gravity = Gravity.CENTER
                    maxLines = 2
                    setPadding(0, dp(5), 0, 0)
                })
                tile.addView(tileContent)
                grid.addView(tile, GridLayout.LayoutParams().apply {
                    rowSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                    columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                    width = 0
                    height = dp(96)
                    setMargins(dp(4), dp(4), dp(4), dp(4))
                })
            }
            content.addView(grid, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.stock_quick_actions)
            .setView(ScrollView(context).apply {
                configureThinVerticalScrollbar(this)
                addView(content)
            })
            .setNegativeButton(R.string.close, null)
            .create()
        dialog.show()
    }

    /** One-touch report shortcuts reuse the existing server-backed Books reports. */
    private fun showItemReports() {
        // Reports have their own full-screen, scrollable Books workspace. Opening
        // that destination keeps long report names and monetary values readable.
        (activity as? ShellActivity)?.navigateTo(ShellDestination.BOOKS)
    }

    /** Executes only after the Stock destination is attached by a launcher shortcut. */
    fun handleLauncherShortcut(action: String) {
        when (action) {
            AppShortcutAction.CREATE_ITEM -> b.createItem.performClick()
            AppShortcutAction.STOCK_ACTIONS -> showStockQuickActions()
            AppShortcutAction.ITEM_CATALOGUE -> focusCatalogueSearch()
            AppShortcutAction.ADD_STOCK -> b.importItems.performClick()
        }
    }

    private fun focusCatalogueSearch() {
        val search = b.catalogueSearch
        val input = requireContext().getSystemService(android.content.Context.INPUT_METHOD_SERVICE)
            as? android.view.inputmethod.InputMethodManager
        search.requestFocus()
        search.post {
            input?.showSoftInput(search, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private fun exportStockItems() {
        if (!PosApi.signedIn || !PosApi.canWriteInventory) {
            Snackbar.make(b.root, R.string.item_import_requires_admin, Snackbar.LENGTH_LONG).show()
            return
        }
        val expectedCompany = PosApi.currentCompanyId
        val expectedSession = PosApi.customerLookupSessionId
        if (!isCurrentStockScope(expectedCompany, expectedSession)) return
        val exportButton = b.stockQuickActions
        exportButton.isEnabled = false
        viewLifecycleOwner.lifecycleScope.launch {
            val csv = try {
                StockItemExportLoadPolicy.load {
                    withContext(Dispatchers.IO) {
                        PosApi.fetchReport("/reports/stock")?.let { raw ->
                            val items = org.json.JSONObject(raw).optJSONArray("items")
                                ?: return@withContext null
                            val rows = (0 until items.length()).mapNotNull { index ->
                                val row = items.optJSONObject(index) ?: return@mapNotNull null
                                StockItemExportPolicy.Item(
                                    id = row.optString("id"),
                                    name = row.optString("name"),
                                    salePricePaise = row.optLong("price"),
                                    purchasePricePaise = if (row.isNull("purchase_price_paise")) null
                                        else row.optLong("purchase_price_paise"),
                                    stockQuantity = row.optString("closing_qty", "0"),
                                    stockValuePaise = row.optLong("closing_value_paise"),
                                    category = row.optString("category", "general"),
                                )
                            }
                            StockItemExportPolicy.csv(rows)
                        }
                    }
                }
            } finally {
                exportButton.isEnabled = true
            }
            if (!isAdded) return@launch
            if (!isCurrentStockScope(expectedCompany, expectedSession)) {
                Snackbar.make(b.root, R.string.stock_scope_changed, Snackbar.LENGTH_LONG).show()
                return@launch
            }
            if (csv == null) {
                Snackbar.make(b.root, R.string.item_export_failed, Snackbar.LENGTH_INDEFINITE)
                    .setAction(R.string.company_users_retry) { exportStockItems() }
                    .show()
            } else {
                ReportRenderer.shareStockItemsCsv(requireContext(), csv)
            }
        }
    }

    private fun launchStockBarcodeScan() {
        scanLauncher.launch(IntentIntegrator(requireActivity()).createScanIntent())
    }

    /** Refreshes the device cache without making the Stock screen a valuation report. */
    private fun refreshCatalog(showSuccess: Boolean = true) {
        if (!PosApi.configured) {
            Snackbar.make(b.root, R.string.stock_refresh_not_configured, Snackbar.LENGTH_LONG).show()
            finishPullToRefresh()
            return
        }

        b.catalogueStatus.setText(R.string.stock_refreshing)
        val generation = ++catalogRefreshGeneration
        val includeInactive = isShowingInactive
        val expectedCompany = PosApi.currentCompanyId
        val expectedSession = PosApi.customerLookupSessionId
        viewLifecycleOwner.lifecycleScope.launch {
            var locationTask: kotlinx.coroutines.Deferred<PosApi.ItemLocationStockSnapshot?>? = null
            var locationTaskCollected = false
            try {
                locationTask = if (includeInactive) null else viewLifecycleOwner.lifecycleScope.async(Dispatchers.IO) {
                    try {
                        PosApi.fetchItemLocationStockSnapshot()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                }
                val fresh = withContext(Dispatchers.IO) {
                    PosApi.fetchProducts(includeInactive = includeInactive)
                }
                if (!isCurrentCatalogRefresh(generation, includeInactive, expectedCompany, expectedSession)) {
                    return@launch
                }

                val (displayCatalog, queueHasPendingSales) = if (!includeInactive) {
                    withContext(Dispatchers.IO) {
                        val dao = PosDb.get(requireContext()).dao()
                        val replaced = dao.replaceCatalogWhenSalesQueueIsClear(expectedCompany.orEmpty(), fresh)
                        (if (replaced) fresh else dao.products()) to !replaced
                    }
                } else {
                    fresh to false
                }
                val timing = StockCatalogRefreshPolicy.locationSnapshotTiming(selectedLocationId, includeInactive)
                if (timing == StockCatalogRefreshPolicy.LocationSnapshotTiming.WAIT) {
                    b.catalogueLocation.isEnabled = false
                    b.catalogueLocation.setText(R.string.stock_location_loading)
                }
                val locationSnapshot = if (
                    timing == StockCatalogRefreshPolicy.LocationSnapshotTiming.WAIT && !queueHasPendingSales
                ) {
                    locationTask?.await().also { locationTaskCollected = true }
                } else {
                    null
                }

                if (!isCurrentCatalogRefresh(generation, includeInactive, expectedCompany, expectedSession)) {
                    return@launch
                }
                if (!includeInactive) {
                    locationStockCompanyId = expectedCompany
                    if (queueHasPendingSales) {
                        selectedLocationId = null
                        locationStockSnapshot = null
                        stockByLocationAndItem = emptyMap()
                    } else if (timing == StockCatalogRefreshPolicy.LocationSnapshotTiming.WAIT) {
                        applyLocationSnapshot(locationSnapshot)
                        locationTaskCollected = true
                    } else if (timing == StockCatalogRefreshPolicy.LocationSnapshotTiming.BACKGROUND) {
                        b.catalogueLocation.isEnabled = false
                        b.catalogueLocation.setText(R.string.stock_location_loading)
                        val pendingLocationTask = locationTask
                        if (pendingLocationTask != null) {
                            locationTaskCollected = true
                            viewLifecycleOwner.lifecycleScope.launch {
                                try {
                                    val refreshedLocations = pendingLocationTask.await()
                                    if (!isCurrentCatalogRefresh(generation, includeInactive, expectedCompany, expectedSession)) {
                                        return@launch
                                    }
                                    val pendingSales = withContext(Dispatchers.IO) {
                                        PosDb.get(requireContext()).dao().pendingCount() > 0
                                    }
                                    if (pendingSales) {
                                        selectedLocationId = null
                                        locationStockSnapshot = null
                                        stockByLocationAndItem = emptyMap()
                                    } else {
                                        applyLocationSnapshot(refreshedLocations)
                                    }
                                    updateLocationButton()
                                    render()
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    if (isCurrentCatalogRefresh(generation, includeInactive, expectedCompany, expectedSession)) {
                                        locationStockSnapshot = null
                                        stockByLocationAndItem = emptyMap()
                                        updateLocationButton()
                                        Snackbar.make(b.root, R.string.stock_location_unavailable, Snackbar.LENGTH_INDEFINITE)
                                            .setAction(R.string.company_users_retry) { showLocationPickerForSyncedStock() }
                                            .show()
                                    }
                                } finally {
                                    if (view != null && generation == catalogRefreshGeneration) {
                                        b.catalogueLocation.isEnabled = true
                                    }
                                }
                            }
                        } else {
                            b.catalogueLocation.isEnabled = true
                            updateLocationButton()
                        }
                    }
                    if (queueHasPendingSales) {
                        b.catalogueLocation.isEnabled = true
                    }
                    if (timing == StockCatalogRefreshPolicy.LocationSnapshotTiming.WAIT) {
                        b.catalogueLocation.isEnabled = true
                    }
                }
                catalog = displayCatalog
                loaded = true
                render()
                if (showSuccess) {
                    Sections.success(b.root, getString(R.string.stock_refresh_success))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Keep the last known cache visible. A failed refresh must not
                // turn a usable offline catalogue into an empty screen.
                if (generation == catalogRefreshGeneration) {
                    if (selectedLocationId != null && locationStockSnapshot == null) {
                        selectedLocationId = null
                        updateLocationButton()
                    }
                    render()
                    Snackbar.make(b.root, R.string.stock_refresh_failed, Snackbar.LENGTH_INDEFINITE)
                        .setAction(R.string.company_users_retry) { refreshCatalog(showSuccess = false) }
                        .show()
                }
            } finally {
                if (!locationTaskCollected) locationTask?.cancel()
                if (generation == catalogRefreshGeneration) {
                    finishPullToRefresh()
                }
            }
        }
    }

    private fun isCurrentCatalogRefresh(
        generation: Long,
        includeInactive: Boolean,
        expectedCompany: String?,
        expectedSession: String?,
    ): Boolean = view != null && generation == catalogRefreshGeneration && includeInactive == isShowingInactive &&
        expectedCompany == PosApi.currentCompanyId && expectedSession == PosApi.customerLookupSessionId

    private fun applyLocationSnapshot(snapshot: PosApi.ItemLocationStockSnapshot?) {
        locationStockSnapshot = snapshot
        stockByLocationAndItem = snapshot?.items.orEmpty().associate { stock ->
            (stock.locationId to stock.itemId) to stock.quantityMilli
        }
        if (selectedLocationId !in snapshot?.locations.orEmpty().map { it.id }) {
            selectedLocationId = null
        }
    }

    private fun empty(title: String, body: String) {
        b.catalogueList.isVisible = false
        b.empty.root.isVisible = true
        b.empty.emptyIconBubble.isVisible = true
        b.empty.emptyProgress.isVisible = false
        b.empty.emptyTitle.text = title
        b.empty.emptyBody.text = body
    }

    private fun loading(title: String, body: String) {
        b.catalogueList.isVisible = false
        b.empty.root.isVisible = true
        b.empty.emptyIconBubble.isVisible = false
        b.empty.emptyProgress.isVisible = true
        b.empty.emptyTitle.text = title
        b.empty.emptyBody.text = body
    }

    private fun showDetails(item: ProductEntity) {
        (activity as? ShellActivity)?.openItemDetails(item)
    }

    private fun showCatalogueMenu() {
        val popup = PopupMenu(requireContext(), b.catalogueMoreAction)
        val markId = 1
        val showId = 2
        val deleteId = 3
        popup.menu.add(0, markId, 0, getString(
            if (isShowingInactive) R.string.item_bulk_mark_active else R.string.item_bulk_mark_inactive,
        )).isEnabled = selectedItemIds.isNotEmpty() && PosApi.canWriteInventory
        popup.menu.add(0, deleteId, 1, getString(R.string.item_bulk_delete))
            .isEnabled = selectedItemIds.isNotEmpty() && PosApi.canWriteInventory
        popup.menu.add(0, showId, 2, getString(
            if (isShowingInactive) R.string.stock_show_active_items else R.string.stock_show_inactive_items,
        )).isEnabled = PosApi.canWriteInventory
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                markId -> { applySelectedAvailability(isShowingInactive); true }
                deleteId -> { confirmSelectedDelete(); true }
                showId -> { showInactiveItems(); true }
                else -> false
            }
        }
        popup.show()
    }

    private fun showInactiveItems() {
        if (!PosApi.signedIn || !PosApi.canWriteInventory) {
            Snackbar.make(b.root, R.string.item_create_requires_admin, Snackbar.LENGTH_LONG).show()
            return
        }
        if (isShowingInactive) {
            isShowingInactive = false
            selectedItemIds = emptySet()
            adapter.clearSelection()
            b.catalogueMoreAction.isEnabled = true
            refreshCatalog(showSuccess = false)
            return
        }
        b.catalogueMoreAction.isEnabled = false
        val generation = ++catalogRefreshGeneration
        val expectedCompany = PosApi.currentCompanyId
        val expectedSession = PosApi.customerLookupSessionId
        viewLifecycleOwner.lifecycleScope.launch {
            val items = try {
                withContext(Dispatchers.IO) { PosApi.fetchProducts(includeInactive = true) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (!isAdded) return@launch
            b.catalogueMoreAction.isEnabled = true
            if (!isCurrentCatalogRefresh(generation, false, expectedCompany, expectedSession) ||
                !isCurrentStockScope(expectedCompany, expectedSession)
            ) return@launch
            if (items == null) {
                Snackbar.make(b.root, R.string.stock_refresh_failed, Snackbar.LENGTH_INDEFINITE)
                    .setAction(R.string.company_users_retry) { showInactiveItems() }
                    .show()
                return@launch
            }
            isShowingInactive = true
            catalog = items
            resetCatalogueFilters()
            selectedItemIds = emptySet()
            adapter.clearSelection()
            render()
        }
    }

    private fun onSelectionChanged(ids: Set<String>) {
        selectedItemIds = ids
        updateSelectionActions()
    }

    private fun updateSelectionActions() {
        val visible = selectedItemIds.isNotEmpty()
        b.itemSelectionActions.isVisible = visible
        if (!visible) return
        b.itemSelectionStatus.text = getString(R.string.item_bulk_selected_count, selectedItemIds.size)
        b.selectionActive.setText(if (isShowingInactive) R.string.item_bulk_mark_active else R.string.item_bulk_mark_inactive)
        // Deletion is available for active rows only; the server performs a
        // guarded soft delete so stock and posted history remain attributable.
        b.selectionDelete.isVisible = !isShowingInactive
    }

    private fun applySelectedAvailability(active: Boolean, delete: Boolean = false) {
        if (selectedItemIds.isEmpty()) return
        val ids = selectedItemIds.toList()
        val expectedCompany = PosApi.currentCompanyId
        val expectedSession = PosApi.customerLookupSessionId
        val changedIds = linkedSetOf<String>()
        val progress = MaterialAlertDialogBuilder(requireContext())
            .setMessage(R.string.item_bulk_working)
            .setCancelable(false)
            .create()
        progress.show()
        viewLifecycleOwner.lifecycleScope.launch {
            var succeeded = 0
            var failure: String? = null
            try {
                // Small batches keep many selected items from taking one full
                // network round trip each, while avoiding an unbounded request burst.
                val outcomes = mutableListOf<Pair<String, Result<PosApi.WriteResult?>>>()
                for (batch in ids.chunked(4)) {
                    if (!isCurrentBulkAvailabilityScope(expectedCompany, expectedSession)) break
                    outcomes += BulkItemMutationPolicy.captureEach(batch) { id ->
                        if (!isCurrentBulkAvailabilityScope(expectedCompany, expectedSession)) {
                            null
                        } else {
                            withContext(Dispatchers.IO) {
                                if (delete) PosApi.deleteItem(id) else PosApi.setItemActive(id, active)
                            }
                        }
                    }
                }
                if (!isCurrentBulkAvailabilityScope(expectedCompany, expectedSession)) return@launch
                outcomes.forEach { (id, outcome) ->
                    val result = outcome.getOrElse {
                        if (failure == null) failure = getString(R.string.parties_network_error)
                        null
                    }
                    when (result) {
                        null -> Unit
                        is PosApi.WriteResult.Ok -> { succeeded++; changedIds += id }
                        is PosApi.WriteResult.NotSignedIn -> if (failure == null) failure = getString(R.string.parties_not_signed_in)
                        is PosApi.WriteResult.NetworkError -> if (failure == null) failure = getString(R.string.parties_network_error)
                        is PosApi.WriteResult.Rejected -> if (failure == null) failure = result.message
                    }
                }
            } finally {
                progress.dismiss()
            }
            if (!isCurrentBulkAvailabilityScope(expectedCompany, expectedSession)) return@launch
            selectedItemIds = emptySet()
            adapter.clearSelection()
            if (succeeded > 0) {
                catalog = catalog.filterNot { it.id in changedIds }
                render()
                refreshCatalog(showSuccess = false)
            }
            val message = if (failure == null) getString(R.string.item_bulk_updated, succeeded)
            else getString(R.string.item_bulk_partial, succeeded, ids.size, failure)
            Snackbar.make(b.root, message, Snackbar.LENGTH_LONG).show()
        }
    }

    private fun isCurrentBulkAvailabilityScope(
        expectedCompany: String?,
        expectedSession: String?,
    ): Boolean = view != null && isCurrentStockScope(expectedCompany, expectedSession)

    private fun isCurrentStockScope(expectedCompany: String?, expectedSession: String?): Boolean =
        CustomerLookupPolicy.isCurrentScope(
            expectedCompany,
            expectedSession,
            PosApi.currentCompanyId,
            PosApi.customerLookupSessionId,
        )

    private fun confirmSelectedDelete() {
        if (selectedItemIds.isEmpty()) return
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.item_bulk_delete_title)
            .setMessage(R.string.item_bulk_delete_message)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.item_bulk_delete) { _, _ ->
                applySelectedAvailability(active = false, delete = true)
            }
            .show()
    }

    private fun showCreateItem() {
        if (!PosApi.signedIn || !PosApi.canWriteInventory) {
            Snackbar.make(b.root, R.string.item_create_requires_admin, Snackbar.LENGTH_LONG).show()
            return
        }
        val expectedCompany = PosApi.currentCompanyId
        val expectedSession = PosApi.customerLookupSessionId
        if (!isCurrentStockScope(expectedCompany, expectedSession)) return
        val content = DialogItemCreateBinding.inflate(layoutInflater)
        content.itemCategory.titleCaseOnBlur()
        pendingCreateItemPhoto = null
        createItemPhotoStatus = content.itemPhotoStatus
        content.itemPhotoChoose.setOnClickListener { itemPhotoPicker.launch("image/*") }
        val kinds = listOf("good", "service")
        val gstRates = listOf(0, 25, 300, 500, 1200, 1800, 2800)
        val gstLabels = listOf("0%", "0.25%", "3%", "5%", "12%", "18%", "28%")
        val taxInclusiveOptions = listOf("", "No", "Yes")
        val units = listOf("PCS", "KGS", "GMS", "LTR", "MLT", "MTR", "BOX", "PAC", "BAG", "DOZ", "BTL", "TUB", "SET", "PRS", "NOS", "NA")
        var selectedPrimaryUqc = units.first()
        var unitLibrary = units.map { PosApi.CompanyUnit(it, it, it) }
        val primaryAdapter = ArrayAdapter(requireContext(), android.R.layout.simple_list_item_1, units)
        val secondaryAdapter = ArrayAdapter(requireContext(), android.R.layout.simple_list_item_1, emptyList<String>())
        content.itemPrimaryUnitLabel.setAdapter(primaryAdapter)
        content.itemSecondaryUnitLabel.setAdapter(secondaryAdapter)
        content.itemSecondaryUnitLabel.doAfterTextChanged { text ->
            val hasSecondary = !text.isNullOrBlank()
            content.itemSecondaryUnitFactorLayout.visibility = if (hasSecondary) View.VISIBLE else View.GONE
            if (!hasSecondary) {
                content.itemSecondaryUnitFactor.setText("")
                content.itemSecondaryUnitFactor.error = null
            }
        }
        content.itemKind.setAdapter(ArrayAdapter(requireContext(), android.R.layout.simple_list_item_1, kinds))
        content.itemGstRate.setAdapter(ArrayAdapter(requireContext(), android.R.layout.simple_list_item_1, gstLabels))
        content.itemUnit.setAdapter(ArrayAdapter(requireContext(), android.R.layout.simple_list_item_1, units))
        content.itemTaxInclusive.setAdapter(ArrayAdapter(requireContext(), android.R.layout.simple_list_item_1, taxInclusiveOptions))
        content.itemKind.setText(kinds.first(), false)
        content.itemGstRate.setText(gstLabels.first(), false)
        content.itemUnit.setText(units.first(), false)
        content.itemPrimaryUnitLabel.setText(units.first(), false)
        content.itemTaxInclusive.setText("", false)
        content.itemUnit.setOnItemClickListener { _, _, position, _ ->
            val current = content.itemPrimaryUnitLabel.text?.toString().orEmpty()
            if (current.isBlank() || current.equals(selectedPrimaryUqc, ignoreCase = true)) {
                selectedPrimaryUqc = units.getOrNull(position).orEmpty()
                content.itemPrimaryUnitLabel.setText(selectedPrimaryUqc, false)
            } else {
                selectedPrimaryUqc = units.getOrNull(position).orEmpty()
            }
        }
        fun refreshUnitLibrary() {
            viewLifecycleOwner.lifecycleScope.launch {
                val fetched = withContext(Dispatchers.IO) { PosApi.fetchCompanyUnits() }
                if (!isAdded || !isCurrentStockScope(expectedCompany, expectedSession)) return@launch
                if (fetched != null) {
                    unitLibrary = units.map { PosApi.CompanyUnit(it, it, it) } + fetched
                    primaryAdapter.clear(); primaryAdapter.addAll(unitLibrary.map { it.name }.distinct()); primaryAdapter.notifyDataSetChanged()
                    secondaryAdapter.clear(); secondaryAdapter.addAll(fetched.map { it.name }); secondaryAdapter.notifyDataSetChanged()
                }
            }
        }
        refreshUnitLibrary()
        content.itemUnitLibraryAdd.setOnClickListener { showCreateUnitDialog { refreshUnitLibrary() } }

        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.item_create)
            .setView(content.root)
            .setPositiveButton(R.string.item_create_action, null)
            .setNegativeButton(R.string.close, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val id = content.itemId.text?.toString().orEmpty().trim()
                val name = masterRecordName(content.itemName.text?.toString().orEmpty()).trim()
                val category = content.itemCategory.text?.toString().orEmpty()
                val pricePaise = rupeesToPaise(content.itemPrice.text?.toString())
                val kind = content.itemKind.text?.toString().orEmpty()
                val gstIndex = gstLabels.indexOf(content.itemGstRate.text?.toString().orEmpty())
                val gstRateBps = gstRates.getOrNull(gstIndex)
                val unit = content.itemUnit.text?.toString().orEmpty()
                val primaryUnitLabel = content.itemPrimaryUnitLabel.text?.toString()?.trim().orEmpty().ifBlank { unit }
                val secondaryUnitLabel = content.itemSecondaryUnitLabel.text?.toString()?.trim().orEmpty()
                val secondaryUnit = unitLibrary.firstOrNull { it.name.equals(secondaryUnitLabel, ignoreCase = true) }
                val secondaryFactorMilli = content.itemSecondaryUnitFactor.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                    ?.let { runCatching { StockQuantityPolicy.parseMilli(it) }.getOrNull() }
                val taxCode = content.itemTaxCode.text?.toString().orEmpty().trim()
                val purchasePricePaise = content.itemPurchasePrice.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let(::rupeesToPaise)
                val openingQty = content.itemOpeningStockQty.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.toIntOrNull() ?: 0
                val minimumQtyText = content.itemMinimumStockQty.text?.toString()?.trim().orEmpty()
                val minimumQty = if (minimumQtyText.isBlank()) null else minimumQtyText.toIntOrNull()
                if (!ItemCategoryPolicy.isValid(category)) {
                    content.itemStatus.visibility = View.VISIBLE
                    content.itemStatus.setText(R.string.item_category_invalid)
                    return@setOnClickListener
                }
                if (!Regex("^[a-z0-9][a-z0-9_-]{0,62}$").matches(id) || name.isBlank() ||
                    pricePaise == null || pricePaise < 0 || kind !in kinds ||
                    gstRateBps == null || unit !in units || openingQty < 0 ||
                    unitLibrary.none { it.name.equals(primaryUnitLabel, ignoreCase = true) && it.uqc == unit } ||
                    (secondaryUnitLabel.isNotEmpty() && secondaryUnit == null) ||
                    (secondaryUnitLabel.isNotEmpty() && (secondaryFactorMilli == null || secondaryFactorMilli <= 0L)) ||
                    (secondaryUnitLabel.isEmpty() && content.itemSecondaryUnitFactor.text?.isNotBlank() == true) ||
                    (content.itemOpeningStockQty.text?.isNotBlank() == true && openingQty == 0) ||
                    (content.itemPurchasePrice.text?.isNotBlank() == true && (purchasePricePaise == null || purchasePricePaise < 0)) ||
                    (minimumQtyText.isNotBlank() && (minimumQty == null || minimumQty < 0)) ||
                    (openingQty > 0 && (purchasePricePaise == null || purchasePricePaise <= 0))
                ) {
                    if (secondaryUnitLabel.isNotEmpty() && (secondaryFactorMilli == null || secondaryFactorMilli <= 0L)) {
                        content.itemSecondaryUnitFactor.error = getString(R.string.item_secondary_unit_factor_invalid)
                    }
                    content.itemStatus.visibility = View.VISIBLE
                    content.itemStatus.setText(R.string.item_create_invalid)
                    return@setOnClickListener
                }
                content.itemStatus.visibility = View.VISIBLE
                content.itemStatus.setText(R.string.item_create_working)
                if (!isCurrentStockScope(expectedCompany, expectedSession)) {
                    dialog.dismiss()
                    showImportReport(getString(R.string.stock_scope_changed))
                    return@setOnClickListener
                }
                viewLifecycleOwner.lifecycleScope.launch {
                    val result = withContext(Dispatchers.IO) {
                        PosApi.createItem(
                            id = id,
                            name = name,
                            category = ItemCategoryPolicy.normalize(category),
                            kind = kind,
                            pricePaise = pricePaise,
                            gstRateBps = gstRateBps,
                            unit = unit,
                            primaryUnitLabel = primaryUnitLabel,
                            secondaryUnitLabel = secondaryUnitLabel,
                            secondaryUnitUqc = secondaryUnit?.uqc.orEmpty(),
                            secondaryToPrimaryMilli = secondaryFactorMilli,
                            taxCode = taxCode,
                            code = content.itemCode.text?.toString().orEmpty(),
                            barcode = content.itemBarcode.text?.toString().orEmpty(),
                            purchasePricePaise = purchasePricePaise,
                            openingStockQty = openingQty,
                            minimumStockQty = minimumQty,
                            itemLocation = content.itemLocation.text?.toString().orEmpty(),
                            discountType = content.itemDiscountType.text?.toString().orEmpty(),
                            saleDiscount = content.itemSaleDiscount.text?.toString().orEmpty(),
                            priceMode = when (content.itemTaxInclusive.text?.toString()) {
                                "Yes" -> "inclusive"
                                "No" -> "exclusive"
                                else -> ""
                            },
                        )
                    }
                    if (!isCurrentStockScope(expectedCompany, expectedSession)) {
                        pendingCreateItemPhoto = null
                        createItemPhotoStatus = null
                        dialog.dismiss()
                        return@launch
                    }
                    when (result) {
                        is PosApi.WriteResult.Ok -> {
                            val photo = pendingCreateItemPhoto
                            pendingCreateItemPhoto = null
                            createItemPhotoStatus = null
                            dialog.dismiss()
                            Sections.success(b.root, getString(R.string.item_create_success))
                            resetCatalogueFilters()
                            refreshCatalog()
                            if (photo != null) uploadCreatedItemPhoto(id, photo, expectedCompany, expectedSession)
                        }
                        is PosApi.WriteResult.NotSignedIn ->
                            content.itemStatus.text = getString(R.string.item_create_requires_admin)
                        is PosApi.WriteResult.NetworkError ->
                            content.itemStatus.text = getString(R.string.stock_refresh_failed)
                        is PosApi.WriteResult.Rejected ->
                            content.itemStatus.text = getString(R.string.item_create_failed, result.message)
                    }
                }
            }
        }
        dialog.setOnDismissListener { createItemPhotoStatus = null }
        dialog.show()
    }

    private fun showCreateUnitDialog(onCreated: () -> Unit) {
        val context = requireContext()
        val density = resources.displayMetrics.density
        val form = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * density).toInt(), (8 * density).toInt(), (20 * density).toInt(), (4 * density).toInt())
        }
        val name = TextInputEditText(context).apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS }
        val nameLayout = TextInputLayout(context).apply {
            hint = getString(R.string.item_unit_name)
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
            addView(name)
        }
        form.addView(nameLayout)
        val codes = listOf("PCS", "KGS", "GMS", "LTR", "MLT", "MTR", "BOX", "PAC", "BAG", "DOZ", "BTL", "TUB", "SET", "PRS", "NOS", "NA")
        val uqc = com.google.android.material.textfield.MaterialAutoCompleteTextView(context).apply {
            setAdapter(ArrayAdapter(context, android.R.layout.simple_list_item_1, codes))
            setText(codes.first(), false)
        }
        val uqcLayout = TextInputLayout(context).apply {
            hint = getString(R.string.item_unit_gst_code)
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
            addView(uqc)
        }
        form.addView(uqcLayout)
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.item_unit_library_add)
            .setMessage(R.string.item_unit_library_help)
            .setView(form)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.item_unit_library_save, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val cleanName = name.text?.toString()?.trim().orEmpty()
                val code = uqc.text?.toString().orEmpty()
                if (cleanName.isBlank() || cleanName.length > 40 || code !in codes) {
                    nameLayout.error = getString(R.string.item_unit_invalid)
                    return@setOnClickListener
                }
                nameLayout.error = null
                val company = PosApi.currentCompanyId
                val session = PosApi.customerLookupSessionId
                dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).isEnabled = false
                viewLifecycleOwner.lifecycleScope.launch {
                    val result = withContext(Dispatchers.IO) { PosApi.createCompanyUnit(cleanName, code) }
                    if (!isAdded || company != PosApi.currentCompanyId || session != PosApi.customerLookupSessionId) {
                        dialog.dismiss()
                        return@launch
                    }
                    when (result) {
                        PosApi.WriteResult.Ok -> { dialog.dismiss(); onCreated() }
                        PosApi.WriteResult.NotSignedIn -> {
                            nameLayout.error = getString(R.string.finance_session_required)
                            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).isEnabled = true
                        }
                        PosApi.WriteResult.NetworkError -> {
                            nameLayout.error = getString(R.string.stock_refresh_failed)
                            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).isEnabled = true
                        }
                        is PosApi.WriteResult.Rejected -> {
                            nameLayout.error = result.message
                            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).isEnabled = true
                        }
                    }
                }
            }
        }
        dialog.show()
    }

    private fun uploadCreatedItemPhoto(
        itemId: String,
        uri: Uri,
        expectedCompany: String?,
        expectedSession: String?,
    ) {
        if (!isCurrentStockScope(expectedCompany, expectedSession)) return
        val appContext = requireContext().applicationContext
        Snackbar.make(b.root, R.string.item_image_uploading, Snackbar.LENGTH_LONG).show()
        viewLifecycleOwner.lifecycleScope.launch {
            val bytes = try {
                withContext(Dispatchers.IO) {
                    ItemPhotoProcessor.downscaleJpeg(appContext.contentResolver, uri)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (!isAdded || !isCurrentStockScope(expectedCompany, expectedSession)) return@launch
            if (bytes == null) {
                Snackbar.make(b.root, R.string.item_image_upload_failed, Snackbar.LENGTH_LONG).show()
                return@launch
            }
            val result = try {
                withContext(Dispatchers.IO) { PosApi.uploadItemImage(itemId, bytes) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                PosApi.WriteResult.NetworkError
            }
            if (!isAdded || !isCurrentStockScope(expectedCompany, expectedSession)) return@launch
            when (result) {
                is PosApi.WriteResult.Ok -> {
                    val cached = ItemPhotoCachePolicy.cache {
                        withContext(Dispatchers.IO) {
                            if (!isCurrentStockScope(expectedCompany, expectedSession)) {
                                throw CancellationException("Stock company changed")
                            }
                            PosDb.get(appContext).dao().setProductImageKey(itemId, "items/$itemId")
                        }
                    }
                    if (!isAdded || !isCurrentStockScope(expectedCompany, expectedSession)) return@launch
                    if (isAdded) {
                        if (cached) {
                            Sections.success(b.root, getString(R.string.item_image_uploaded))
                            refreshCatalog(showSuccess = false)
                        } else {
                            showCreatedItemPhotoCacheRetry(itemId, appContext, expectedCompany, expectedSession)
                        }
                    }
                }
                is PosApi.WriteResult.NotSignedIn ->
                    Snackbar.make(b.root, R.string.parties_not_signed_in, Snackbar.LENGTH_LONG).show()
                is PosApi.WriteResult.NetworkError ->
                    Snackbar.make(b.root, R.string.item_image_upload_failed, Snackbar.LENGTH_LONG).show()
                is PosApi.WriteResult.Rejected ->
                    Snackbar.make(
                        b.root,
                        getString(R.string.item_image_upload_failed) + " (${result.message})",
                        Snackbar.LENGTH_LONG,
                    ).show()
            }
        }
    }

    private fun showCreatedItemPhotoCacheRetry(
        itemId: String,
        context: android.content.Context,
        expectedCompany: String?,
        expectedSession: String?,
    ) {
        Snackbar.make(b.root, R.string.item_image_cache_failed, Snackbar.LENGTH_INDEFINITE)
            .setAction(R.string.company_users_retry) {
                viewLifecycleOwner.lifecycleScope.launch {
                    val cached = ItemPhotoCachePolicy.cache {
                        withContext(Dispatchers.IO) {
                            if (!isCurrentStockScope(expectedCompany, expectedSession)) {
                                throw CancellationException("Stock company changed")
                            }
                            PosDb.get(context).dao().setProductImageKey(itemId, "items/$itemId")
                        }
                    }
                    if (!isAdded || !isCurrentStockScope(expectedCompany, expectedSession)) return@launch
                    if (cached) {
                        Sections.success(b.root, getString(R.string.item_image_uploaded))
                        refreshCatalog(showSuccess = false)
                    } else {
                        showCreatedItemPhotoCacheRetry(itemId, context, expectedCompany, expectedSession)
                    }
                }
            }
            .show()
    }

    private fun showUnifiedItemImport() {
        val context = requireContext()
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val reconcileStock = CheckBox(context).apply {
            text = getString(R.string.item_import_reconcile_option)
            isChecked = false
            setPadding(0, dp(8), 0, dp(8))
        }
        val instructions = TextView(context).apply {
            text = getString(R.string.item_import_format)
            setPadding(0, dp(8), 0, dp(8))
        }
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), dp(8))
            addView(reconcileStock)
            addView(instructions)
        }
        val scroll = ScrollView(context).apply { addView(content) }
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.item_import)
            .setView(scroll)
            .setNegativeButton(R.string.close, null)
            .setPositiveButton(R.string.choose_file) { _, _ ->
                pendingReconcileExistingStock = reconcileStock.isChecked
                launchDocumentPicker {
                    importItemsLauncher.launch(arrayOf(
                        "text/csv", "application/csv", "application/vnd.ms-excel",
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "application/octet-stream",
                    ))
                }
            }
            .setNeutralButton(R.string.import_download_template) { _, _ ->
                pendingTemplate = ImportTemplatePolicy.items()
                saveTemplateLauncher.launch("hisab-item-import-template.csv")
            }
        dialog.show()
    }

    private fun importCsv(uri: Uri, reconcileExistingStock: Boolean) {
        val expectedCompany = PosApi.currentCompanyId
        val expectedSession = PosApi.customerLookupSessionId
        if (!isCurrentStockScope(expectedCompany, expectedSession)) {
            showImportReport(getString(R.string.stock_scope_changed))
            return
        }
        b.importItems.isEnabled = false
        Snackbar.make(b.root, R.string.item_import_working, Snackbar.LENGTH_SHORT).show()
        viewLifecycleOwner.lifecycleScope.launch {
            var awaitingPreviewDecision = false
            try {
                val upload = withContext(Dispatchers.IO) {
                    ImportFileReader.read(requireContext(), uri)
                }
                if (!isCurrentStockScope(expectedCompany, expectedSession)) {
                    showImportReport(getString(R.string.stock_scope_changed))
                    return@launch
                }
                val result = withContext(Dispatchers.IO) {
                    PosApi.importItems(upload.bytes, upload.contentType, reconcileExistingStock, preview = true)
                }
                if (!isCurrentStockScope(expectedCompany, expectedSession)) {
                    showImportReport(getString(R.string.stock_scope_changed))
                    return@launch
                }
                when (result) {
                    is PosApi.ItemImportResult.Preview -> {
                        awaitingPreviewDecision = true
                        showItemImportPreview(result, upload, reconcileExistingStock, expectedCompany, expectedSession)
                    }
                    is PosApi.ItemImportResult.Ok -> showImportReport(getString(R.string.item_import_preview_failed))
                    PosApi.ItemImportResult.NotSignedIn ->
                        showImportReport(getString(R.string.item_import_requires_admin))
                    is PosApi.ItemImportResult.NetworkError ->
                        showImportReport(getString(R.string.item_import_failed, result.message))
                    is PosApi.ItemImportResult.Rejected -> showImportReport(
                        getString(R.string.item_import_failed, ImportReportPolicy.failureText(result.message, result.issues)),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showImportReport(getString(R.string.item_import_failed, e.message ?: "could not read file"))
            } finally {
                if (!awaitingPreviewDecision) b.importItems.isEnabled = true
            }
        }
    }

    private fun showItemImportPreview(
        preview: PosApi.ItemImportResult.Preview,
        upload: ImportFileReader.Upload,
        reconcileExistingStock: Boolean,
        expectedCompany: String?,
        expectedSession: String?,
    ) {
        val details = buildList {
            add(getString(R.string.item_import_preview_counts, preview.newRows, preview.updatedRows, preview.issues.size))
            preview.rowSummary.forEach { add(it) }
            if (preview.issues.isNotEmpty()) {
                add("")
                add(ImportReportPolicy.summary(preview.issues, maxShown = preview.issues.size))
            }
        }.joinToString("\n")
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.item_import_preview_title)
            .setMessage(details)
            .setNegativeButton(R.string.close, null)
            .setPositiveButton(R.string.item_import_confirm, null)
            .create()
        dialog.setCancelable(false)
        dialog.setOnShowListener {
            val button = dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE)
            button.isEnabled = preview.newRows + preview.updatedRows > 0
            button.setOnClickListener {
                dialog.dismiss()
                if (!isCurrentStockScope(expectedCompany, expectedSession)) {
                    b.importItems.isEnabled = true
                    showImportReport(getString(R.string.stock_scope_changed))
                    return@setOnClickListener
                }
                applyItemImport(upload, reconcileExistingStock, expectedCompany, expectedSession)
            }
            dialog.getButton(android.app.AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
                dialog.dismiss()
                b.importItems.isEnabled = true
            }
        }
        dialog.show()
    }

    private fun applyItemImport(
        upload: ImportFileReader.Upload,
        reconcileExistingStock: Boolean,
        expectedCompany: String?,
        expectedSession: String?,
    ) {
        if (!isCurrentStockScope(expectedCompany, expectedSession)) {
            b.importItems.isEnabled = true
            showImportReport(getString(R.string.stock_scope_changed))
            return
        }
        b.importItems.isEnabled = false
        val progress = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.item_import)
            .setMessage(R.string.item_import_working)
            .setCancelable(false)
            .create()
        progress.show()
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    PosApi.importItems(upload.bytes, upload.contentType, reconcileExistingStock)
                }
                if (!isCurrentStockScope(expectedCompany, expectedSession)) {
                    showImportReport(getString(R.string.stock_scope_changed))
                    return@launch
                }
                when (result) {
                    is PosApi.ItemImportResult.Ok -> {
                        val message = getString(
                            R.string.item_import_success,
                            result.created,
                            result.updated,
                            result.reconciled,
                            result.unchanged,
                            result.skipped,
                            result.totalRows,
                            result.errors,
                            result.valueMismatches,
                            ImportReportPolicy.summary(result.issues + result.warnings).let {
                                if (it.isBlank()) "" else "\n$it"
                            },
                        )
                        if (result.errors > 0 || result.warnings.isNotEmpty() || result.valueMismatches > 0) showImportReport(message)
                        else Snackbar.make(b.root, message, Snackbar.LENGTH_LONG).show()
                        resetCatalogueFilters()
                        refreshCatalog(showSuccess = false)
                    }
                    PosApi.ItemImportResult.NotSignedIn ->
                        showImportReport(getString(R.string.item_import_requires_admin))
                    is PosApi.ItemImportResult.NetworkError ->
                        showImportReport(getString(R.string.item_import_failed, result.message))
                    is PosApi.ItemImportResult.Rejected ->
                        showImportReport(
                            getString(
                                R.string.item_import_failed,
                                ImportReportPolicy.failureText(result.message, result.issues),
                            ),
                        )
                    is PosApi.ItemImportResult.Preview ->
                        showImportReport(getString(R.string.item_import_preview_failed))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showImportReport(
                    getString(R.string.item_import_failed, e.message ?: "could not read file"),
                )
            } finally {
                progress.dismiss()
                b.importItems.isEnabled = true
            }
        }
    }

    private fun showImportReport(message: CharSequence) {
        if (!isAdded) return
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.import_report_title)
            .setMessage(message)
            .setPositiveButton(R.string.close, null)
            .show()
    }

    private fun previewStockReconciliation(uri: Uri) {
        val expectedCompany = PosApi.currentCompanyId
        val expectedSession = PosApi.customerLookupSessionId
        if (!isCurrentStockScope(expectedCompany, expectedSession)) {
            showImportReport(getString(R.string.stock_scope_changed))
            return
        }
        b.importStock.isEnabled = false
        b.catalogueStatus.setText(R.string.stock_reconcile_previewing)
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val (upload, batchRef) = withContext(Dispatchers.IO) {
                    ImportFileReader.read(requireContext(), uri) to UUID.randomUUID().toString()
                }
                if (!isCurrentStockScope(expectedCompany, expectedSession)) {
                    showImportReport(getString(R.string.stock_scope_changed))
                    return@launch
                }
                val result = withContext(Dispatchers.IO) {
                    PosApi.reconcileStock(upload.bytes, upload.contentType, batchRef, preview = true)
                }
                if (!isCurrentStockScope(expectedCompany, expectedSession)) {
                    showImportReport(getString(R.string.stock_scope_changed))
                    return@launch
                }
                when (result) {
                    is PosApi.StockReconcileCall.Ok -> {
                        val summary = result.result.messages.joinToString("\n").ifBlank {
                            getString(R.string.stock_reconcile_no_changes)
                        }
                        val hasChanges = result.result.messages.any { it.contains(": Add ") || it.contains(": Remove ") }
                        if (!hasChanges) {
                            showImportReport(summary)
                        } else {
                            MaterialAlertDialogBuilder(requireContext())
                                .setTitle(R.string.stock_reconcile_preview_title)
                                .setMessage(summary)
                                .setNegativeButton(R.string.close, null)
                                .setPositiveButton(R.string.stock_reconcile_apply, null)
                                .create().apply {
                                    setOnShowListener {
                                        getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                                            dismiss()
                                            if (!isCurrentStockScope(expectedCompany, expectedSession)) {
                                                b.importStock.isEnabled = true
                                                showImportReport(getString(R.string.stock_scope_changed))
                                                return@setOnClickListener
                                            }
                                            applyStockReconciliation(upload, batchRef, expectedCompany, expectedSession)
                                        }
                                    }
                                }
                                .show()
                        }
                    }
                    PosApi.StockReconcileCall.NotSignedIn -> showImportReport(getString(R.string.stock_adjust_requires_admin))
                    PosApi.StockReconcileCall.NetworkError -> showImportReport(getString(R.string.stock_import_failed_network))
                    is PosApi.StockReconcileCall.Rejected -> showImportReport(getString(R.string.stock_import_failed, result.message))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showImportReport(getString(R.string.stock_import_failed, e.message ?: "could not read file"))
            } finally {
                b.importStock.isEnabled = true
            }
        }
    }

    private fun applyStockReconciliation(
        upload: ImportFileReader.Upload,
        batchRef: String,
        expectedCompany: String?,
        expectedSession: String?,
    ) {
        if (!isCurrentStockScope(expectedCompany, expectedSession)) {
            b.importStock.isEnabled = true
            showImportReport(getString(R.string.stock_scope_changed))
            return
        }
        b.importStock.isEnabled = false
        b.catalogueStatus.setText(R.string.stock_import_working)
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    PosApi.reconcileStock(upload.bytes, upload.contentType, batchRef, preview = false)
                }
                if (!isCurrentStockScope(expectedCompany, expectedSession)) {
                    showImportReport(getString(R.string.stock_scope_changed))
                    return@launch
                }
                when (result) {
                    is PosApi.StockReconcileCall.Ok -> {
                        val details = result.result.messages.joinToString("\n")
                        val summary = getString(
                            R.string.stock_reconcile_result,
                            result.result.adjusted,
                            result.result.totalRows,
                        ) + if (details.isBlank()) "" else "\n\n$details"
                        showImportReport(summary)
                        resetCatalogueFilters()
                        refreshCatalog(showSuccess = false)
                    }
                    PosApi.StockReconcileCall.NotSignedIn -> showImportReport(getString(R.string.stock_adjust_requires_admin))
                    PosApi.StockReconcileCall.NetworkError -> showImportReport(getString(R.string.stock_import_failed_network))
                    is PosApi.StockReconcileCall.Rejected -> showImportReport(getString(R.string.stock_import_failed, result.message))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showImportReport(getString(R.string.stock_import_failed, e.message ?: "could not post stock count"))
            } finally {
                b.importStock.isEnabled = true
            }
        }
    }

    private fun showAdjustPicker() {
        if (!PosApi.signedIn || !PosApi.canWriteInventory) {
            Snackbar.make(b.root, R.string.stock_adjust_requires_admin, Snackbar.LENGTH_LONG).show()
            return
        }
        val goods = catalog.filter { it.kind == "good" }
        if (goods.isEmpty()) {
            Snackbar.make(b.root, R.string.stock_adjust_no_goods, Snackbar.LENGTH_LONG).show()
            return
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.stock_adjust_pick_item)
            .setItems(goods.map { masterRecordName(it.name) }.toTypedArray()) { _, which -> showAdjust(goods[which]) }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun showCsvHelp(
        title: Int,
        body: Int,
        templateName: String? = null,
        templateCsv: String? = null,
        choose: () -> Unit,
    ) {
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(title)
            .setMessage(body)
            .setNegativeButton(R.string.close, null)
            .setPositiveButton(R.string.choose_file) { _, _ -> choose() }
        if (templateName != null && templateCsv != null) {
            dialog.setNeutralButton(R.string.import_download_template) { _, _ ->
                pendingTemplate = templateCsv
                saveTemplateLauncher.launch(templateName)
            }
        }
        dialog.show()
    }

    private fun saveTemplate(uri: Uri, csv: String) {
        runCatching { ImportTemplatePolicy.write(requireContext(), uri, csv) }
            .onSuccess {
                Sections.success(b.root, getString(R.string.import_template_saved))
            }
            .onFailure {
                Toast.makeText(requireContext(), R.string.import_template_save_failed, Toast.LENGTH_LONG).show()
            }
    }

    private fun launchDocumentPicker(launch: () -> Unit) {
        val shell = activity as? ShellActivity
        if (shell == null) launch() else shell.launchDocumentPicker(launch)
    }

    /** The stock adjustment dialog; approved primary writers post supported stock changes locally. */
    private fun showAdjust(item: ProductEntity) {
        val expectedCompany = PosApi.currentCompanyId ?: return
        val expectedSession = PosApi.customerLookupSessionId
        val attemptKey = StockAdjustmentAttemptKey(expectedCompany, expectedSession, item.id)
        val actorUserId = PosApi.currentSessionUserId
        val appContext = requireContext().applicationContext
        val approvedLocalWriter = actorUserId != null && PosApi.isAdmin &&
            OfflineDeviceKeyStore(appContext).isApprovedPrimaryWriter(expectedCompany, actorUserId)
        // Keep an uncertain legacy request on its original idempotency path. A writer handoff
        // must not silently turn a possibly-posted server request into a second local voucher.
        val localWriter = approvedLocalWriter && unresolvedStockAdjustmentAttempts[attemptKey] == null
        viewLifecycleOwner.lifecycleScope.launch {
            val pendingLocal = if (localWriter) withContext(Dispatchers.IO) {
                PosDb.get(appContext).dao().pendingLocalStockAdjustment(expectedCompany, item.id)
            } else null
            if (!isCurrentStockScope(expectedCompany, expectedSession)) return@launch
            showAdjustDialog(item, expectedCompany, expectedSession, attemptKey, localWriter, actorUserId, pendingLocal)
        }
    }

    private fun showAdjustDialog(
        item: ProductEntity,
        expectedCompany: String,
        expectedSession: String?,
        attemptKey: StockAdjustmentAttemptKey,
        localWriter: Boolean,
        actorUserId: Int?,
        pendingLocal: LocalStockAdjustmentEntity?,
    ) {
        val appContext = requireContext().applicationContext
        val content = DialogStockAdjustBinding.inflate(layoutInflater)
        content.adjustItemName.text = masterRecordName(item.name)
        val savedLocalAttempt = pendingLocal?.let { source ->
            if (source.quantityMilli !in 1..100_000_000L) null
            else StockAdjustmentRetryPolicy.Request(
                clientRef = source.clientRef,
                productId = source.productId,
                direction = if (source.direction == StockAdjustPolicy.Direction.IN.wire) StockAdjustPolicy.Direction.IN
                else StockAdjustPolicy.Direction.OUT,
                quantityMilli = source.quantityMilli,
                reason = source.reason,
                costPaise = source.inputCostPaise,
            )
        }
        var unresolvedAttempt = savedLocalAttempt ?: unresolvedStockAdjustmentAttempts[attemptKey]

        var direction = unresolvedAttempt?.direction ?: if (localWriter) {
            StockAdjustPolicy.Direction.OUT
        } else {
            StockAdjustPolicy.Direction.IN
        }
        content.adjustIn.isVisible = true
        content.adjustIn.isChecked = direction == StockAdjustPolicy.Direction.IN
        content.adjustOut.isChecked = direction == StockAdjustPolicy.Direction.OUT

        fun reasonLabel(code: String): String = getString(
            when (code) {
                "found" -> R.string.adjust_reason_found
                "recount_up" -> R.string.adjust_reason_recount_up
                "production_in" -> R.string.adjust_reason_production_in
                "recount_down" -> R.string.adjust_reason_recount_down
                "shrinkage" -> R.string.adjust_reason_shrinkage
                else -> R.string.adjust_reason_hint
            }
        )

        fun applyDirection() {
            // IN needs a cost; OUT derives it from FIFO, so hide the cost field.
            content.adjustCostLayout.isVisible = direction == StockAdjustPolicy.Direction.IN
            val codes = if (localWriter) LocalStockAdjustmentPolicy.localReasonsFor(direction)
            else StockAdjustPolicy.reasonsFor(direction)
            val labels = codes.map { reasonLabel(it) }
            content.adjustReason.setAdapter(
                ArrayAdapter(requireContext(), android.R.layout.simple_list_item_1, labels)
            )
            content.adjustReason.setText("", false)
            content.adjustReason.tag = null
        }

        content.adjustReason.setOnItemClickListener { _, _, position, _ ->
            val reasons = if (localWriter) LocalStockAdjustmentPolicy.localReasonsFor(direction)
            else StockAdjustPolicy.reasonsFor(direction)
            content.adjustReason.tag = reasons[position]
        }
        content.adjustDirection.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            direction = if (checkedId == R.id.adjust_out) StockAdjustPolicy.Direction.OUT
            else StockAdjustPolicy.Direction.IN
            applyDirection()
        }
        applyDirection()
        unresolvedAttempt?.let { attempt ->
            content.adjustQty.setText(
                java.math.BigDecimal.valueOf(attempt.quantityMilli, 3).stripTrailingZeros().toPlainString(),
            )
            content.adjustReason.setText(reasonLabel(attempt.reason), false)
            content.adjustReason.tag = attempt.reason
            attempt.costPaise?.let { costPaise ->
                content.adjustCost.setText(
                    java.math.BigDecimal.valueOf(costPaise.toLong(), 2)
                        .stripTrailingZeros().toPlainString(),
                )
            }
            content.adjustStatus.visibility = View.VISIBLE
            content.adjustStatus.setText(R.string.adjust_network_uncertain)
        }
        if (pendingLocal != null) {
            content.adjustStatus.visibility = View.VISIBLE
            content.adjustStatus.setText(R.string.adjust_retry_unchanged)
        }

        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.adjust_dialog_title)
            .setView(content.root)
            .setPositiveButton(R.string.adjust_action_post, null) // set below to keep open on error
            .setNegativeButton(R.string.close, null)
            .create()
        dialog.setOnShowListener {
            val postButton = dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE)
            postButton.setOnClickListener {
                if (!postButton.isEnabled) return@setOnClickListener
                if (!isCurrentStockScope(expectedCompany, expectedSession)) {
                    dialog.dismiss()
                    return@setOnClickListener
                }
                val quantityMilli = quantityToMilli(content.adjustQty.text?.toString()) ?: 0L
                val reason = content.adjustReason.tag as? String ?: ""
                val costPaise = if (direction == StockAdjustPolicy.Direction.IN) {
                    rupeesToPaiseLong(content.adjustCost.text?.toString())
                } else null

                val problem = if (localWriter) {
                    LocalStockAdjustmentPolicy.validateLocal(
                        scope = expectedCompany,
                        clientRef = unresolvedAttempt?.clientRef ?: "pending-check",
                        productId = item.id,
                        direction = direction,
                        quantityMilli = quantityMilli,
                        reason = reason,
                        costPaise = costPaise,
                    )
                } else StockAdjustPolicy.validateMilli(item.id, direction, quantityMilli, reason, costPaise)
                if (problem != null) {
                    content.adjustStatus.visibility = View.VISIBLE
                    content.adjustStatus.text = problem
                    return@setOnClickListener
                }
                val attempt = when (val decision = StockAdjustmentRetryPolicy.resolve(
                    pending = unresolvedAttempt,
                    productId = item.id,
                    direction = direction,
                    quantityMilli = quantityMilli,
                    reason = reason,
                    costPaise = costPaise,
                    newClientRef = UUID.randomUUID().toString(),
                )) {
                    is StockAdjustmentRetryPolicy.Decision.Ready -> decision.request
                    StockAdjustmentRetryPolicy.Decision.UnresolvedRequestChanged -> {
                        content.adjustStatus.setText(R.string.adjust_retry_unchanged)
                        return@setOnClickListener
                    }
                }
                content.adjustStatus.visibility = View.VISIBLE
                content.adjustStatus.setText(R.string.adjust_in_progress)
                postButton.isEnabled = false
                viewLifecycleOwner.lifecycleScope.launch {
                    val result = StockAdjustmentRetryPolicy.capturePosting {
                        withContext(Dispatchers.IO) {
                            if (localWriter) {
                                val scope = expectedCompany
                                val actor = actorUserId ?: throw IllegalStateException("A signed-in owner or admin is required")
                                val db = PosDb.get(appContext)
                                val repository = LocalLedgerRepository(db)
                                val saved = db.dao().localStockAdjustment(scope, attempt.clientRef)
                                val draft = saved?.let(::localStockAdjustmentDraft) ?: LocalStockAdjustmentDraft(
                                    scope = scope,
                                    clientRef = attempt.clientRef,
                                    productId = attempt.productId,
                                    quantityMilli = attempt.quantityMilli,
                                    reason = attempt.reason,
                                    date = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kolkata")).toString(),
                                    narration = "Stock adjustment ${attempt.reason} for ${masterRecordName(item.name)}",
                                    actorUserId = actor,
                                    postedAtMillis = System.currentTimeMillis(),
                                    direction = attempt.direction,
                                    inputCostPaise = attempt.costPaise,
                                )
                                repository.prepareLocalStockAdjustment(draft)
                                repository.postLocalStockAdjustment(draft)
                                PosApi.WriteResult.Ok
                            } else {
                                PosApi.addStockAdjustment(
                                    attempt.productId,
                                    attempt.direction,
                                    attempt.quantityMilli,
                                    attempt.reason,
                                    attempt.costPaise,
                                    attempt.clientRef,
                                )
                            }
                        }
                    }.getOrElse { error ->
                        if (localWriter) PosApi.WriteResult.Rejected(409, error.message ?: "Local stock adjustment could not be posted")
                        else PosApi.WriteResult.NetworkError
                    }
                    if (!isCurrentStockScope(expectedCompany, expectedSession)) {
                        dialog.dismiss()
                        return@launch
                    }
                    postButton.isEnabled = true
                    when (result) {
                        is PosApi.WriteResult.Ok -> {
                            unresolvedAttempt = null
                            unresolvedStockAdjustmentAttempts.remove(attemptKey)
                            Sections.success(b.root, getString(R.string.adjust_success))
                            dialog.dismiss()
                            resetCatalogueFilters()
                            if (localWriter) {
                                val updated = withContext(Dispatchers.IO) { PosDb.get(appContext).dao().product(item.id) }
                                if (updated != null) {
                                    catalog = catalog.map { if (it.id == updated.id) updated else it }
                                    render()
                                } else refreshCatalog()
                            } else refreshCatalog() // reflect the new quantity from the server
                        }
                        is PosApi.WriteResult.NotSignedIn ->
                            content.adjustStatus.setText(R.string.adjust_not_signed_in)
                        is PosApi.WriteResult.NetworkError -> {
                            unresolvedAttempt = attempt
                            unresolvedStockAdjustmentAttempts[attemptKey] = attempt
                            content.adjustStatus.setText(R.string.adjust_network_uncertain)
                        }
                        is PosApi.WriteResult.Rejected -> {
                            if (localWriter) unresolvedAttempt = attempt
                            content.adjustStatus.text = getString(R.string.adjust_failed, result.message)
                        }
                    }
                }
            }
        }
        dialog.show()
    }

    private fun localStockAdjustmentDraft(source: LocalStockAdjustmentEntity) = LocalStockAdjustmentDraft(
        scope = source.scope,
        clientRef = source.clientRef,
        productId = source.productId,
        quantityMilli = source.quantityMilli,
        reason = source.reason,
        date = source.date,
        narration = source.narration,
        actorUserId = source.actorUserId,
        postedAtMillis = source.createdAtMillis,
        direction = if (source.direction == StockAdjustPolicy.Direction.IN.wire) StockAdjustPolicy.Direction.IN
        else StockAdjustPolicy.Direction.OUT,
        inputCostPaise = source.inputCostPaise,
    )

    /** Convert rupees to exact integer paise without rounding or a 32-bit truncation. */
    private fun rupeesToPaiseLong(text: String?): Long? {
        val value = text?.trim()?.takeIf(String::isNotEmpty)?.toBigDecimalOrNull() ?: return null
        if (value.signum() < 0) return null
        return runCatching {
            value.movePointRight(2).setScale(0, java.math.RoundingMode.UNNECESSARY).longValueExact()
                .takeIf { it <= 9_007_199_254_740_991L }
        }.getOrNull()
    }

    /** Convert a stock quantity to milli-units without float math or silent rounding. */
    private fun quantityToMilli(text: String?): Long? {
        val value = text?.trim()?.takeIf(String::isNotEmpty)?.toBigDecimalOrNull() ?: return null
        if (value.signum() <= 0) return null
        return runCatching {
            value.movePointRight(3).setScale(0, java.math.RoundingMode.UNNECESSARY).longValueExact()
                .takeIf { it in 1..100_000_000L }
        }.getOrNull()
    }

    /** Parse a rupee amount string into integer paise; null if blank/invalid. */
    private fun rupeesToPaise(text: String?): Int? {
        val t = text?.trim().orEmpty()
        if (t.isEmpty()) return null
        val value = t.toBigDecimalOrNull() ?: return null
        if (value.signum() < 0) return null
        return value.movePointRight(2).setScale(0, java.math.RoundingMode.HALF_UP).toInt()
    }
}
