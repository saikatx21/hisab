package com.example.pos.ui.shell

import android.os.Bundle
import android.net.Uri
import android.content.Context
import android.view.View
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.ArrayAdapter
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.activity.result.contract.ActivityResultContracts
import android.widget.Toast
import com.example.pos.R
import com.example.pos.data.ProductEntity
import com.example.pos.data.PosDb
import com.example.pos.databinding.FragmentPageBinding
import com.example.pos.databinding.DialogItemCreateBinding
import com.example.pos.net.PosApi
import com.example.pos.sync.OfflineDeviceKeyStore
import com.example.pos.party.CustomerLookupPolicy
import com.example.pos.item.ItemDetailsPolicy
import com.example.pos.item.ItemPhotoCachePolicy
import com.example.pos.item.ItemCategoryPolicy
import com.example.pos.item.ItemActivityReportPolicy
import com.example.pos.item.ItemPartyReportPolicy
import com.example.pos.stock.ItemStockReportPolicy
import com.example.pos.stock.StockQuantityPolicy
import com.example.pos.ui.displayName
import com.example.pos.ui.masterRecordName
import com.example.pos.ui.titleCaseOnBlur
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.math.BigDecimal
import java.math.RoundingMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.example.pos.ui.shell.BookReportKind
import com.example.pos.ui.shell.BookReportPresentation
import com.example.pos.ui.shell.ReportRenderer
import org.json.JSONObject

/** Item detail and master-data controls backed by the tenant-scoped catalogue. */
class ItemDetailsFragment : BindingFragment<FragmentPageBinding>(FragmentPageBinding::inflate) {
    private data class EditableItemSnapshot(
        val itemId: String,
        val companyId: String,
        val sessionId: String,
        val payload: JSONObject,
    )

    private var imageItemId: String? = null
    private var imageItemCompanyId: String? = null
    private var imageItemSessionId: String? = null
    private var editableItemSnapshot: EditableItemSnapshot? = null
    private var liveDetailsLoadGeneration = 0L
    private var stockMovementsLoadGeneration = 0L
    private var detailRefreshGeneration = 0L
    private val selectedDetailLocations = mutableMapOf<String, String?>()
    private val imagePicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val id = imageItemId
        if (uri != null && !id.isNullOrBlank() && isAdded) {
            uploadItemPhoto(id, uri, imageItemCompanyId, imageItemSessionId)
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        var refreshLiveDetails: (() -> Unit)? = null
        configurePullToRefresh(b.root) {
            refreshLiveDetails?.invoke() ?: finishPullToRefresh()
        }
        val args = requireArguments()
        val name = args.getString(ARG_NAME).orEmpty()
        val category = ItemCategoryPolicy.normalize(args.getString(ARG_CATEGORY))
        val kind = args.getString(ARG_KIND).orEmpty()
        val unit = args.getString(ARG_UNIT).orEmpty()
        val stockMilli = (args.get(ARG_STOCK) as? Number)?.toLong()
        val isActive = args.getBoolean(ARG_IS_ACTIVE, true)

        b.header.headerTitle.setText(R.string.item_details_title)
        b.header.headerSubtitle.text = masterRecordName(name)

        val summary = Sections.section(b.pageBody, getString(R.string.item_details_summary))
        Sections.row(
            summary,
            if (kind == "service") R.drawable.ic_nav_sell else R.drawable.ic_nav_stock,
            masterRecordName(name),
            ItemDetailsPolicy.kindLabel(kind),
            getString(
                R.string.item_price,
                ItemDetailsPolicy.rupees(args.getInt(ARG_PRICE).toLong()),
            ),
        )

        val inventory = Sections.section(b.pageBody, getString(R.string.item_details_inventory))
        val stockRow = Sections.row(
            inventory,
            R.drawable.ic_nav_stock,
            getString(R.string.item_details_stock_label),
            ItemDetailsPolicy.stockSummary(kind, stockMilli, unit),
        )
        val purchasePriceRow = Sections.row(
            inventory, null, getString(R.string.item_details_purchase_price), getString(R.string.loading_title),
        )
        purchasePriceRow.root.isVisible = PosApi.cachedShopForCurrentScope()?.displayPurchasePrice != false
        val recentPricesRow = Sections.row(
            inventory,
            null,
            "Last five sale prices",
            "Tap to view recent invoice prices",
            onClick = { showRecentItemSalePrices(args.getString(ARG_ID).orEmpty()) },
        )
        recentPricesRow.root.isVisible = PosApi.cachedShopForCurrentScope()?.showLastFiveSalePrices == true
        val stockValueRow = Sections.row(
            inventory, null, getString(R.string.item_details_stock_value), getString(R.string.loading_title),
        )
        val reorderRow = Sections.row(
            inventory, null, getString(R.string.item_details_reorder_level), getString(R.string.loading_title),
        )
        var selectedLocationText: TextView? = null
        val locationRow = Sections.row(
            inventory,
            null,
            getString(R.string.stock_location_filter_title),
            getString(R.string.stock_location_all_godowns),
            onClick = if (kind == "service") null else ({
                selectedLocationText?.let { filterText ->
                    showItemLocationPicker(
                        args.getString(ARG_ID).orEmpty(),
                        unit,
                        stockRow.rowSubtitle,
                        stockValueRow.rowSubtitle,
                        filterText,
                    )
                }
            }),
        )
        selectedLocationText = locationRow.rowSubtitle
        val defaultLocationRow = Sections.row(
            inventory, null, getString(R.string.item_details_default_location), getString(R.string.loading_title),
        )
        Sections.row(
            inventory,
            R.drawable.ic_nav_books,
            getString(R.string.item_details_price_basis),
            priceBasis(args.getString(ARG_PRICE_MODE)),
        )
        Sections.row(inventory, null, getString(R.string.item_category), displayName(category.replace('_', ' ')))
        Sections.row(
            inventory,
            R.drawable.ic_nav_books,
            getString(R.string.item_details_gst),
            ItemDetailsPolicy.gstRateLabel(args.getInt(ARG_GST_BPS)),
        )

        val identifiers = Sections.section(b.pageBody, getString(R.string.item_details_identifiers))
        Sections.row(identifiers, null, getString(R.string.item_detail_id, args.getString(ARG_ID).orEmpty()))
        args.getString(ARG_CODE)?.takeIf { it.isNotBlank() }?.let {
            Sections.row(identifiers, null, getString(R.string.item_details_code, it))
        }
        args.getString(ARG_BARCODE)?.takeIf { it.isNotBlank() }?.let {
            Sections.row(identifiers, null, getString(R.string.item_detail_barcode, it))
        }
        args.getString(ARG_TAX_CODE)?.takeIf { it.isNotBlank() }?.let {
            Sections.row(identifiers, null, getString(R.string.item_detail_tax_code, it))
        }
        Sections.row(
            identifiers,
            R.drawable.ic_cloud,
            getString(R.string.item_details_cache_note),
            getString(R.string.item_details_live_source_note),
        )

        val stockMovements = if (kind != "service" && PosApi.configured && PosApi.signedIn && PosApi.isAdmin) {
            Sections.section(b.pageBody, getString(R.string.item_details_stock_transactions_all_godowns))
        } else {
            null
        }
        val localAdjustmentHistory = if (kind != "service" && PosApi.signedIn && PosApi.isAdmin &&
            !PosApi.currentCompanyId.isNullOrBlank()
        ) {
            Sections.section(b.pageBody, getString(R.string.local_stock_adjustment_history_title))
        } else null

        refreshLiveDetails = {
            val refreshGeneration = ++detailRefreshGeneration
            var pendingLoads = if (stockMovements == null) 1 else 2
            val onLoadFinished = {
                pendingLoads -= 1
                if (pendingLoads == 0 && refreshGeneration == detailRefreshGeneration) {
                    finishPullToRefresh()
                }
            }
            loadLiveInventoryDetails(
                args.getString(ARG_ID).orEmpty(),
                kind,
                unit,
                stockRow.rowSubtitle,
                purchasePriceRow.rowSubtitle,
                stockValueRow.rowSubtitle,
                reorderRow.rowSubtitle,
                defaultLocationRow.rowSubtitle,
                onLoadFinished,
            )
            stockMovements?.let {
                loadItemStockMovements(args.getString(ARG_ID).orEmpty(), it, onLoadFinished)
            }
            localAdjustmentHistory?.let {
                loadLocalStockAdjustmentHistory(args.getString(ARG_ID).orEmpty(), it)
            }
        }
        refreshLiveDetails?.invoke()

        if (PosApi.signedIn && PosApi.isAdmin) {
            val reports = Sections.section(b.pageBody, getString(R.string.item_details_reports))
            Sections.row(
                reports,
                R.drawable.ic_nav_books,
                getString(R.string.item_details_activity_report),
                getString(R.string.item_details_activity_report_hint),
            ) {
                showItemActivityReport(args.getString(ARG_ID).orEmpty())
            }
            Sections.row(
                reports,
                R.drawable.ic_nav_books,
                getString(R.string.report_item_party_activity),
                getString(R.string.report_item_party_activity_hint),
            ) {
                val id = java.net.URLEncoder.encode(args.getString(ARG_ID).orEmpty(), "UTF-8").replace("+", "%20")
                showFilteredItemReport(
                    args.getString(ARG_ID).orEmpty(),
                    R.string.report_item_party_activity,
                    BookReportKind.ITEM_PARTY_ACTIVITY,
                    "/reports/item-party-activity?product_id=$id",
                    ItemPartyReportPolicy::forItem,
                )
            }
            Sections.row(
                reports,
                R.drawable.ic_nav_stock,
                getString(R.string.item_details_stock_report),
                getString(R.string.item_details_stock_report_hint),
            ) {
                showItemStockReport(args.getString(ARG_ID).orEmpty())
            }
        }

        if (PosApi.configured && PosApi.signedIn && PosApi.canWriteInventory) {
            val manage = Sections.section(b.pageBody, getString(R.string.item_manage_section))
            Sections.row(
                manage,
                R.drawable.ic_nav_stock,
                getString(R.string.item_image_upload),
                getString(R.string.item_image_upload_hint),
            ) {
                imageItemId = args.getString(ARG_ID).orEmpty()
                imageItemCompanyId = PosApi.currentCompanyId
                imageItemSessionId = PosApi.currentSessionScopeId
                imagePicker.launch("image/*")
            }
            Sections.row(manage, R.drawable.ic_nav_stock, getString(R.string.item_edit_action), masterRecordName(name)) {
                showEdit(args)
            }
            val actionTitle = getString(if (isActive) R.string.item_delete_action else R.string.item_activate_action)
            val actionHint = getString(if (isActive) R.string.item_delete_confirm_message else R.string.item_active_confirm_message)
            Sections.row(manage, R.drawable.ic_nav_stock, actionTitle, actionHint) {
                confirmActiveChange(args.getString(ARG_ID).orEmpty(), isActive)
            }
        }
    }

    private fun loadLocalStockAdjustmentHistory(itemId: String, section: LinearLayout) {
        val scope = PosApi.currentCompanyId?.takeIf(String::isNotBlank) ?: return
        val requestSession = PosApi.currentSessionScopeId
        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val (rows, pending) = withContext(Dispatchers.IO) {
                val dao = PosDb.get(appContext).dao()
                dao.localStockAdjustments(scope, itemId, limit = 25) to dao.pendingLocalStockAdjustment(scope, itemId)
            }
            if (!isAdded || scope != PosApi.currentCompanyId || requestSession != PosApi.currentSessionScopeId) return@launch
            section.removeAllViews()
            if (rows.isEmpty() && pending == null) {
                Sections.row(section, null, getString(R.string.local_stock_adjustment_history_empty))
                return@launch
            }
            pending?.let {
                Sections.row(
                    section,
                    R.drawable.ic_nav_stock,
                    getString(R.string.local_stock_adjustment_pending_title),
                    getString(
                        R.string.local_stock_adjustment_pending_detail,
                        getString(if (it.direction == "in") R.string.adjust_direction_in else R.string.adjust_direction_out),
                        displayStockAdjustmentQty(it.quantityMilli),
                        it.reason,
                        displayPaise(it.inputCostPaise ?: it.fifoCostPaise ?: 0L),
                    ),
                )
            }
            rows.forEach { row ->
                Sections.row(
                    section,
                    R.drawable.ic_nav_stock,
                    row.date,
                    getString(
                        R.string.local_stock_adjustment_history_row,
                        getString(if (row.direction == "in") R.string.adjust_direction_in else R.string.adjust_direction_out),
                        displayStockAdjustmentQty(row.quantityMilli),
                        row.reason,
                        displayPaise(row.inputCostPaise ?: row.fifoCostPaise ?: 0L),
                    ),
                )
            }
        }
    }

    private fun displayStockAdjustmentQty(quantityMilli: Long): String =
        BigDecimal.valueOf(quantityMilli, 3).stripTrailingZeros().toPlainString()

    private fun displayPaise(paise: Long): String = "₹" + BigDecimal.valueOf(paise, 2).toPlainString()

    private fun loadLiveInventoryDetails(
        itemId: String,
        kind: String,
        unit: String,
        stockValue: TextView,
        purchasePrice: TextView,
        carryingValue: TextView,
        reorderLevel: TextView,
        location: TextView,
        onFinished: (() -> Unit)? = null,
    ) {
        val request = ++liveDetailsLoadGeneration
        val requestCompanyId = PosApi.currentCompanyId
        val requestSessionId = PosApi.currentSessionScopeId
        if (!PosApi.configured || !PosApi.signedIn) {
            listOf(stockValue, purchasePrice, carryingValue, reorderLevel, location)
                .forEach { it.setText(R.string.item_details_live_unavailable) }
            onFinished?.invoke() ?: finishPullToRefresh()
            return
        }
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val saved = SuspendFallbackPolicy.capture {
                    withContext(Dispatchers.IO) { PosApi.fetchItemDetails(itemId) }
                }.getOrNull()
                if (!isAdded) return@launch
                if (request != liveDetailsLoadGeneration) return@launch
                val isCurrentScope = CustomerLookupPolicy.isCurrentScope(
                    requestCompanyId, requestSessionId,
                    PosApi.currentCompanyId, PosApi.currentSessionScopeId,
                )
                if (!isCurrentScope) {
                    listOf(stockValue, purchasePrice, carryingValue, reorderLevel, location)
                        .forEach { it.setText(R.string.item_details_live_unavailable) }
                    return@launch
                }
                if (saved == null) {
                    listOf(stockValue, purchasePrice, carryingValue, reorderLevel, location)
                        .forEach { it.setText(R.string.item_details_live_unavailable) }
                    com.google.android.material.snackbar.Snackbar.make(
                        b.pageBody,
                        R.string.item_details_live_unavailable,
                        com.google.android.material.snackbar.Snackbar.LENGTH_INDEFINITE,
                    ).setAction(R.string.company_users_retry) {
                        loadLiveInventoryDetails(
                            itemId, kind, unit, stockValue, purchasePrice, carryingValue, reorderLevel, location,
                            onFinished,
                        )
                    }.show()
                    return@launch
                }
                if (requestCompanyId != null && requestSessionId != null) {
                    editableItemSnapshot = EditableItemSnapshot(itemId, requestCompanyId, requestSessionId, saved)
                }
                stockValue.text = ItemDetailsPolicy.liveStockSummary(kind, saved.optString("stock", "0"), displayName(unit))
                purchasePrice.text = if (saved.isNull("purchase_price_paise")) {
                    getString(R.string.item_details_not_set)
                } else {
                    getString(R.string.item_price, ItemDetailsPolicy.rupees(saved.optLong("purchase_price_paise")))
                }
                carryingValue.text = if (kind == "service" || saved.isNull("stock_value_paise")) {
                    getString(R.string.item_details_not_applicable)
                } else {
                    getString(R.string.item_price, ItemDetailsPolicy.rupees(saved.optLong("stock_value_paise")))
                }
                reorderLevel.text = if (saved.isNull("minimum_stock_qty")) {
                    getString(R.string.item_details_not_set)
                } else {
                    "${saved.optLong("minimum_stock_qty")} ${displayName(unit)}"
                }
                location.text = saved.optString("item_location")
                    .takeUnless { saved.isNull("item_location") || it.isBlank() }
                    ?.let(::displayName)
                    ?: getString(R.string.item_details_not_set)
            } finally {
                if (request == liveDetailsLoadGeneration) {
                    onFinished?.invoke() ?: finishPullToRefresh()
                }
            }
        }
    }

    private fun loadItemStockMovements(
        itemId: String,
        container: LinearLayout,
        onFinished: (() -> Unit)? = null,
    ) {
        val request = ++stockMovementsLoadGeneration
        val companyId = PosApi.currentCompanyId
        val sessionId = PosApi.currentSessionScopeId
        container.removeAllViews()
        Sections.loading(
            container,
            getString(R.string.loading_title),
            getString(R.string.item_details_stock_report_hint),
        )
        viewLifecycleOwner.lifecycleScope.launch {
            val report = try {
                withContext(Dispatchers.IO) {
                    try {
                        val period = ReportPeriod.thisMonth()
                        readFilteredItemReport(
                            itemId,
                            BookReportKind.STOCK_DETAIL,
                            "/reports/stock?from=${period.from}&to=${period.to}",
                            ItemStockReportPolicy::forItem,
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                }
            } finally {
                if (request == stockMovementsLoadGeneration) {
                    onFinished?.invoke() ?: finishPullToRefresh()
                }
            }
            if (!isAdded || request != stockMovementsLoadGeneration) return@launch
            val isCurrentScope = CustomerLookupPolicy.isCurrentScope(
                companyId, sessionId, PosApi.currentCompanyId, PosApi.currentSessionScopeId,
            )
            if (!isCurrentScope || !PosApi.isAdmin) {
                container.removeAllViews()
                Sections.empty(
                    container,
                    R.drawable.ic_lock,
                    getString(R.string.signin_required_title),
                    getString(R.string.parties_requires_admin),
                )
            } else if (report == null) {
                container.removeAllViews()
                Sections.row(
                    container,
                    R.drawable.ic_cloud,
                    getString(R.string.report_load_failed),
                    getString(R.string.company_users_retry),
                ) { loadItemStockMovements(itemId, container) }
            } else if (report.isEmpty) {
                container.removeAllViews()
                Sections.empty(
                    container,
                    R.drawable.ic_nav_stock,
                    getString(R.string.report_empty),
                    getString(R.string.item_details_stock_transactions_empty),
                )
            } else {
                container.removeAllViews()
                container.addView(ReportRenderer.buildView(requireContext(), report))
            }
        }
    }

    private fun showItemLocationPicker(
        itemId: String,
        unit: String,
        stockText: TextView,
        valueText: TextView,
        locationText: TextView,
    ) {
        if (!PosApi.signedIn || !PosApi.configured) {
            com.google.android.material.snackbar.Snackbar.make(
                b.pageBody,
                R.string.stock_location_unavailable,
                com.google.android.material.snackbar.Snackbar.LENGTH_LONG,
            ).show()
            return
        }
        val requestCompanyId = PosApi.currentCompanyId
        val requestSessionId = PosApi.customerLookupSessionId
        val locationRequestIsCurrent = {
            PosApi.signedIn && PosApi.isAdmin && ItemDetailsPolicy.isCurrentLocationRequest(
                requestCompanyId,
                requestSessionId,
                PosApi.currentCompanyId,
                PosApi.customerLookupSessionId,
            )
        }
        viewLifecycleOwner.lifecycleScope.launch {
            val pendingCount = withContext(Dispatchers.IO) {
                SuspendFallbackPolicy.capture {
                    PosDb.get(requireContext()).dao().pendingCount()
                }.getOrNull()
            }
            if (!isAdded || !locationRequestIsCurrent()) return@launch
            when (ItemDetailsPolicy.locationChangeState(pendingCount)) {
                ItemDetailsPolicy.LocationChangeState.UNAVAILABLE -> {
                    showLocationPendingCountRetry(itemId, unit, stockText, valueText, locationText)
                    return@launch
                }
                ItemDetailsPolicy.LocationChangeState.PENDING_SALES -> {
                    com.google.android.material.snackbar.Snackbar.make(
                        b.pageBody,
                        R.string.stock_location_pending_sales,
                        com.google.android.material.snackbar.Snackbar.LENGTH_LONG,
                    ).show()
                    return@launch
                }
                ItemDetailsPolicy.LocationChangeState.CLEAR -> Unit
            }
            val snapshot = withContext(Dispatchers.IO) { PosApi.fetchItemLocationStockSnapshot() }
            if (!isAdded || !locationRequestIsCurrent()) return@launch
            val pendingCountAfterFetch = withContext(Dispatchers.IO) {
                SuspendFallbackPolicy.capture {
                    PosDb.get(requireContext()).dao().pendingCount()
                }.getOrNull()
            }
            if (!isAdded || !locationRequestIsCurrent()) return@launch
            when (ItemDetailsPolicy.locationChangeState(pendingCountAfterFetch)) {
                ItemDetailsPolicy.LocationChangeState.UNAVAILABLE -> {
                    showLocationPendingCountRetry(itemId, unit, stockText, valueText, locationText)
                    return@launch
                }
                ItemDetailsPolicy.LocationChangeState.PENDING_SALES -> {
                    com.google.android.material.snackbar.Snackbar.make(
                        b.pageBody,
                        R.string.stock_location_pending_sales,
                        com.google.android.material.snackbar.Snackbar.LENGTH_LONG,
                    ).show()
                    return@launch
                }
                ItemDetailsPolicy.LocationChangeState.CLEAR -> Unit
            }
            if (snapshot == null) {
                com.google.android.material.snackbar.Snackbar.make(
                    b.pageBody,
                    R.string.stock_location_unavailable,
                    com.google.android.material.snackbar.Snackbar.LENGTH_LONG,
                ).setAction(R.string.item_details_retry) {
                    showItemLocationPicker(itemId, unit, stockText, valueText, locationText)
                }.show()
                return@launch
            }
            val labels = buildList {
                add(getString(R.string.stock_location_all_godowns))
                snapshot.locations.forEach { location ->
                    val name = displayName(location.name)
                    add(if (location.active) name else getString(R.string.stock_location_inactive, name))
                }
            }.toTypedArray()
            val selectedIndex = selectedDetailLocations[itemId]?.let { selectedId ->
                snapshot.locations.indexOfFirst { it.id == selectedId }.takeIf { it >= 0 }?.plus(1)
            } ?: 0
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.stock_location_choose)
                .setSingleChoiceItems(labels, selectedIndex) { dialog, which ->
                    dialog.dismiss()
                    if (!locationRequestIsCurrent()) return@setSingleChoiceItems
                    viewLifecycleOwner.lifecycleScope.launch selectedLocation@{
                        if (which == 0) {
                            val detail = withContext(Dispatchers.IO) { PosApi.fetchItemDetails(itemId) }
                            if (!isAdded) return@selectedLocation
                            if (!locationRequestIsCurrent()) return@selectedLocation
                            if (detail == null) {
                                com.google.android.material.snackbar.Snackbar.make(
                                    b.pageBody,
                                    R.string.item_details_live_unavailable,
                                    com.google.android.material.snackbar.Snackbar.LENGTH_LONG,
                                ).setAction(R.string.item_details_retry) {
                                    showItemLocationPicker(itemId, unit, stockText, valueText, locationText)
                                }.show()
                                return@selectedLocation
                            }
                            selectedDetailLocations[itemId] = null
                            stockText.text = ItemDetailsPolicy.liveStockSummary(
                                "good", detail.optString("stock", "0"), displayName(unit),
                            )
                            valueText.text = if (detail.isNull("stock_value_paise")) {
                                getString(R.string.item_details_live_unavailable)
                            } else getString(
                                R.string.item_price,
                                ItemDetailsPolicy.rupees(detail.optLong("stock_value_paise")),
                            )
                            locationText.setText(R.string.stock_location_all_godowns)
                            return@selectedLocation
                        }
                        val location = snapshot.locations.getOrNull(which - 1) ?: return@selectedLocation
                        selectedDetailLocations[itemId] = location.id
                        val stock = snapshot.items.firstOrNull {
                            it.itemId == itemId && it.locationId == location.id
                        }
                        stockText.text = "${StockQuantityPolicy.decimalText(stock?.quantityMilli ?: 0L)} ${displayName(unit)}"
                        valueText.text = getString(
                            R.string.item_price,
                            ItemDetailsPolicy.rupees(stock?.valuePaise ?: 0L),
                        )
                        locationText.text = displayName(location.name)
                    }
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }
    }

    private fun showLocationPendingCountRetry(
        itemId: String,
        unit: String,
        stockText: TextView,
        valueText: TextView,
        locationText: TextView,
    ) {
        com.google.android.material.snackbar.Snackbar.make(
            b.pageBody,
            R.string.stock_location_unavailable,
            com.google.android.material.snackbar.Snackbar.LENGTH_INDEFINITE,
        ).setAction(R.string.item_details_retry) {
            showItemLocationPicker(itemId, unit, stockText, valueText, locationText)
        }.show()
    }

    private fun uploadItemPhoto(
        itemId: String,
        uri: Uri,
        requestCompanyId: String?,
        requestSessionId: String?,
    ) {
        if (!PosApi.signedIn || requestCompanyId.isNullOrBlank() || requestSessionId.isNullOrBlank()) {
            Toast.makeText(requireContext(), R.string.parties_not_signed_in, Toast.LENGTH_LONG).show()
            return
        }
        val requestIsCurrent = {
            PosApi.signedIn && ItemDetailsPolicy.isCurrentScopedRequest(
                requestCompanyId,
                requestSessionId,
                PosApi.currentCompanyId,
                PosApi.currentSessionScopeId,
            )
        }
        val appContext = requireContext().applicationContext
        val resolver = appContext.contentResolver
        Toast.makeText(requireContext(), R.string.item_image_uploading, Toast.LENGTH_SHORT).show()
        viewLifecycleOwner.lifecycleScope.launch {
            if (!isAdded) return@launch
            if (!requestIsCurrent()) {
                showItemPhotoScopeChanged()
                return@launch
            }
            val bytes = withContext(Dispatchers.IO) { ItemPhotoProcessor.downscaleJpeg(resolver, uri) }
            if (!isAdded) return@launch
            if (!requestIsCurrent()) {
                showItemPhotoScopeChanged()
                return@launch
            }
            if (bytes == null) {
                Toast.makeText(requireContext(), R.string.item_image_upload_failed, Toast.LENGTH_LONG).show()
                return@launch
            }
            val result = withContext(Dispatchers.IO) {
                if (requestIsCurrent()) PosApi.uploadItemImage(itemId, bytes)
                else PosApi.WriteResult.NotSignedIn
            }
            if (!isAdded) return@launch
            if (!requestIsCurrent()) {
                showItemPhotoScopeChanged()
                return@launch
            }
            when (result) {
                is PosApi.WriteResult.Ok -> {
                    val cached = ItemPhotoCachePolicy.cache {
                        cacheUploadedItemPhoto(itemId, appContext, requestIsCurrent)
                    }
                    if (!isAdded || !requestIsCurrent()) return@launch
                    if (cached) {
                        Sections.success(b.root, getString(R.string.item_image_uploaded))
                    } else {
                        showItemPhotoCacheRetry(itemId, appContext, requestIsCurrent)
                    }
                }
                is PosApi.WriteResult.NotSignedIn -> Toast.makeText(requireContext(), R.string.parties_not_signed_in, Toast.LENGTH_LONG).show()
                is PosApi.WriteResult.NetworkError -> Toast.makeText(requireContext(), R.string.item_image_upload_failed, Toast.LENGTH_LONG).show()
                is PosApi.WriteResult.Rejected -> Toast.makeText(
                    requireContext(),
                    getString(R.string.item_image_upload_failed) + " (${result.message})",
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    private fun showItemPhotoScopeChanged() {
        com.google.android.material.snackbar.Snackbar.make(
            b.pageBody,
            R.string.stock_scope_changed,
            com.google.android.material.snackbar.Snackbar.LENGTH_LONG,
        ).show()
    }

    private suspend fun cacheUploadedItemPhoto(
        itemId: String,
        context: Context,
        requestIsCurrent: () -> Boolean,
    ) = withContext(Dispatchers.IO) {
        if (!requestIsCurrent()) return@withContext
        PosDb.get(context).dao().setProductImageKey(itemId, "items/$itemId")
    }

    private fun showItemPhotoCacheRetry(
        itemId: String,
        context: Context,
        requestIsCurrent: () -> Boolean,
    ) {
        com.google.android.material.snackbar.Snackbar.make(
            b.pageBody,
            R.string.item_image_cache_failed,
            com.google.android.material.snackbar.Snackbar.LENGTH_INDEFINITE,
        ).setAction(R.string.company_users_retry) {
            viewLifecycleOwner.lifecycleScope.launch {
                val cached = ItemPhotoCachePolicy.cache {
                    cacheUploadedItemPhoto(itemId, context, requestIsCurrent)
                }
                if (!isAdded || !requestIsCurrent()) return@launch
                if (cached) Sections.success(b.root, getString(R.string.item_image_uploaded))
                else showItemPhotoCacheRetry(itemId, context, requestIsCurrent)
            }
        }.show()
    }

    /** Bound decode memory and encoded size before the existing R2 upload accepts the photo. */
    private fun showItemActivityReport(itemId: String) {
        showFilteredItemReport(
            itemId,
            R.string.item_details_activity_report,
            BookReportKind.ITEM_ACTIVITY,
            "/reports/item-activity",
            ItemActivityReportPolicy::forItem,
        )
    }

    private fun showItemStockReport(itemId: String) {
        showFilteredItemReport(
            itemId,
            R.string.item_details_stock_report,
            BookReportKind.STOCK_DETAIL,
            "/reports/stock",
            ItemStockReportPolicy::forItem,
        )
    }

    private fun showFilteredItemReport(
        itemId: String,
        title: Int,
        kind: BookReportKind,
        path: String,
        selectItem: (Map<String, Any?>, String) -> Map<String, Any?>?,
    ) {
        if (itemId.isBlank()) return
        reportForDialog = null
        val body = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        val scroll = ScrollView(requireContext()).apply {
            configureThinVerticalScrollbar(this)
            addView(body)
        }
        val refresh = SwipeRefreshLayout(requireContext()).apply {
            addView(scroll)
            setColorSchemeColors(com.google.android.material.color.MaterialColors.getColor(
                this,
                com.google.android.material.R.attr.colorPrimary,
            ))
        }
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(title)
            .setView(refresh)
            .setPositiveButton(R.string.report_share_csv, null)
            .setNeutralButton(R.string.report_share_pdf, null)
            .setNegativeButton(R.string.close, null)
            .create()
        dialog.show()
        dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            reportForDialog?.let { ReportRenderer.shareCsv(requireContext(), it) }
        }
        dialog.getButton(android.app.AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            reportForDialog?.let { ReportRenderer.sharePdf(requireContext(), it) }
        }
        var generation = 0L
        lateinit var loadReport: () -> Unit
        loadReport = {
            val request = ++generation
            reportForDialog = null
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).isEnabled = false
            dialog.getButton(android.app.AlertDialog.BUTTON_NEUTRAL).isEnabled = false
            body.gravity = Gravity.CENTER
            body.removeAllViews()
            body.addView(TextView(requireContext()).apply {
                text = getString(R.string.loading_title)
                setPadding(32, 40, 32, 40)
            })
            refresh.isRefreshing = true
            viewLifecycleOwner.lifecycleScope.launch {
                try {
                    val report = withContext(Dispatchers.IO) {
                        SuspendFallbackPolicy.capture {
                            readFilteredItemReport(itemId, kind, path, selectItem)
                        }.getOrNull()
                    }
                    if (!isAdded || !dialog.isShowing || request != generation) return@launch
                    reportForDialog = report
                    body.removeAllViews()
                    if (report == null) {
                        body.gravity = Gravity.CENTER
                        body.addView(TextView(requireContext()).apply {
                            text = getString(R.string.report_load_failed)
                            setPadding(32, 40, 32, 16)
                        })
                        body.addView(android.widget.Button(requireContext()).apply {
                            setText(R.string.company_users_retry)
                            setOnClickListener { loadReport.invoke() }
                        })
                    } else if (report.isEmpty) {
                        body.gravity = Gravity.CENTER
                        body.addView(TextView(requireContext()).apply {
                            text = getString(R.string.report_empty)
                            setPadding(32, 40, 32, 40)
                        })
                    } else {
                        body.gravity = Gravity.NO_GRAVITY
                        body.addView(ReportRenderer.buildView(requireContext(), report))
                    }
                    dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).isEnabled = report != null
                    dialog.getButton(android.app.AlertDialog.BUTTON_NEUTRAL).isEnabled = report != null
                } finally {
                    if (request == generation) refresh.isRefreshing = false
                }
            }
        }
        refresh.setOnRefreshListener { loadReport.invoke() }
        loadReport.invoke()
    }

    private fun readFilteredItemReport(
        itemId: String,
        kind: BookReportKind,
        path: String,
        selectItem: (Map<String, Any?>, String) -> Map<String, Any?>?,
    ): BookReportPresentation? {
        val raw = PosApi.fetchReport(path) ?: return null
        val source = parseReportJson(JSONObject(raw)) as? Map<String, Any?> ?: return null
        var selected = selectItem(source, itemId) ?: return null
        if (kind == BookReportKind.STOCK_DETAIL) {
            val encodedId = java.net.URLEncoder.encode(itemId, Charsets.UTF_8.name())
            val rawAdjustments = PosApi.fetchReport("/stock-adjustments?product_id=$encodedId") ?: return null
            val adjustments = parseReportJson(org.json.JSONArray(rawAdjustments)) as? List<*> ?: return null
            selected = ItemStockReportPolicy.withStockOutAdjustments(selected, itemId, adjustments) ?: return null
        }
        return BookReportPresentation.fromResponse(kind, selected)
    }

    private var reportForDialog: BookReportPresentation? = null

    private fun parseReportJson(value: Any?): Any? = when (value) {
        is JSONObject -> value.keys().asSequence().associateWith { key -> parseReportJson(value.opt(key)) }
        is org.json.JSONArray -> (0 until value.length()).map { index -> parseReportJson(value.opt(index)) }
        JSONObject.NULL -> null
        else -> value
    }

    private fun showEdit(args: Bundle) {
        val id = args.getString(ARG_ID).orEmpty()
        val companyId = PosApi.currentCompanyId ?: return
        val sessionId = PosApi.currentSessionScopeId ?: return
        val cached = editableItemSnapshot?.takeIf {
            it.itemId == id && it.companyId == companyId && it.sessionId == sessionId
        }
        if (cached != null) {
            renderEdit(args, cached.payload)
            return
        }
        viewLifecycleOwner.lifecycleScope.launch {
            val saved = withContext(Dispatchers.IO) { PosApi.fetchItemDetails(id) }
            if (!isAdded) return@launch
            if (!CustomerLookupPolicy.isCurrentScope(
                    companyId, sessionId, PosApi.currentCompanyId, PosApi.currentSessionScopeId,
                )
            ) return@launch
            if (saved == null) {
                android.widget.Toast.makeText(requireContext(), R.string.parties_network_error, android.widget.Toast.LENGTH_LONG).show()
                return@launch
            }
            editableItemSnapshot = EditableItemSnapshot(id, companyId, sessionId, saved)
            renderEdit(args, saved)
        }
    }

    private fun renderEdit(args: Bundle, saved: JSONObject) {
        val companyId = PosApi.currentCompanyId ?: return
        val sessionId = PosApi.currentSessionScopeId ?: return
        val content = DialogItemCreateBinding.inflate(layoutInflater)
        val id = args.getString(ARG_ID).orEmpty()
        val kind = args.getString(ARG_KIND).orEmpty()
        content.itemId.setText(id)
        content.itemId.isEnabled = false
        content.itemKind.setText(displayName(kind), false)
        content.itemKind.isEnabled = false
        content.itemName.setText(masterRecordName(args.getString(ARG_NAME).orEmpty()))
        content.itemCategory.setText(displayName(ItemCategoryPolicy.normalize(args.getString(ARG_CATEGORY))))
        content.itemPrice.setText(BigDecimal.valueOf(args.getInt(ARG_PRICE).toLong(), 2).toPlainString())
        content.itemTaxCode.setText(args.getString(ARG_TAX_CODE).orEmpty())
        content.itemCode.setText(args.getString(ARG_CODE).orEmpty())
        content.itemBarcode.setText(saved.optString("barcode", args.getString(ARG_BARCODE).orEmpty()).takeUnless { saved.isNull("barcode") }.orEmpty())
        content.itemPurchasePrice.setText(saved.optInt("purchase_price_paise", 0).takeIf { !saved.isNull("purchase_price_paise") }?.let { BigDecimal.valueOf(it.toLong(), 2).toPlainString() }.orEmpty())
        content.itemMinimumStockQty.setText(saved.optLong("minimum_stock_qty").takeIf { !saved.isNull("minimum_stock_qty") }?.toString().orEmpty())
        content.itemLocation.setText(
            displayName(saved.optString("item_location").takeUnless { saved.isNull("item_location") }.orEmpty()),
        )
        content.itemLocation.titleCaseOnBlur()
        content.itemDiscountType.setText(saved.optString("discount_type").takeUnless { saved.isNull("discount_type") }.orEmpty())
        content.itemSaleDiscount.setText(saved.optString("sale_discount").takeUnless { saved.isNull("sale_discount") }.orEmpty())
        val inclusiveYes = getString(R.string.item_tax_inclusive_yes)
        val inclusiveNo = getString(R.string.item_tax_inclusive_no)
        val taxInclusiveOptions = listOf("", inclusiveNo, inclusiveYes)
        content.itemTaxInclusive.setAdapter(ArrayAdapter(requireContext(), android.R.layout.simple_list_item_1, taxInclusiveOptions))
        content.itemTaxInclusive.setText(when (saved.optString("price_mode", "")) {
            "inclusive" -> inclusiveYes
            "exclusive" -> inclusiveNo
            else -> ""
        }, false)

        val rates = listOf(0 to "0%", 25 to "0.25%", 300 to "3%", 500 to "5%", 1200 to "12%", 1800 to "18%", 2800 to "28%")
        content.itemGstRate.setAdapter(ArrayAdapter(requireContext(), android.R.layout.simple_dropdown_item_1line, rates.map { it.second }))
        content.itemGstRate.setText(rates.firstOrNull { it.first == args.getInt(ARG_GST_BPS) }?.second ?: "0%", false)
        val units = listOf("PCS", "KGS", "GMS", "LTR", "MLT", "MTR", "BOX", "PAC", "BAG", "DOZ", "BTL", "TUB", "SET", "PRS", "NOS", "NA")
        content.itemUnit.setAdapter(ArrayAdapter(requireContext(), android.R.layout.simple_dropdown_item_1line, units))
        content.itemUnit.setText(args.getString(ARG_UNIT).orEmpty(), false)

        // Stock quantities remain in the ledger-backed stock adjustment/import flows.
        listOf(content.itemOpeningStockQty).forEach(::hideField)
        content.itemStatus.visibility = View.GONE

        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.item_edit_title)
            .setView(content.root)
            .setPositiveButton(R.string.item_save_action, null)
            .setNegativeButton(R.string.close, null)
            .create()
        fun editScopeIsCurrent(): Boolean = dialog.isShowing &&
            CustomerLookupPolicy.isCurrentScope(
                companyId, sessionId, PosApi.currentCompanyId, PosApi.currentSessionScopeId,
            )
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (!editScopeIsCurrent()) {
                    dialog.dismiss()
                    return@setOnClickListener
                }
                val name = masterRecordName(content.itemName.text?.toString().orEmpty()).trim()
                val category = content.itemCategory.text?.toString().orEmpty()
                val pricePaise = parsePricePaise(content.itemPrice.text?.toString())
                val rate = rates.firstOrNull { it.second == content.itemGstRate.text?.toString() }?.first
                val selectedUnit = content.itemUnit.text?.toString().orEmpty()
                val purchaseText = content.itemPurchasePrice.text?.toString()?.trim().orEmpty()
                val purchasePricePaise = purchaseText.takeIf { it.isNotEmpty() }?.let(::parsePricePaise)
                val minimumQtyText = content.itemMinimumStockQty.text?.toString()?.trim().orEmpty()
                val minimumQty = minimumQtyText.takeIf { it.isNotEmpty() }?.toLongOrNull()
                if (!ItemCategoryPolicy.isValid(category)) {
                    content.itemStatus.visibility = View.VISIBLE
                    content.itemStatus.setText(R.string.item_category_invalid)
                    return@setOnClickListener
                }
                if (name.isBlank() || pricePaise == null || rate == null || selectedUnit !in units ||
                    (purchaseText.isNotEmpty() && purchasePricePaise == null) ||
                    (minimumQtyText.isNotEmpty() && (minimumQty == null || minimumQty !in 0L..2_000_000_000L))) {
                    content.itemStatus.visibility = View.VISIBLE
                    content.itemStatus.setText(R.string.item_edit_invalid)
                    return@setOnClickListener
                }
                val fields = JSONObject()
                    .put("name", name)
                    .put("price", pricePaise)
                    .put("gst_rate_bps", rate)
                    .put("unit", selectedUnit)
                    .put("category", ItemCategoryPolicy.normalize(category))
                purchasePricePaise?.let { fields.put("purchase_price_paise", it) }
                minimumQty?.let { fields.put("minimum_stock_qty", it) }
                fields.put("item_location", displayName(content.itemLocation.text?.toString().orEmpty()))
                fields.put("discount_type", content.itemDiscountType.text?.toString().orEmpty().trim())
                fields.put("sale_discount", content.itemSaleDiscount.text?.toString().orEmpty().trim())
                when (content.itemTaxInclusive.text?.toString().orEmpty()) {
                    inclusiveYes -> fields.put("price_mode", "inclusive")
                    inclusiveNo -> fields.put("price_mode", "exclusive")
                }
                val taxCode = content.itemTaxCode.text?.toString().orEmpty().trim()
                if (taxCode.isNotBlank()) fields.put("tax_code", taxCode)
                val code = content.itemCode.text?.toString().orEmpty().trim()
                if (code.isNotBlank()) fields.put("code", code)
                val barcode = content.itemBarcode.text?.toString().orEmpty().trim()
                if (barcode.isNotBlank()) fields.put("barcode", barcode)

                content.itemStatus.visibility = View.VISIBLE
                content.itemStatus.setText(R.string.item_edit_saving)
                viewLifecycleOwner.lifecycleScope.launch {
                    val result = withContext(Dispatchers.IO) { PosApi.updateItem(id, fields) }
                    if (!isAdded || !editScopeIsCurrent()) {
                        dialog.dismiss()
                        return@launch
                    }
                    when (result) {
                        is PosApi.WriteResult.Ok -> {
                            dialog.dismiss()
                            Sections.success(requireActivity().findViewById(android.R.id.content), getString(R.string.item_edit_saved))
                            requireActivity().onBackPressedDispatcher.onBackPressed()
                        }
                        is PosApi.WriteResult.NotSignedIn -> content.itemStatus.setText(R.string.parties_not_signed_in)
                        is PosApi.WriteResult.NetworkError -> content.itemStatus.setText(R.string.parties_network_error)
                        is PosApi.WriteResult.Rejected -> content.itemStatus.text = getString(R.string.item_edit_failed, result.message)
                    }
                }
            }
        }
        dialog.show()
    }

    private fun confirmActiveChange(id: String, isActive: Boolean) {
        val activate = !isActive
        val companyId = PosApi.currentCompanyId ?: return
        val sessionId = PosApi.currentSessionScopeId ?: return
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(if (activate) R.string.item_active_confirm_title else R.string.item_delete_confirm_title)
            .setMessage(if (activate) R.string.item_active_confirm_message else R.string.item_delete_confirm_message)
            .setPositiveButton(if (activate) R.string.item_activate_action else R.string.item_delete_action) { _, _ ->
                if (!isAdded || !CustomerLookupPolicy.isCurrentScope(
                        companyId, sessionId, PosApi.currentCompanyId, PosApi.currentSessionScopeId,
                    )
                ) return@setPositiveButton
                viewLifecycleOwner.lifecycleScope.launch {
                    val result = withContext(Dispatchers.IO) { PosApi.setItemActive(id, activate) }
                    if (!isAdded || !CustomerLookupPolicy.isCurrentScope(
                            companyId, sessionId, PosApi.currentCompanyId, PosApi.currentSessionScopeId,
                        )
                    ) return@launch
                    when (result) {
                        is PosApi.WriteResult.Ok -> {
                            Sections.success(requireActivity().findViewById(android.R.id.content), getString(R.string.item_active_updated))
                            requireActivity().onBackPressedDispatcher.onBackPressed()
                        }
                        is PosApi.WriteResult.NotSignedIn -> android.widget.Toast.makeText(requireContext(), R.string.parties_not_signed_in, android.widget.Toast.LENGTH_LONG).show()
                        is PosApi.WriteResult.NetworkError -> android.widget.Toast.makeText(requireContext(), R.string.parties_network_error, android.widget.Toast.LENGTH_LONG).show()
                        is PosApi.WriteResult.Rejected -> android.widget.Toast.makeText(requireContext(), getString(R.string.item_active_failed, result.message), android.widget.Toast.LENGTH_LONG).show()
                    }
                }
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun hideField(field: View) {
        ((field.parent as? View)?.parent as? View)?.visibility = View.GONE
    }

    private fun showRecentItemSalePrices(itemId: String) {
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle("Last five sale prices")
            .setMessage("Loading recent sales…")
            .setPositiveButton(R.string.close, null)
            .create()
        dialog.show()
        viewLifecycleOwner.lifecycleScope.launch {
            val rows = withContext(Dispatchers.IO) { PosApi.fetchRecentItemSalePrices(itemId) }
            if (!isAdded || !dialog.isShowing) return@launch
            dialog.setMessage(when {
                rows == null -> "Could not load recent sale prices. Check the connection and retry."
                rows.isEmpty() -> "No recorded sales for this item yet."
                else -> rows.joinToString("\n") { row ->
                    val amount = BigDecimal.valueOf(row.pricePaise, 2).toPlainString()
                    val date = row.soldAt.replace('T', ' ').take(16)
                    "${row.invoiceNo ?: date} · ₹$amount · Qty ${row.quantity}"
                }
            })
        }
    }

    private fun parsePricePaise(text: String?): Int? {
        val amount = text?.trim()?.toBigDecimalOrNull() ?: return null
        if (amount.signum() < 0) return null
        return runCatching {
            val paise = amount.setScale(2, RoundingMode.UNNECESSARY).movePointRight(2).longValueExact()
            paise.takeIf { it <= 100_000_000L }?.toInt()
        }.getOrNull()
    }

    private fun priceBasis(mode: String?): String = when (mode) {
        "inclusive" -> getString(R.string.item_price_inclusive)
        "exclusive" -> getString(R.string.item_price_exclusive)
        else -> getString(R.string.item_price_shop_default)
    }

    companion object {
        private const val ARG_ID = "item_id"
        private const val ARG_NAME = "item_name"
        private const val ARG_CATEGORY = "item_category"
        private const val ARG_KIND = "item_kind"
        private const val ARG_PRICE = "item_price"
        private const val ARG_STOCK = "item_stock"
        private const val ARG_UNIT = "item_unit"
        private const val ARG_GST_BPS = "item_gst_bps"
        private const val ARG_PRICE_MODE = "item_price_mode"
        private const val ARG_CODE = "item_code"
        private const val ARG_BARCODE = "item_barcode"
        private const val ARG_TAX_CODE = "item_tax_code"
        private const val ARG_IS_ACTIVE = "item_is_active"

        fun newInstance(item: ProductEntity, isActive: Boolean = true) = ItemDetailsFragment().apply {
            arguments = Bundle().apply {
                putString(ARG_ID, item.id)
                putString(ARG_NAME, item.name)
                putString(ARG_CATEGORY, item.category)
                putString(ARG_KIND, item.kind)
                putInt(ARG_PRICE, item.pricePaise)
                item.stockMilli?.let { putLong(ARG_STOCK, it) }
                putString(ARG_UNIT, item.unit)
                putInt(ARG_GST_BPS, item.gstRateBps)
                putString(ARG_PRICE_MODE, item.priceMode)
                putString(ARG_CODE, item.code)
                putString(ARG_BARCODE, item.barcode)
                putString(ARG_TAX_CODE, item.taxCode)
                putBoolean(ARG_IS_ACTIVE, isActive)
            }
        }
    }
}
