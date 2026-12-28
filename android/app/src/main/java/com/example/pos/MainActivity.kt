package com.example.pos

import android.annotation.SuppressLint
import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.widget.Button
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.zxing.integration.android.IntentIntegrator
import com.google.zxing.integration.android.IntentResult
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import androidx.room.withTransaction
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.pos.data.CustomerEntity
import com.example.pos.data.LocalShopSnapshotEntity
import com.example.pos.data.LocalShopSnapshotPolicy
import com.example.pos.data.PosDb
import com.example.pos.data.ProductEntity
import com.example.pos.data.SaleEntity
import com.example.pos.data.CachedPartyEntity
import com.example.pos.ledger.LocalInvoiceNumberPolicy
import com.example.pos.ledger.VoucherReferenceDisplayPolicy
import com.example.pos.ledger.LocalPartyTaxStatePolicy
import com.example.pos.ledger.LocalSaleCalculationPolicy
import com.example.pos.ledger.ProductGstRatePolicy
import com.example.pos.ledger.LocalSalePostingDraft
import com.example.pos.ledger.LocalSalePostingLine
import com.example.pos.ledger.LocalSalePostingRepository
import com.example.pos.ledger.LocalSaleSnapshotPolicy
import com.example.pos.ledger.LocalSalePostResult
import com.example.pos.ledger.LocalSaleBillRenderer
import com.example.pos.ledger.LocalSaleBillSnapshotPolicy
import com.example.pos.ledger.LocalInvoiceHistoryPolicy
import com.example.pos.geofence.PartyGeofenceManager
import com.example.pos.geofence.PartyGeofencePolicy
import com.example.pos.geofence.PartyGeofenceStore
import com.example.pos.databinding.ActivityMainBinding
import com.example.pos.net.PosApi
import com.example.pos.party.CustomerCachePolicy
import com.example.pos.party.CustomerLookupPolicy
import com.example.pos.payment.ChequePayloadCipher
import com.example.pos.payment.PaymentAllocation
import com.example.pos.payment.UpiQrDisplayPolicy
import com.example.pos.payment.CreditSalePolicy
import com.example.pos.payment.SINGLE_PAYMENT_MODES
import com.example.pos.payment.SplitPaymentEvaluation
import com.example.pos.payment.evaluateSplitPaymentAmounts
import com.example.pos.payment.paymentDraftSnapshot
import com.example.pos.payment.restorePaymentDraft
import com.example.pos.ui.IndianNumberPolicy
import com.example.pos.ui.entryQuantityForAdd
import com.example.pos.payment.validSplitPayments
import com.example.pos.security.InactivityLockController
import com.example.pos.sync.CatalogLoadFailurePolicy
import com.example.pos.sync.QueueRecoveryAction
import com.example.pos.sync.QueueSaveFailurePolicy
import com.example.pos.sync.SyncQueueLoadPolicy
import com.example.pos.sync.SyncWorker
import com.example.pos.sync.LocalSaleVerificationWorker
import com.example.pos.sync.OfflineDeviceKeyStore
import com.example.pos.sync.catalogRefreshFailure
import com.example.pos.sync.failedSalesAction
import com.example.pos.stock.StockQuantityPolicy
import com.example.pos.stock.ItemUnitConversionPolicy
import com.example.pos.ui.CountDisplayPolicy
import com.example.pos.ui.SaleDiscountPolicy
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.chip.Chip
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import com.example.pos.ui.BillPrinter
import com.example.pos.ui.CartAdapter
import com.example.pos.ui.CartLine
import com.example.pos.ui.ProductAdapter
import com.example.pos.ui.shell.Sections
import com.example.pos.ui.shell.SuspendFallbackPolicy
import com.example.pos.ui.UpiPaymentPosterView
import com.example.pos.ui.ThemeManager
import com.example.pos.ui.availableOf
import com.example.pos.ui.findItem
import com.example.pos.ui.displayName
import com.example.pos.ui.masterRecordName
import com.example.pos.ui.formatMoney
import com.example.pos.ui.parseEntry
import com.example.pos.ui.subtotalPaise
import com.example.pos.ui.taxPaise
import com.example.pos.ui.totalPaise
import com.example.pos.ui.remainingDiscountCapacityPaise
import com.example.pos.ui.lineTax
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.time.Instant
import java.time.ZoneId

/**
 * Offline-first POS till with fast entry.
 *
 * ENTRY: one field owns the keyboard. A barcode scanner is a keyboard that types
 * fast and sends Enter, so it needs no library, no camera permission and no
 * device SDK — it just types into this field. Codes, barcodes and names are told
 * apart by what was typed, not by a mode the user has to remember. Tiles remain
 * for the many items with no code, which on a touchscreen is the faster path
 * anyway.
 *
 * CHARGE: a bootstrapped company posts sales to the local ledger first. Older
 * companies still use the legacy outbox until their local bootstrap is ready.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var b: ActivityMainBinding
    private lateinit var themeManager: ThemeManager
    private lateinit var inactivityLock: InactivityLockController
    private val unlockLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (::inactivityLock.isInitialized) {
            inactivityLock.onUnlockResult(result.resultCode)
            if (result.resultCode == RESULT_OK) {
                lifecycleScope.launch(Dispatchers.IO) {
                    PosApi.refreshSessionAfterDeviceUnlock()
                }
            }
        }
    }
    // Barcode scanning (F10). IntentIntegrator owns the camera permission
    // request and the whole scan UI; we only read the decoded text back.
    private val scanLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val scan = IntentIntegrator.parseActivityResult(result.resultCode, result.data)
        scan?.contents?.let { b.entry.setText(it); submitEntry() }
    }
    private val dao by lazy { PosDb.get(this).dao() }
    private var selectedCategory = ALL_CATEGORIES
    private var nextAddQuantity = 1
    private var isReviewingSale = false

    /** Cart state, keyed by product id, in insertion order. */
    private val cart = linkedMapOf<String, CartLine>()
    /** Identity of the login/company that created the current checkout draft. */
    private var cartCompanyId: String? = null
    private var cartSessionScopeId: String? = null

    private var catalog: List<ProductEntity> = emptyList()
    private var catalogLoading = false
    /** True only after this session has fetched the catalogue from the server. */
    private var serverCatalogLoaded = false
    private var localBootstrapReady = false
    private var pendingUpiClientRef: String? = null
    private var pendingUpiFingerprint: String? = null
    private val products = ProductAdapter(
        onTap = { product ->
            addToCart(product, nextAddQuantity)
            nextAddQuantity = 1
            renderQuantityShortcut()
        },
        onSwipeRight = ::chooseProductQuantity,
    )
    private val cartView = CartAdapter(::changeQty, ::editDisplayCount, ::editLineDiscount)

    /**
     * Shop-wide pricing default, fetched from the server and overridden per item.
     *
     * "inclusive" only until the first successful /shop call. At an
     * exclusive-pricing shop the wrong value understates every on-screen total by
     * the tax, so this is refreshed with the catalog rather than assumed.
     */
    private var priceMode = "inclusive"
    private var roundOff = true
    private var sellerStateCode: String? = null

    /**
     * Whether this shop charges GST. A composition or unregistered dealer shows
     * no tax on the till, matching what the server records and prints. "regular"
     * only until the first /shop fetch.
     */
    private var registration = "regular"
    private var cashSaleDefault = true
    private var invoicePreviewEnabled = false
    private var shareTransactionAs = "html"
    private var customerPoDetailsEnabled = false
    private var additionalDetailsEnabled = false
    private var transportationDetailsEnabled = false
    private var ewayBillNumberEnabled = false
    private var paymentTermsEnabled = false
    private var countLabel = CountDisplayPolicy.DEFAULT_LABEL
    private var transactionDiscountEnabled = false
    private var showProfitWhileSelling = false
    private var profitPreviewGeneration = 0L
    private var invoiceDiscountPaise = 0
    private var pendingSaleDocumentDetails: JSONObject? = null

    /** The last sale, so the bill can be printed or reprinted. */
    private var lastRef: String? = null
    private var lastInvoiceNo: String? = null

    private val payModes = SINGLE_PAYMENT_MODES + "split"
    private val formats = listOf("58mm", "80mm", "a4")
    private var splitPayments: List<PaymentAllocation> = emptyList()
    private var pendingChequeDetails: JSONObject? = null
    private var selectedCustomerId: Int? = null
    private var selectedCustomerName: String? = null
    private var selectedCustomerSessionId: String? = null
    private var customerLookupLoading = false
    private var selectedSalePartyId: Int? = null
    private var selectedSalePartyName: String? = null
    private var pendingNearbyPartyIds: Set<Int> = emptySet()
    private var pendingGeoPermissionFlow = false

    override fun onCreate(savedInstanceState: Bundle?) {
        val openSalesQueueOnLaunch = intent.getBooleanExtra(EXTRA_OPEN_SALES_QUEUE, false)
        val openPartyPickerOnLaunch = intent.getBooleanExtra(EXTRA_START_WITH_PARTY_PICKER, false)
        val notificationPartyIds = intent.getIntArrayExtra(EXTRA_NEARBY_PARTY_IDS)?.toSet().orEmpty()
        val launchPartyId = intent.getIntExtra(EXTRA_SELECTED_PARTY_ID, 0).takeIf { it > 0 }
        val launchPartyName = intent.getStringExtra(EXTRA_SELECTED_PARTY_NAME).orEmpty()
        val launchCreditSale = intent.getBooleanExtra(EXTRA_START_CREDIT_SALE, false)
        intent.removeExtra(EXTRA_OPEN_SALES_QUEUE)
        intent.removeExtra(EXTRA_START_WITH_PARTY_PICKER)
        intent.removeExtra(EXTRA_NEARBY_PARTY_IDS)
        intent.removeExtra(EXTRA_SELECTED_PARTY_ID)
        intent.removeExtra(EXTRA_SELECTED_PARTY_NAME)
        intent.removeExtra(EXTRA_START_CREDIT_SALE)
        pendingNearbyPartyIds = notificationPartyIds
        themeManager = ThemeManager(this)
        themeManager.apply(this)
        super.onCreate(savedInstanceState)
        PosApi.restoreSession(this)
        // The till renders financial information. Prevent OS screenshots and
        // screen-recording captures without affecting bill sharing intents.
        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE,
        )
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)
        b.previewBack.contentDescription = getString(R.string.pos_back_to_item_selection)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (isReviewingSale) showItemSelection() else finish()
            }
        })
        b.syncStatus.setOnClickListener { showSyncQueue() }
        b.clearSale.setOnClickListener { confirmClearSale() }
        b.previewBack.setOnClickListener { showItemSelection() }
        b.reviewSale.setOnClickListener { if (cart.isNotEmpty()) showSalePreview() }
        b.quantityShortcut.setOnClickListener { chooseAddQuantity() }
        b.partySelector.setOnClickListener { showPartySelection(pendingNearbyPartyIds) }
        inactivityLock = InactivityLockController(this)
        inactivityLock.setUnlockAction { inactivityLock.requestUnlock(unlockLauncher) }
        inactivityLock.install()
        val restoredPaymentMode = restoreState(savedInstanceState)
        if (savedInstanceState == null && launchPartyId != null) {
            selectedSalePartyId = launchPartyId
            selectedSalePartyName = launchPartyName
            if (launchCreditSale) {
                selectedCustomerId = launchPartyId
                selectedCustomerName = launchPartyName
                selectedCustomerSessionId = PosApi.customerLookupSessionId
            }
        }
        selectedCategory = savedInstanceState?.getString(KEY_CATEGORY) ?: ALL_CATEGORIES

        // Give catalog tiles enough width for a quick glance and a large tap
        // target on phones. Tablets can use a denser grid without changing the
        // phone-first selling flow.
        val productColumns = if (resources.configuration.screenWidthDp >= 600) 4 else 2
        b.products.layoutManager = GridLayoutManager(this, productColumns)
        b.products.adapter = products
        b.catalogRefresh.setColorSchemeColors(ContextCompat.getColor(this, R.color.color_brand_teal))
        b.catalogRefresh.setOnRefreshListener { loadCatalog() }
        b.cart.layoutManager = LinearLayoutManager(this)
        b.cart.adapter = cartView

        // The explicit payment draft owns this selection, not view hierarchy state.
        b.paymode.isSaveEnabled = false
        b.paymode.isSaveFromParentEnabled = false
        b.paymode.adapter = spinner(payModes.map(::displayName))
        val initialPaymentMode = if (savedInstanceState == null && launchCreditSale) "credit" else restoredPaymentMode
        b.paymode.setSelection(payModes.indexOf(initialPaymentMode).coerceAtLeast(0), false)
        b.format.adapter = spinner(listOf("58mm roll", "80mm roll", "A4 invoice"))
        b.paymode.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: android.view.View?, position: Int, id: Long) {
                val mode = payModes.getOrNull(position) ?: "cash"
                if (mode != "upi" && mode != "split") {
                    pendingUpiClientRef = null
                    pendingUpiFingerprint = null
                }
                if (mode != "split") splitPayments = emptyList()
                if (!CreditSalePolicy.requiresCustomer(mode)) {
                    clearCreditCustomer()
                }
                updatePaymentControls()
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = updatePaymentControls()
        }
        b.splitPayment.setOnClickListener { configureSplitPayment() }
        b.customerSelector.setOnClickListener { chooseCreditCustomer() }
        b.invoiceDiscount.setOnClickListener { editInvoiceDiscount() }
        b.profitPreview.setOnClickListener { loadSaleProfitPreview() }

        b.charge.setOnClickListener { charge() }
        b.print.setOnClickListener { bill(share = false) }
        b.share.setOnClickListener { bill(share = true) }
        b.history.setOnClickListener { showLocalInvoiceHistory() }
        b.print.isEnabled = lastRef != null
        b.share.isEnabled = lastRef != null
        wireEntry()
        nextAddQuantity = savedInstanceState?.getInt(KEY_ADD_QUANTITY, 1)?.coerceAtLeast(1) ?: 1
        renderQuantityShortcut()
        renderCart()
        if (savedInstanceState?.getBoolean(KEY_REVIEWING_SALE) == true && cart.isNotEmpty()) {
            showSalePreview()
        } else {
            showItemSelection()
            if (openPartyPickerOnLaunch || notificationPartyIds.isNotEmpty()) updatePartySelector()
        }
        PartyGeofenceManager.prepareCurrentSession(this)
        loadCatalog()
        SyncWorker.schedule(this)   // legacy sale queue; local sales use the IST verifier below
        LocalSaleVerificationWorker.schedule(this)
        if (openSalesQueueOnLaunch) b.root.post { showSyncQueue() }
    }

    private fun spinner(values: List<String>) = ArrayAdapter(
        this, android.R.layout.simple_spinner_dropdown_item, values
    )

    // -----------------------------------------------------------------------
    // Entry
    // -----------------------------------------------------------------------

    private fun wireEntry() {
        // A scanner ends its burst with Enter, which arrives as IME_ACTION_DONE.
        b.entry.setOnEditorActionListener { _, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_DONE ||
                event?.keyCode == android.view.KeyEvent.KEYCODE_ENTER
            ) {
                submitEntry()
                true
            } else false
        }
        b.entryLayout.setEndIconOnClickListener { launchScan() }

        // Filter the tiles as the counter types, so a partial name narrows the
        // grid instead of requiring an exact match.
        b.entry.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable?) {
                b.entryLayout.error = null
                clearSaleFeedback()
                showFiltered()
            }
            override fun beforeTextChanged(s: CharSequence?, a: Int, c: Int, d: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })

        b.entry.requestFocus()
    }

    private fun submitEntry() {
        val entry = parseEntry(b.entry.text?.toString() ?: "")
        if (entry.term.isBlank()) return

        val item = findItem(catalog, entry.term)
        if (item == null) {
            val message = getString(R.string.pos_no_item_found, entry.term)
            b.entryLayout.error = message
            showSaleFeedback(message, isError = true)
            return
        }

        addToCart(item, entryQuantityForAdd(entry, nextAddQuantity))
        nextAddQuantity = 1
        renderQuantityShortcut()
        b.entry.setText("")
    }

    private fun launchScan() {
        val intent = IntentIntegrator(this).createScanIntent()
        scanLauncher.launch(intent)
    }

    private fun chooseAddQuantity() {
        val quantities = intArrayOf(1, 2, 3, 5, 10)
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.pos_quantity_for_next_item)
            .setItems((quantities.map { "$it×" } + "Custom…").toTypedArray()) { _, index ->
                if (index < quantities.size) {
                    nextAddQuantity = quantities[index]
                    renderQuantityShortcut()
                } else {
                    val input = EditText(this).apply {
            hint = getString(R.string.pos_quantity_whole_units_hint)
                        inputType = InputType.TYPE_CLASS_NUMBER
                        setSingleLine(true)
                    }
                    val dialog = MaterialAlertDialogBuilder(this)
                        .setTitle(R.string.pos_quantity_for_next_item)
                        .setView(input)
                        .setNegativeButton(R.string.close, null)
                        .setPositiveButton(R.string.action_apply, null)
                        .create()
                    dialog.setOnShowListener {
                        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                            val quantity = input.text?.toString()?.toIntOrNull()
                            if (quantity == null || quantity < 1) {
                                input.error = "Enter a whole quantity above zero"
                            } else {
                                nextAddQuantity = quantity
                                renderQuantityShortcut()
                                dialog.dismiss()
                            }
                        }
                    }
                    dialog.show()
                    input.requestFocus()
                }
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    /** Swipe right on a searched item to enter a one-off quantity; a normal tap stays 1×. */
    private fun chooseProductQuantity(product: ProductEntity) {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setSingleLine(true)
            hint = getString(R.string.pos_quantity_hint)
            setText("1")
            selectAll()
        }
        val swipeBackHint = TextView(this).apply {
            text = getString(R.string.pos_quantity_swipe_hint)
            setTextColor(getColor(R.color.color_text_secondary))
            textSize = 14f
            isFocusable = true
            contentDescription = getString(R.string.pos_quantity_swipe_hint)
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 8, 24, 0)
            addView(swipeBackHint)
            addView(input)
        }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(masterRecordName(product.name))
            .setView(content)
            .setPositiveButton(R.string.pos_add_quantity, null)
            .setNegativeButton(R.string.pos_back_to_items, null)
            .create()
        var startX = 0f
        @Suppress("ClickableViewAccessibility")
        swipeBackHint.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> { startX = event.x; true }
                android.view.MotionEvent.ACTION_UP -> {
                    if (startX - event.x > android.view.ViewConfiguration.get(this).scaledTouchSlop * 2) {
                        dialog.dismiss()
                    }
                    true
                }
                else -> true
            }
        }
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val qty = input.text?.toString()?.toIntOrNull()
                if (qty == null || qty <= 0 || qty > 1_000_000) {
                    input.error = getString(R.string.pos_quantity_invalid)
                    return@setOnClickListener
                }
                addToCart(product, qty)
                dialog.dismiss()
            }
        }
        dialog.show()
        input.requestFocus()
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
    }

    private fun renderQuantityShortcut() {
        b.quantityShortcut.setText(getString(R.string.pos_quantity_shortcut, nextAddQuantity))
        b.quantityShortcut.contentDescription = getString(R.string.pos_quantity_shortcut, nextAddQuantity)
    }

    private fun showItemSelection() {
        isReviewingSale = false
        b.previewBack.isVisible = false
        b.posTitle.text = selectedSalePartyName ?: getString(R.string.app_name)
        b.entryCard.isVisible = true
        b.partySelector.isVisible = true
        b.quantityShortcut.isVisible = true
        b.saleHeading.isVisible = false
        b.cartCard.isVisible = false
        b.addItemHeading.isVisible = true
        b.categoryScroll.isVisible = true
        b.productsCard.isVisible = true
        b.reviewSale.isVisible = true
        b.paymentCard.isVisible = false
        b.entry.requestFocus()
        updatePartySelector()
    }

    private fun updatePartySelector() {
        if (!::b.isInitialized) return
        b.partySelector.text = when {
            !selectedSalePartyName.isNullOrBlank() -> getString(R.string.pos_party_context_selected, selectedSalePartyName)
            pendingNearbyPartyIds.isNotEmpty() -> getString(R.string.pos_party_context_nearby)
            else -> getString(R.string.pos_party_context_select)
        }
        b.partySelector.contentDescription = if (cart.isEmpty()) {
            b.partySelector.text
        } else {
            getString(R.string.pos_party_context_locked)
        }
    }

    /** Party choice is the first step after Start Sale; suggestions remain advisory. */
    private fun showPartySelection(preferredIds: Set<Int> = emptySet()) {
        if (isFinishing || cart.isNotEmpty()) return
        val scope = PosApi.customerCacheScope ?: return
        lifecycleScope.launch {
            val parties = withContext(Dispatchers.IO) { dao.companyParties(scope) }
                .filter { it.partyType == "customer" }
            if (isFinishing) return@launch
            renderPartySelection(parties, preferredIds)
            lifecycleScope.launch(Dispatchers.IO) {
                val customers = (PosApi.fetchCustomers() as? PosApi.CustomerLookupResult.Loaded)?.customers
                    ?: return@launch
                val latest = PosApi.fetchPartyGeofences().orEmpty()
                if (scope != PosApi.customerCacheScope) return@launch
                val pins = latest.associateBy { it.id }
                val existing = dao.companyParties(scope).associateBy { it.id }
                val rows = existing.values.filter { it.partyType != "customer" } + customers.map { customer ->
                    val old = existing[customer.id]
                    val pin = pins[customer.id]
                    CachedPartyEntity(
                        scope = scope,
                        id = customer.id,
                        code = customer.code,
                        name = customer.name,
                        partyType = "customer",
                        gstin = old?.gstin,
                        phone = old?.phone,
                        groupId = old?.groupId,
                        lastTransactionDate = old?.lastTransactionDate,
                        latitudeE7 = old?.latitudeE7 ?: pin?.latitudeE7,
                        longitudeE7 = old?.longitudeE7 ?: pin?.longitudeE7,
                        radiusM = old?.radiusM ?: pin?.radiusM,
                        captureAccuracyM = old?.captureAccuracyM ?: pin?.captureAccuracyM,
                    )
                }
                dao.replaceCompanyParties(scope, rows, preserveGeofencePins = true)
                PartyGeofenceManager.refreshFromCache(this@MainActivity, scope)
            }
        }
    }

    private fun renderPartySelection(parties: List<CachedPartyEntity>, preferredIds: Set<Int>) {
        val scope = PosApi.customerCacheScope ?: return
        val stateScope = PartyGeofenceManager.currentScope()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 20, 24, 16)
        }
        root.addView(TextView(this).apply {
            text = "Choose a party"
            textSize = 22f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        root.addView(TextView(this).apply {
            text = if (PosApi.isSalesUser) "Nearby matches use saved party pins and current GPS accuracy. Confirm the party before continuing." else "Select a customer for this sale, or continue as a walk-in."
            textSize = 14f
            setPadding(0, 8, 0, 12)
        })

        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val search = EditText(this).apply {
            hint = "Search customers"
            setSingleLine(true)
            setPadding(12, 10, 12, 10)
        }
        root.addView(search, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 8 })
        lateinit var pickerDialog: AlertDialog
        val scroller = ScrollView(this).apply { addView(list) }
        root.addView(scroller, LinearLayout.LayoutParams(-1, 0, 1f))
        var visibleCandidates: List<Pair<CachedPartyEntity, Int?>> = emptyList()

        fun showRows(candidates: List<Pair<CachedPartyEntity, Int?>>) {
            visibleCandidates = candidates
            val query = search.text?.toString()?.trim().orEmpty()
            val filtered = candidates.filter { (party, _) ->
                query.isEmpty() || party.name.contains(query, ignoreCase = true) ||
                    party.code.contains(query, ignoreCase = true)
            }
            list.removeAllViews()
            filtered.forEach { (party, distance) ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(4, 8, 4, 8)
                }
                val label = TextView(this).apply {
                    text = buildString {
                        append(party.name)
                        if (distance != null) append(" · ${distance} m away")
                        if (party.id in preferredIds) append(" · entered geofence")
                    }
                    textSize = 16f
                    setPadding(8, 8, 8, 8)
                }
                row.addView(label, LinearLayout.LayoutParams(0, -2, 1f))
                if (PosApi.isSalesUser) {
                    row.addView(Button(this).apply {
                        text = "Pin"
                        setOnClickListener { calibrateParty(party) }
                    })
                }
                row.setOnClickListener {
                    selectedSalePartyId = party.id
                    selectedSalePartyName = party.name
                    selectedCustomerId = party.id
                    selectedCustomerName = masterRecordName(party.name)
                    selectedCustomerSessionId = PosApi.customerLookupSessionId
                    updatePaymentControls()
                    pickerDialog.dismiss()
                    showItemSelection()
                }
                row.setOnLongClickListener { if (PosApi.isSalesUser) calibrateParty(party); true }
                list.addView(row)
            }
            if (filtered.isEmpty()) list.addView(TextView(this).apply {
                text = if (query.isEmpty()) "No cached parties yet. Connect once to download the customer list." else "No customers match this search."
                setPadding(8, 18, 8, 18)
            })
        }
        search.doAfterTextChanged { showRows(visibleCandidates) }

        val prioritized = parties.sortedWith(
            compareByDescending<CachedPartyEntity> { it.id in preferredIds }.thenBy { it.name.lowercase() },
        )
        showRows(prioritized.map { it to null })
        val nearbyButton = Button(this).apply {
            text = "Find nearby parties"
            visibility = if (PosApi.isSalesUser) android.view.View.VISIBLE else android.view.View.GONE
            setOnClickListener {
                if (stateScope == null || !PartyGeofenceStore.isConsented(this@MainActivity, stateScope)) {
                    stateScope?.let(::showLocationDisclosure)
                    return@setOnClickListener
                }
                if (!PartyGeofenceManager.hasForegroundLocation(this@MainActivity)) {
                    stateScope?.let(::showLocationDisclosure)
                    return@setOnClickListener
                }
                LocationServices.getFusedLocationProviderClient(this@MainActivity)
                    .getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, CancellationTokenSource().token)
                    .addOnSuccessListener { location ->
                        val ranked = location?.let {
                            PartyGeofencePolicy.rankNearby(parties, it.latitude, it.longitude, it.accuracy)
                        }.orEmpty()
                        if (ranked.isEmpty()) {
                            showRows(prioritized.map { it to null })
                            toast("No precise nearby match. Showing the full party list.")
                        } else {
                            val matching = ranked.associate { it.party.id to it.distanceMeters }
                            showRows(ranked.map { it.party to matching[it.party.id] })
                        }
                    }
                    .addOnFailureListener { toast("Location is unavailable. Choose a party manually.") }
            }
        }
        if (PosApi.isSalesUser && parties.isEmpty()) root.addView(Button(this).apply {
            text = "Download customer list"
            setOnClickListener {
                lifecycleScope.launch(Dispatchers.IO) {
                    val customers = (PosApi.fetchCustomers() as? PosApi.CustomerLookupResult.Loaded)?.customers
                        ?: return@launch
                    val latest = PosApi.fetchPartyGeofences().orEmpty()
                    if (scope != PosApi.customerCacheScope) return@launch
                    val pins = latest.associateBy { it.id }
                    val rows = dao.companyParties(scope).filter { it.partyType != "customer" } + customers.map { customer ->
                        val pin = pins[customer.id]
                        CachedPartyEntity(
                            scope = scope,
                            id = customer.id,
                            code = customer.code,
                            name = customer.name,
                            partyType = "customer",
                            gstin = null,
                            phone = null,
                            groupId = null,
                            lastTransactionDate = null,
                            latitudeE7 = pin?.latitudeE7,
                            longitudeE7 = pin?.longitudeE7,
                            radiusM = pin?.radiusM,
                            captureAccuracyM = pin?.captureAccuracyM,
                        )
                    }
                    dao.replaceCompanyParties(scope, rows, preserveGeofencePins = false)
                    withContext(Dispatchers.Main) { showRows(rows.map { it to null }) }
                }
            }
        })
        root.addView(nearbyButton)
        if (PosApi.isSalesUser && stateScope != null) {
            root.addView(Button(this).apply {
                text = if (PartyGeofenceStore.isShiftActive(this@MainActivity, stateScope)) "End background nearby alerts" else "Set up background nearby alerts"
                setOnClickListener {
                    if (PartyGeofenceStore.isShiftActive(this@MainActivity, stateScope)) {
                        PartyGeofenceManager.stopShift(this@MainActivity)
                        lifecycleScope.launch(Dispatchers.IO) {
                            PosApi.updatePartyGeofenceState(action = "shift_end")
                        }
                        toast("Background nearby alerts ended")
                        renderPartySelection(parties, preferredIds)
                    } else showLocationDisclosure(stateScope)
                }
            })
            if (PartyGeofenceStore.isConsented(this, stateScope)) root.addView(Button(this).apply {
                text = "Revoke location consent"
                setOnClickListener {
                    PartyGeofenceManager.revokeConsent(this@MainActivity)
                    lifecycleScope.launch(Dispatchers.IO) {
                        PosApi.updatePartyGeofenceState(action = "consent", granted = false)
                    }
                    toast("Location consent revoked")
                    renderPartySelection(parties, preferredIds)
                }
            })
        }
        pickerDialog = MaterialAlertDialogBuilder(this)
            .setView(root)
            .setNegativeButton("Walk-in / skip") { _, _ ->
                val oldPartyId = selectedSalePartyId
                selectedSalePartyId = null
                selectedSalePartyName = null
                if (selectedCustomerId == oldPartyId) clearCreditCustomer()
                updatePaymentControls()
                updatePartySelector()
                showItemSelection()
            }
            .create()
        pickerDialog.show()
        val density = resources.displayMetrics.density
        val width = minOf((520 * density).toInt(), resources.displayMetrics.widthPixels - (32 * density).toInt())
        val height = minOf((680 * density).toInt(), resources.displayMetrics.heightPixels - (96 * density).toInt())
        pickerDialog.window?.setLayout(width, height)
        if (PosApi.isSalesUser && stateScope != null && PartyGeofenceStore.isConsented(this, stateScope) &&
            PartyGeofenceManager.hasForegroundLocation(this)
        ) nearbyButton.performClick()
    }

    private fun showLocationDisclosure(scope: String) {
        MaterialAlertDialogBuilder(this)
            .setTitle("Nearby party alerts")
            .setMessage("With your permission, Hisab checks party locations only while you have an active sales shift (up to 12 hours). It uses location in the background to alert you when you enter a saved party area. Your movement history is not stored. You can end alerts at any time; Android may delay background alerts.")
            .setNegativeButton("Not now", null)
            .setPositiveButton("Agree and continue") { _, _ ->
                PartyGeofenceStore.grantConsent(this, scope)
                requestGeofencePermissions(scope)
            }
            .show()
    }

    private fun requestGeofencePermissions(scope: String) {
        PartyGeofenceStore.prepareScope(this, scope)
        requestPermissions(
            arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION),
            REQUEST_GEOFENCE_FOREGROUND,
        )
    }

    @Deprecated("Uses the platform permission result for the staged geofence opt-in flow")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode !in setOf(REQUEST_GEOFENCE_FOREGROUND, REQUEST_GEOFENCE_BACKGROUND, REQUEST_GEOFENCE_NOTIFICATIONS)) return
        val scope = PartyGeofenceManager.currentScope() ?: return
        if (!PartyGeofenceManager.hasForegroundLocation(this)) {
            toast("Location permission is needed for nearby matching. Manual party selection remains available.")
            return
        }
        if (!PartyGeofenceManager.hasBackgroundLocation(this)) {
            if (android.os.Build.VERSION.SDK_INT == 29 && requestCode != REQUEST_GEOFENCE_BACKGROUND) {
                requestPermissions(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION), REQUEST_GEOFENCE_BACKGROUND)
                return
            }
            if (android.os.Build.VERSION.SDK_INT >= 30) pendingGeoPermissionFlow = true
            MaterialAlertDialogBuilder(this)
                .setMessage("Allow background location in app settings to receive alerts while Hisab is closed. Nearby matching while the app is open still works without it.")
                .setNegativeButton("Skip", null)
                .setPositiveButton("Open settings") { _, _ ->
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                }
                .show()
            return
        }
        if (android.os.Build.VERSION.SDK_INT >= 33 && !PartyGeofenceManager.hasNotificationPermission(this)) {
            if (requestCode == REQUEST_GEOFENCE_NOTIFICATIONS) {
                toast("Notifications are needed for background party alerts")
                return
            }
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_GEOFENCE_NOTIFICATIONS)
            return
        }
        activateGeofenceShift(scope)
    }

    private fun activateGeofenceShift(scope: String) {
        if (scope != PartyGeofenceManager.currentScope()) return
        if (!PartyGeofenceManager.hasNotificationPermission(this)) {
            toast("Allow notifications to see party arrival alerts")
            return
        }
        PartyGeofenceStore.startShift(this, scope)
        lifecycleScope.launch(Dispatchers.IO) {
            PosApi.updatePartyGeofenceState(
                action = "consent",
                granted = true,
                policyVersion = PartyGeofenceStore.POLICY_VERSION,
            )
            PosApi.updatePartyGeofenceState(action = "shift_start")
            PartyGeofenceManager.refreshFromCache(this@MainActivity, PartyGeofenceManager.currentCacheScope())
        }
        toast("Nearby party alerts active for this sales shift")
    }

    private fun calibrateParty(party: CachedPartyEntity) {
        val scope = PartyGeofenceManager.currentScope()
        if (scope == null || !PartyGeofenceStore.isConsented(this, scope)) {
            if (scope != null) showLocationDisclosure(scope)
            else toast("Sign in to calibrate a party location")
            return
        }
        if (!PosApi.isSalesUser || !PartyGeofenceManager.hasForegroundLocation(this)) {
            showLocationDisclosure(scope)
            return
        }
        LocationServices.getFusedLocationProviderClient(this)
            .getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, CancellationTokenSource().token)
            .addOnSuccessListener { location ->
                if (location == null || location.accuracy > 100f) {
                    toast("GPS accuracy is too low to save this party location. Try outdoors.")
                    return@addOnSuccessListener
                }
                val radii = intArrayOf(50, 75, 100, 150, 200).filter { it >= location.accuracy * 2f }.toIntArray()
                if (radii.isEmpty()) {
                    toast("GPS accuracy is not sufficient to place a reliable party pin")
                    return@addOnSuccessListener
                }
                val defaultRadiusIndex = radii.indexOfFirst { it >= PartyGeofencePolicy.DEFAULT_RADIUS_METERS }
                    .takeIf { it >= 0 } ?: radii.lastIndex
                MaterialAlertDialogBuilder(this)
                    .setTitle("Pin ${party.name}")
                    .setMessage("Current GPS accuracy: ±${location.accuracy.toInt()} m. Choose the arrival area radius.")
                    .setSingleChoiceItems(radii.map { "$it m" }.toTypedArray(), defaultRadiusIndex, null)
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Save pin") { d, _ ->
                        val index = (d as AlertDialog).listView.checkedItemPosition.coerceIn(radii.indices)
                        val radius = radii[index]
                        lifecycleScope.launch(Dispatchers.IO) {
                            val scope = PosApi.customerCacheScope
                            if (scope == null || scope != PartyGeofenceManager.currentCacheScope()) {
                                withContext(Dispatchers.Main) { toast("Company changed. Reopen the customer list and try again.") }
                                return@launch
                            }
                            val actorUserId = PosApi.currentSessionUserId
                            if (actorUserId == null || actorUserId <= 0) {
                                withContext(Dispatchers.Main) { toast("Sign in again before saving this pin.") }
                                return@launch
                            }
                            val localRows = dao.savePartyGeofencePin(
                                scope = scope,
                                partyId = party.id,
                                latitudeE7 = Math.round(location.latitude * 10_000_000.0),
                                longitudeE7 = Math.round(location.longitude * 10_000_000.0),
                                radiusM = radius,
                                captureAccuracyM = location.accuracy.toInt(),
                                actorUserId = actorUserId,
                            )
                            if (localRows != 1) {
                                withContext(Dispatchers.Main) { toast("Customer is no longer in this company cache. Refresh and try again.") }
                                return@launch
                            }
                            PartyGeofenceManager.refreshFromCache(this@MainActivity, scope)
                            SyncWorker.enqueueNow(this@MainActivity)
                            withContext(Dispatchers.Main) { toast("Party pin saved on this device. Worker sync is queued.") }
                        }
                    }
                    .show()
            }
            .addOnFailureListener { toast("Could not get a GPS fix") }
    }

    private fun showSalePreview() {
        isReviewingSale = true
        b.previewBack.isVisible = true
        b.partySelector.isVisible = false
        b.posTitle.setText(R.string.pos_review_sale_title)
        b.entryCard.isVisible = false
        b.quantityShortcut.isVisible = false
        b.saleHeading.isVisible = true
        b.cartCard.isVisible = true
        b.addItemHeading.isVisible = false
        b.categoryScroll.isVisible = false
        b.productsCard.isVisible = false
        b.reviewSale.isVisible = false
        b.paymentCard.isVisible = true
    }

    /** Tiles matching what has been typed; everything when the field is empty. */
    private fun showFiltered() {
        val (_, term) = parseEntry(b.entry.text?.toString() ?: "")
        val categoryItems = if (selectedCategory == ALL_CATEGORIES) {
            catalog
        } else {
            catalog.filter { it.category.equals(selectedCategory, ignoreCase = true) }
        }
        if (term.isBlank()) {
            products.submit(categoryItems)
            return
        }
        // An exact code or barcode means that one item; showing name matches
        // beside it would be noise.
        val exact = catalog.filter { it.code == term || it.barcode == term }
        products.submit(
            exact.ifEmpty {
                categoryItems.filter {
                    it.name.contains(term, ignoreCase = true) ||
                        (it.code?.startsWith(term) == true)
                }
            }
        )
    }

    private fun renderCategoryFilters() {
        val categories = catalog.asSequence()
            .map { it.category.trim() }
            .filter { it.isNotBlank() && !it.equals("general", ignoreCase = true) }
            .distinctBy { it.lowercase() }
            .sortedBy { it.lowercase() }
            .toList()
        val available = listOf(ALL_CATEGORIES) + categories
        if (selectedCategory !in available) selectedCategory = ALL_CATEGORIES

        b.categoryFilters.removeAllViews()
        available.forEach { category ->
            val chip = Chip(this).apply {
                text = if (category == ALL_CATEGORIES) getString(R.string.pos_category_all)
                else displayName(category.replace('_', ' '))
                isCheckable = true
                isChecked = category.equals(selectedCategory, ignoreCase = true)
                minHeight = (48 * resources.displayMetrics.density).toInt()
                textSize = 13f
                setOnClickListener {
                    selectedCategory = category
                    showFiltered()
                }
            }
            b.categoryFilters.addView(chip)
        }
    }

    // -----------------------------------------------------------------------
    // Catalog: local cache first so the screen is usable immediately, then a
    // refresh if the network happens to be up.
    // -----------------------------------------------------------------------
    private fun loadCatalog() = lifecycleScope.launch {
        if (catalogLoading) {
            b.catalogRefresh.isRefreshing = false
            return@launch
        }
        catalogLoading = true
        val requestedCompanyId = PosApi.currentCompanyId
        val requestedSessionId = PosApi.currentSessionScopeId
        serverCatalogLoaded = false
        localBootstrapReady = false
        updatePaymentControls()
        b.catalogLoadingIndicator.isVisible = catalog.isEmpty()
        try {
            val cachedCatalog = try {
                withContext(Dispatchers.IO) {
                    PosDb.switchCatalogScope(this@MainActivity, requestedCompanyId)
                }
                dao.products()
            } catch (e: Exception) {
                if (CatalogLoadFailurePolicy.shouldShowRetry(e)) {
                    serverCatalogLoaded = false
                    catalog = emptyList()
                    renderCart()
                    status(getString(R.string.pos_catalog_cache_load_failed))
                    return@launch
                }
                emptyList()
            }
            if (!catalogRequestIsCurrent(requestedCompanyId, requestedSessionId)) return@launch
            catalog = cachedCatalog
            localBootstrapReady = requestedCompanyId?.let { scope ->
                withContext(Dispatchers.IO) { dao.localBootstrapState(scope)?.ready == true }
            } ?: false
            // A recreated Activity can restore a sale before Room has returned the
            // cache. Keep those snapshot products available for the cart and tiles.
            catalog = (catalog + cart.values.map { it.product }).distinctBy { it.id }
            renderCategoryFilters()
            showFiltered()

            // Apply the last company-scoped settings snapshot before any network
            // refresh, so offline startup uses the same tax and pricing defaults.
            if (cart.isEmpty() && requestedCompanyId != null) {
                val localShop = withContext(Dispatchers.IO) { dao.localShopSnapshot(requestedCompanyId) }
                    ?.let { PosApi.restoreShopSnapshot(requestedCompanyId, it) }
                if (localShop != null && catalogRequestIsCurrent(requestedCompanyId, requestedSessionId)) {
                    applyShopSettings(localShop)
                    renderCart()
                }
            }

            if (!PosApi.configured) {
                serverCatalogLoaded = false
                renderCart()
                status(if (localBootstrapReady) "Offline · local ledger ready" else "API not configured · cached catalogue is read-only")
                return@launch
            }

            try {
                val fresh = withContext(Dispatchers.IO) { PosApi.fetchProducts() }
                if (!catalogRequestIsCurrent(requestedCompanyId, requestedSessionId)) return@launch
                serverCatalogLoaded = true
                // Replace rather than upsert: an item deactivated on the server must
                // disappear from this device, or its tile keeps working offline and
                // every sale of it is rejected at sync.
                if (cart.isEmpty()) {
                    val replaced = withContext(Dispatchers.IO) {
                        dao.replaceCatalogWhenLocalSalesAreClear(requestedCompanyId, fresh)
                    }
                    if (!catalogRequestIsCurrent(requestedCompanyId, requestedSessionId)) return@launch
                    catalog = if (replaced) fresh else withContext(Dispatchers.IO) { dao.products() }
                } else {
                    // Never reprice a live checkout after a refresh. The cart holds
                    // the exact product prices/settings quoted to the customer. Keep
                    // the Room stock projection for already-cached products as well.
                    val cachedById = withContext(Dispatchers.IO) { dao.products() }.associateBy { it.id }
                    catalog = (cart.values.map { it.product } + fresh.map { product ->
                        cachedById[product.id]?.let { cached -> product.copy(stockMilli = cached.stockMilli) } ?: product
                    }).distinctBy { it.id }
                }

                // Settings are only allowed to change an empty cart. A server refresh
                // must not change the amount already shown to a customer.
                if (cart.isEmpty()) {
                    withContext(Dispatchers.IO) { PosApi.fetchShop() }?.let { shop ->
                        if (!catalogRequestIsCurrent(requestedCompanyId, requestedSessionId)) return@launch
                        val companyScope = requestedCompanyId
                        val snapshot = if (companyScope != null && shop.companyId == companyScope) {
                            runCatching {
                                LocalShopSnapshotPolicy.validate(
                                    companyScope,
                                    LocalShopSnapshotEntity(
                                        scope = companyScope,
                                        companyId = companyScope,
                                        settingsJson = shop.snapshotJson,
                                        capturedAtMillis = System.currentTimeMillis(),
                                    ),
                                )
                            }.getOrNull()
                        } else null
                        if (snapshot != null && companyScope == PosApi.customerCacheScope) {
                            withContext(Dispatchers.IO) { dao.upsertLocalShopSnapshot(snapshot) }
                        }
                        applyShopSettings(shop)
                    }
                }

                renderCategoryFilters()
                showFiltered()
                renderCart()   // totals may change if the pricing mode just did
                status(
                    if (cart.isEmpty()) "Connected · ${fresh.size} items refreshed"
                    else "Connected · catalogue refreshed · sale prices held"
                )
            } catch (e: Exception) {
                CatalogLoadFailurePolicy.rethrowCancellation(e)
                if (!catalogRequestIsCurrent(requestedCompanyId, requestedSessionId)) return@launch
                serverCatalogLoaded = false
                // Keep the cached catalog, but distinguish setup/auth failures from
                // an unavailable server so an operator is not told that offline mode
                // is the cause when credentials are actually rejected.
                val state = catalogRefreshFailure(e)
                status(if (localBootstrapReady) "Offline · local ledger ready" else "$state · cached catalogue is read-only (${dao.pendingCount()} queued)")
            }
        } finally {
            catalogLoading = false
            b.catalogRefresh.isRefreshing = false
            b.catalogLoadingIndicator.isVisible = false
        }
    }

    private fun status(text: String) {
        b.status.text = text
        b.status.setTextColor(ContextCompat.getColor(this, R.color.color_text_secondary))
    }

    private fun applyShopSettings(shop: PosApi.Shop) {
        priceMode = shop.priceMode
        roundOff = shop.roundOff
        registration = shop.registration
        sellerStateCode = shop.stateCode
        cashSaleDefault = shop.cashSaleDefault
        invoicePreviewEnabled = shop.invoicePreviewEnabled
        shareTransactionAs = shop.shareTransactionAs
        customerPoDetailsEnabled = shop.customerPoDetailsEnabled
        additionalDetailsEnabled = shop.additionalDetailsEnabled
        transportationDetailsEnabled = shop.transportationDetailsEnabled
        ewayBillNumberEnabled = shop.ewayBillNumberEnabled
        paymentTermsEnabled = shop.paymentTermsEnabled
        countLabel = shop.countLabel
        transactionDiscountEnabled = shop.transactionDiscountEnabled
        showProfitWhileSelling = shop.showProfitWhileSelling
    }

    private fun showSaleFeedback(message: String, isError: Boolean = false, isPending: Boolean = false) {
        b.saleFeedback.text = message
        b.saleFeedback.contentDescription = message
        b.saleFeedback.setTextColor(
            ContextCompat.getColor(
                this,
                when {
                    isError -> R.color.color_text_primary
                    isPending -> R.color.color_pending
                    else -> R.color.color_text_primary
                },
            ),
        )
        b.saleFeedback.isVisible = message.isNotBlank()
    }

    private fun clearSaleFeedback() {
        b.saleFeedback.text = ""
        b.saleFeedback.contentDescription = null
        b.saleFeedback.isVisible = false
    }

    private fun showSyncQueue() {
        lifecycleScope.launch {
            val (pendingResult, failedResult) = SuspendFallbackPolicy.captureBoth(
                first = { withContext(Dispatchers.IO) { dao.pendingSales() } },
                second = { withContext(Dispatchers.IO) { dao.failedSales() } },
            )
            if (SyncQueueLoadPolicy.shouldShowRetry(pendingResult, failedResult)) {
                if (!isFinishing && !isDestroyed) {
                    MaterialAlertDialogBuilder(this@MainActivity)
                        .setTitle(R.string.sync_queue_title)
                        .setMessage(R.string.sync_queue_load_failed)
                        .setNegativeButton(R.string.close, null)
                        .setPositiveButton(R.string.sync_queue_refresh) { _, _ -> showSyncQueue() }
                        .show()
                }
                return@launch
            }
            val pending = pendingResult.getOrThrow()
            val failed = failedResult.getOrThrow()
            val recovery = failedSalesAction(failed.size, PosApi.configured)
            val message = buildString {
                if (pending.isEmpty() && failed.isEmpty()) {
                    append(getString(R.string.sync_queue_empty)).append("\n\n")
                }
                if (pending.isNotEmpty()) {
                    append(getString(R.string.sync_queue_pending_heading, pending.size)).append("\n")
                    pending.forEach {
                        append("• ").append(VoucherReferenceDisplayPolicy.reference(it.clientRef).orEmpty()).append("\n")
                    }
                    append("\n")
                }
                if (failed.isNotEmpty()) {
                    append(getString(R.string.sync_queue_failed_heading, failed.size)).append("\n")
                    failed.forEach {
                        append("• ").append(VoucherReferenceDisplayPolicy.reference(it.clientRef).orEmpty()).append("\n")
                    }
                    append("\n")
                }
                append(getString(R.string.sync_queue_scope))
            }
            val fullMessage = buildString {
                append(message)
                if (failed.isNotEmpty()) {
                    append("\n\n")
                    append(
                        if (recovery == QueueRecoveryAction.RETRY) {
                            getString(R.string.sync_queue_retry_body)
                        } else {
                            getString(R.string.sync_queue_retry_unavailable)
                        }
                    )
                }
            }
            if (!isFinishing && !isDestroyed) {
                val builder = MaterialAlertDialogBuilder(this@MainActivity)
                    .setTitle(R.string.sync_queue_title)
                    .setMessage(fullMessage)
                if (recovery == QueueRecoveryAction.RETRY) {
                    builder
                        .setNegativeButton(R.string.close, null)
                        .setPositiveButton(R.string.sync_queue_retry) { _, _ -> retryFailedSales() }
                } else {
                    builder.setPositiveButton(R.string.close, null)
                }
                builder.show()
            }
        }
    }

    private fun retryFailedSales() {
        lifecycleScope.launch {
            withContext(Dispatchers.IO) { dao.retryFailed() }
            SyncWorker.enqueueNow(this@MainActivity)
            refreshSyncStatus()
            toast(getString(R.string.sync_queue_retry_started))
        }
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    // -----------------------------------------------------------------------
    // Cart
    // -----------------------------------------------------------------------

    private fun addToCart(p: ProductEntity, qty: Int = 1) {
        val factor = p.secondaryToPrimaryMilli
        if (p.secondaryUnitLabel.isNotBlank() && factor != null && factor > 0L) {
            showSaleUnitQuantityDialog(p, qty, factor)
            return
        }
        addToCartPrimaryUnits(p, qty)
    }

    private fun showSaleUnitQuantityDialog(p: ProductEntity, suggestedQuantity: Int, factorMilli: Long) {
        val primary = p.primaryUnitLabel.ifBlank { p.unit }
        val unitLabels = listOf(primary, p.secondaryUnitLabel)
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 8, 24, 4)
        }
        var selected = 0
        val picker = com.google.android.material.textfield.MaterialAutoCompleteTextView(this).apply {
            inputType = InputType.TYPE_NULL
            setAdapter(ArrayAdapter(this@MainActivity, android.R.layout.simple_list_item_1, unitLabels))
            setText(unitLabels.first(), false)
            setOnItemClickListener { _, _, index, _ -> selected = index }
        }
        form.addView(com.google.android.material.textfield.TextInputLayout(this).apply {
            hint = getString(R.string.item_create_unit_hint)
            boxBackgroundMode = com.google.android.material.textfield.TextInputLayout.BOX_BACKGROUND_OUTLINE
            addView(picker)
        })
        val quantity = EditText(this).apply {
            hint = getString(R.string.pos_quantity_hint)
            inputType = InputType.TYPE_CLASS_NUMBER
            setSingleLine(true)
            setText(suggestedQuantity.toString())
        }
        form.addView(quantity)
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(masterRecordName(p.name))
            .setMessage(R.string.sale_unit_conversion_help)
            .setView(form)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.pos_add_quantity, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val entered = quantity.text?.toString()?.toLongOrNull()
                if (entered == null || entered <= 0L || entered > Int.MAX_VALUE) {
                    quantity.error = getString(R.string.pos_quantity_invalid)
                    return@setOnClickListener
                }
                val baseMilli = runCatching {
                    if (selected == 0) Math.multiplyExact(entered, StockQuantityPolicy.SCALE)
                    else ItemUnitConversionPolicy.toPrimaryMilli(
                        Math.multiplyExact(entered, StockQuantityPolicy.SCALE), factorMilli,
                    )
                }.getOrNull()
                if (baseMilli == null || baseMilli <= 0L || baseMilli % StockQuantityPolicy.SCALE != 0L ||
                    baseMilli / StockQuantityPolicy.SCALE > Int.MAX_VALUE
                ) {
                    quantity.error = getString(R.string.sale_unit_conversion_not_representable)
                    return@setOnClickListener
                }
                val primaryCount = (baseMilli / StockQuantityPolicy.SCALE).toInt()
                val maxAvailable = availableOf(p)
                if (primaryCount > maxAvailable) {
                    showSaleFeedback(getString(R.string.pos_stock_limit, maxAvailable.toString(), masterRecordName(p.name)), isError = true)
                    return@setOnClickListener
                }
                dialog.dismiss()
                addToCartPrimaryUnits(p, primaryCount)
                if (selected == 1) toast(getString(
                    R.string.sale_unit_conversion_added,
                    entered.toString(), p.secondaryUnitLabel, primaryCount.toString(), primary,
                ))
            }
        }
        dialog.show()
    }

    private fun addToCartPrimaryUnits(p: ProductEntity, qty: Int) {
        if (cart.isNotEmpty() && !cartScopeIsCurrent()) {
            showSaleFeedback(getString(R.string.pos_cart_scope_changed), isError = true)
            return
        }
        if (cart.isEmpty()) captureCartScope()
        val line = cart.getOrPut(p.id) { CartLine(p, 0) }
        val want = line.qty + qty
        val limit = availableOf(p)

        // Refuse here rather than letting the server 409 at checkout: the counter
        // finds out now, with the customer in front of them.
        if (want > limit) {
            showSaleFeedback(
                getString(R.string.pos_stock_limit, limit.toString(), masterRecordName(p.name)),
                isError = true,
            )
            if (line.qty == 0) cart.remove(p.id) else line.qty = limit
        } else {
            clearSaleFeedback()
            line.qty = want
        }
        clearCartScopeIfEmpty()
        reconcileDraftDiscounts()

        cartView.lastId = p.id
        renderCart()
        if (want <= limit) {
            b.entry.setText("")
            b.entry.requestFocus()
            b.entry.post {
                (getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
                    ?.showSoftInput(b.entry, InputMethodManager.SHOW_IMPLICIT)
            }
        }
    }

    private fun changeQty(line: CartLine, qty: Int) {
        when {
            qty <= 0 -> {
                cart.remove(line.product.id)
                if (cartView.lastId == line.product.id) cartView.lastId = null
                clearCartScopeIfEmpty()
            }
            qty > availableOf(line.product) -> {
                showSaleFeedback(
                    getString(
                        R.string.pos_stock_limit,
                        availableOf(line.product).toString(),
                        masterRecordName(line.product.name),
                    ),
                    isError = true,
                )
                return
            }
            else -> {
                clearSaleFeedback()
                line.qty = qty
            }
        }
        reconcileDraftDiscounts()
        renderCart()
    }

    private fun editDisplayCount(line: CartLine) {
        val input = android.widget.EditText(this).apply {
            hint = countLabel
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or
                android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
            setSingleLine(true)
            setText(line.displayCount.orEmpty())
            setSelection(text.length)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Display-only count")
            .setMessage("Optional invoice count. It does not change stock quantity or the sale total.")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val entered = input.text?.toString().orEmpty()
                if (entered.isBlank()) {
                    line.displayCount = null
                    line.countLabel = null
                    renderCart()
                    return@setPositiveButton
                }
                val normalized = CountDisplayPolicy.normalizeValue(entered)
                if (normalized == null) {
                    showSaleFeedback("Enter a count with up to 3 decimal places.", isError = true)
                    return@setPositiveButton
                }
                line.displayCount = normalized
                line.countLabel = countLabel
                renderCart()
            }
            .setNegativeButton("Cancel", null)
            .setNeutralButton("Clear") { _, _ ->
                line.displayCount = null
                line.countLabel = null
                renderCart()
            }
            .show()
    }

    private fun editLineDiscount(line: CartLine) {
        if ((!transactionDiscountEnabled && line.lineDiscountPaise == 0) || cart[line.product.id] !== line) return
        val input = EditText(this).apply {
            hint = "Amount in ₹"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setSingleLine(true)
            isEnabled = transactionDiscountEnabled
            setText(SaleDiscountPolicy.decimalText(line.lineDiscountPaise))
            setSelection(text.length)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Line discount · ${masterRecordName(line.product.name)}")
            .setMessage("This discount reduces this line’s taxable value and GST before or at supply.")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val entered = input.text?.toString().orEmpty().trim()
                val amount = if (entered.isEmpty()) 0 else SaleDiscountPolicy.parsePaise(entered)
                if (amount == null) {
                    showSaleFeedback("Enter a non-negative amount with up to two decimal places.", isError = true)
                    return@setPositiveButton
                }
                val taxable = lineTax(line.copy(lineDiscountPaise = 0), priceMode, registration).first
                if (amount > taxable) {
                    showSaleFeedback("The line discount cannot exceed its taxable value.", isError = true)
                    return@setPositiveButton
                }
                val candidate = cart.values.map {
                    if (it.product.id == line.product.id) it.copy(lineDiscountPaise = amount) else it.copy()
                }
                if (invoiceDiscountPaise > remainingDiscountCapacityPaise(candidate, priceMode, registration)) {
                    showSaleFeedback("Reduce the invoice discount before increasing this line discount.", isError = true)
                    return@setPositiveButton
                }
                line.lineDiscountPaise = amount
                invalidatePaymentDraftForAmountChange()
                renderCart()
            }
            .setNegativeButton("Cancel", null)
            .setNeutralButton("Clear") { _, _ ->
                line.lineDiscountPaise = 0
                invalidatePaymentDraftForAmountChange()
                renderCart()
            }
            .show()
    }

    private fun editInvoiceDiscount() {
        if ((!transactionDiscountEnabled && invoiceDiscountPaise == 0) || cart.isEmpty()) return
        val input = EditText(this).apply {
            hint = "Amount in ₹"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setSingleLine(true)
            isEnabled = transactionDiscountEnabled
            setText(SaleDiscountPolicy.decimalText(invoiceDiscountPaise))
            setSelection(text.length)
        }
        val capacity = remainingDiscountCapacityPaise(cart.values, priceMode, registration)
        MaterialAlertDialogBuilder(this)
            .setTitle("Transaction-wise discount")
            .setMessage("Enter a discount given before or at supply. Maximum available: ${formatMoney(capacity)}.")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val entered = input.text?.toString().orEmpty().trim()
                val amount = if (entered.isEmpty()) 0 else SaleDiscountPolicy.parsePaise(entered)
                if (amount == null || amount > capacity) {
                    showSaleFeedback("Enter a discount from ₹0 up to ${formatMoney(capacity)}.", isError = true)
                    return@setPositiveButton
                }
                invoiceDiscountPaise = amount
                invalidatePaymentDraftForAmountChange()
                renderCart()
            }
            .setNegativeButton("Cancel", null)
            .setNeutralButton("Clear") { _, _ ->
                invoiceDiscountPaise = 0
                invalidatePaymentDraftForAmountChange()
                renderCart()
            }
            .show()
    }

    private fun invalidatePaymentDraftForAmountChange() {
        splitPayments = emptyList()
        pendingUpiClientRef = null
        pendingUpiFingerprint = null
    }

    private fun reconcileDraftDiscounts() {
        var adjusted = false
        cart.values.forEach { line ->
            val taxable = lineTax(line.copy(lineDiscountPaise = 0), priceMode, registration).first
            if (line.lineDiscountPaise > taxable) {
                line.lineDiscountPaise = taxable
                adjusted = true
            }
        }
        val capacity = remainingDiscountCapacityPaise(cart.values, priceMode, registration)
        if (invoiceDiscountPaise > capacity) {
            invoiceDiscountPaise = capacity
            adjusted = true
        }
        if (adjusted) {
            invalidatePaymentDraftForAmountChange()
            showSaleFeedback("Discount amounts were reduced to fit the updated sale quantities.")
        }
    }

    private fun confirmClearSale() {
        if (cart.isEmpty()) return
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.pos_clear_sale_title)
            .setMessage(R.string.pos_clear_sale_message)
            .setNegativeButton(R.string.close, null)
            .setPositiveButton(R.string.action_clear) { _, _ ->
                cart.clear()
                selectedSalePartyId = null
                selectedSalePartyName = null
                invoiceDiscountPaise = 0
                clearCartScope()
                splitPayments = emptyList()
                pendingUpiClientRef = null
                pendingUpiFingerprint = null
                clearCreditCustomer()
                cartView.lastId = null
                clearSaleFeedback()
                renderCart()
                showItemSelection()
            }
            .show()
    }

    private fun renderCart() {
        profitPreviewGeneration++
        val lines = cart.values.toList()
        cartView.discountEnabled = transactionDiscountEnabled || lines.any { it.lineDiscountPaise > 0 }
        cartView.submit(lines)
        b.cartEmpty.isVisible = lines.isEmpty()
        b.cart.isVisible = lines.isNotEmpty()
        b.partySelector.isEnabled = lines.isEmpty()
        b.partySelector.alpha = if (lines.isEmpty()) 1f else 0.55f
        updatePartySelector()
        b.invoiceDiscount.isVisible = lines.isNotEmpty() && (transactionDiscountEnabled || invoiceDiscountPaise > 0)
        b.invoiceDiscount.text = if (invoiceDiscountPaise > 0) {
            "Invoice discount · ${formatMoney(invoiceDiscountPaise)}"
        } else {
            "Add invoice discount"
        }
        b.profitPreview.isVisible = showProfitWhileSelling && PosApi.isAdmin && lines.isNotEmpty()
        b.profitPreview.isEnabled = true
        b.profitPreview.setText(R.string.pos_profit_preview)

        val total = totalPaise(lines, priceMode, roundOff, registration, invoiceDiscountPaise)
        val tax = taxPaise(lines, priceMode, registration, invoiceDiscountPaise)
        val count = lines.sumOf { it.qty }
        val discount = invoiceDiscountPaise + lines.sumOf { it.lineDiscountPaise }

        // A composition or unregistered dealer collects no tax, so a "GST 0.00"
        // line would be noise on a bill of supply.
        val amounts = when {
            lines.isEmpty() -> ""
            tax == 0 -> "$count item(s)   taxable ${formatMoney(subtotalPaise(lines, priceMode, registration, invoiceDiscountPaise))}"
            else ->
                "$count item(s)   taxable ${formatMoney(subtotalPaise(lines, priceMode, registration, invoiceDiscountPaise) - tax)}   GST ${formatMoney(tax)}"
        }
        b.breakdown.text = if (discount > 0) "Discount ${formatMoney(discount)}   $amounts" else amounts
        b.total.text = getString(R.string.pos_total_amount, formatMoney(total))
        b.reviewSale.text = getString(R.string.pos_review_sale_action, count, formatMoney(total))
        b.reviewSale.isEnabled = lines.isNotEmpty()
        b.charge.isEnabled = lines.isNotEmpty()
        b.charge.setText(R.string.pos_charge_sale)
        if (lines.isNotEmpty() && !cartScopeIsCurrent()) {
            showSaleFeedback(getString(R.string.pos_cart_scope_changed), isError = true)
        }
        updatePaymentControls()
    }

    private fun loadSaleProfitPreview() {
        if (!PosApi.isAdmin || !showProfitWhileSelling || cart.isEmpty()) return
        val requestedCompany = PosApi.currentCompanyId
        val requestedSession = PosApi.customerLookupSessionId
        val request = ++profitPreviewGeneration
        val lines = cart.values.toList()
        val taxableBeforeInvoiceDiscount = lines.map { line ->
            lineTax(line.copy(lineDiscountPaise = 0), priceMode, registration).first
        }
        val invoiceAllocations = SaleDiscountPolicy.allocateInvoiceDiscount(
            taxableBeforeInvoiceDiscount,
            lines.map { it.lineDiscountPaise },
            invoiceDiscountPaise,
        )
        val previewLines = lines.mapIndexed { index, line ->
            PosApi.SaleProfitPreviewLine(
                productId = line.product.id,
                quantity = line.qty.toString(),
                taxablePaise = lineTax(line, priceMode, registration, invoiceAllocations[index]).first.toLong(),
            )
        }
        b.profitPreview.isEnabled = false
        b.profitPreview.setText(R.string.pos_profit_preview_loading)
        lifecycleScope.launch {
            val preview = withContext(Dispatchers.IO) { PosApi.previewSaleProfit(previewLines) }
            if (isFinishing || isDestroyed || request != profitPreviewGeneration ||
                requestedCompany != PosApi.currentCompanyId || requestedSession != PosApi.customerLookupSessionId
            ) return@launch
            b.profitPreview.isEnabled = true
            if (preview == null) {
                b.profitPreview.setText(R.string.pos_profit_preview_unavailable)
                return@launch
            }
            val excluded = if (preview.excludedServiceLines > 0) " · Services excluded" else ""
            b.profitPreview.text = getString(
                R.string.pos_profit_preview_result,
                formatMoney(preview.estimatedGoodsGrossProfitPaise.toInt()),
                formatMoney(preview.goodsRevenuePaise.toInt()),
                formatMoney(preview.fifoCostPaise.toInt()),
            ) + excluded
        }
    }

    // -----------------------------------------------------------------------
    // Checkout
    // -----------------------------------------------------------------------

    private fun charge(upiPaymentConfirmed: Boolean = false) {
        if (cart.isEmpty()) return
        if (!cartScopeIsCurrent()) {
            showSaleFeedback(getString(R.string.pos_cart_scope_changed), isError = true)
            updatePaymentControls()
            return
        }
        if ((!PosApi.configured || !serverCatalogLoaded) && !localBootstrapReady) {
            showSaleFeedback(getString(R.string.pos_connect_before_charge), isError = true)
            return
        }
        discardStaleCreditCustomer()

        val lines = cart.values.toList()
        val total = totalPaise(lines, priceMode, roundOff, registration, invoiceDiscountPaise)
        val selectedMode = payModes.getOrNull(b.paymode.selectedItemPosition) ?: "cash"
        CreditSalePolicy.validateCustomer(selectedMode, selectedCustomerId)?.let {
            showSaleFeedback(it, isError = true)
            updatePaymentControls()
            return
        }
        if (selectedMode == "split" && !validSplitPayments(splitPayments, total)) {
            showSaleFeedback("Set split payments equal to ${formatMoney(total)}", isError = true)
            return
        }
        val upiAmountPaise = when (selectedMode) {
            "upi" -> total
            "split" -> splitPayments.filter { it.paymentMode == "upi" }.sumOf { it.amountPaise }
            else -> 0
        }
        if (upiAmountPaise <= 0) {
            pendingUpiClientRef = null
            pendingUpiFingerprint = null
        }
        if (upiAmountPaise > 0 && !upiPaymentConfirmed) {
            showUpiPaymentQr(upiAmountPaise, selectedMode)
            return
        }
        if (pendingSaleDocumentDetails == null &&
            (customerPoDetailsEnabled || additionalDetailsEnabled || transportationDetailsEnabled || ewayBillNumberEnabled)) {
            showSaleDocumentDetailsDialog(upiPaymentConfirmed)
            return
        }
        val chequeAmountPaise = if (selectedMode == "split") {
            splitPayments.filter { it.paymentMode == "cheque" }.sumOf { it.amountPaise }
        } else if (selectedMode == "cheque") total else 0
        if (chequeAmountPaise > 0 && pendingChequeDetails == null) {
            showChequeDetailsDialog()
            return
        }
        val paymentAllocations = if (selectedMode == "split") splitPayments else if (selectedMode == "cheque") {
            listOf(PaymentAllocation("cheque", total))
        } else emptyList()
        val paymentsJson = if (selectedMode == "split" || selectedMode == "cheque") {
            if (selectedMode == "split" && !validSplitPayments(splitPayments, total)) {
                showSaleFeedback("Set split payments equal to ${formatMoney(total)}", isError = true)
                return
            }
            JSONArray().apply {
                paymentAllocations.forEach { payment ->
                    val allocation = JSONObject()
                        .put("payment_mode", payment.paymentMode)
                        .put("amount_paise", payment.amountPaise)
                    if (payment.paymentMode == "cheque") allocation.put("cheque", pendingChequeDetails)
                    put(allocation)
                }
            }.toString()
        } else null
        val storedPaymentsJson = try {
            if (chequeAmountPaise > 0) {
                ChequePayloadCipher.encrypt(paymentsJson ?: error("Cheque allocation missing"))
            } else paymentsJson
        } catch (_: Exception) {
            showSaleFeedback(getString(R.string.pos_cheque_secure_failure), isError = true)
            return
        }

        // Only ids and quantities matter to the server, which recomputes price
        // and tax from its own catalog. The rest is sent for the record.
        val items = JSONArray().apply {
            lines.forEach { l ->
                put(
                    JSONObject()
                        .put("id", l.product.id)
                        .put("name", l.product.name)
                        .put("price", l.product.pricePaise)
                        .put("qty", l.qty)
                        .put("free_qty", l.freeQty)
                        .put("discount_paise", l.lineDiscountPaise)
                        .apply {
                            l.displayCount?.let { put("display_count", it) }
                            l.countLabel?.let { put("count_label", it) }
                        }
                )
            }
        }.toString()

        val sold = lines.map { it.product.id to it.deliveredQty }
        val ref = if (upiPaymentConfirmed && upiAmountPaise > 0) {
            pendingUpiClientRef ?: UUID.randomUUID().toString()
        } else UUID.randomUUID().toString()
        pendingUpiClientRef = null
        pendingUpiFingerprint = null
        val customerId = CreditSalePolicy.partyIdForUpload(selectedMode, selectedCustomerId) ?: selectedSalePartyId
        val sale = SaleEntity(
            clientRef = ref,
            totalPaise = total,
            itemsJson = items,
            soldAtMillis = System.currentTimeMillis(),
            paymentMode = selectedMode,
            paymentsJson = storedPaymentsJson,
            partyId = customerId,
            documentDetailsJson = (pendingSaleDocumentDetails ?: JSONObject()).apply {
                put("_invoice_discount_paise", invoiceDiscountPaise)
            }.toString(),
        )

        b.charge.isEnabled = false
        b.charge.setText(R.string.pos_sale_posting)
        showSaleFeedback(getString(R.string.pos_sale_posting))
        lifecycleScope.launch {
            var localInvoiceNumber: String? = null
            var postedLocally = false
            try {
                withContext(Dispatchers.IO) {
                    val db = PosDb.get(this@MainActivity)
                    val scope = PosApi.currentCompanyId
                    val useLocalLedger = localBootstrapReady && scope != null && scope == cartCompanyId &&
                        db.dao().localBootstrapState(scope)?.ready == true
                    if (useLocalLedger) {
                        val keyStore = OfflineDeviceKeyStore(this@MainActivity)
                        val deviceId = keyStore.identity()?.deviceId
                            ?: error(getString(R.string.offline_sync_enroll_before_post))
                        val userId = PosApi.currentSessionUserId
                            ?: error(getString(R.string.offline_sync_enroll_before_post))
                        check(PosApi.isAdmin && keyStore.isApprovedPrimaryWriter(scope!!, userId)) {
                            getString(R.string.offline_sync_enroll_before_post)
                        }
                        val saleDate = Instant.ofEpochMilli(sale.soldAtMillis).atZone(ZoneId.of("Asia/Kolkata")).toLocalDate()
                        val shop = db.dao().localShopSnapshot(scope!!)
                            ?: error("Local company settings are missing; refresh the company bootstrap")
                        val settings = JSONObject(shop.settingsJson)
                        val series = settings.optString("offline_invoice_series")
                            .takeIf(String::isNotBlank) ?: error("Local invoice series is missing; refresh the company bootstrap")
                        val fyStart = settings.optString("financial_year_start")
                            .takeIf(String::isNotBlank) ?: error("Local financial-year settings are missing; refresh the company bootstrap")
                        val partyStates = db.dao().reportSnapshot(scope, "local_party_tax_states")
                            ?.payload?.let(LocalPartyTaxStatePolicy::decode).orEmpty()
                        val salePartyId = CreditSalePolicy.partyIdForUpload(selectedMode, selectedCustomerId) ?: selectedSalePartyId
                        val saleParty = salePartyId?.let { db.dao().companyParty(scope, it) }
                        val cachedRecipientGstin = saleParty?.gstin?.trim()?.uppercase()?.takeIf(String::isNotBlank)
                        val recipientGstin = cachedRecipientGstin?.takeIf {
                            it.matches(Regex("[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]"))
                        }
                        val placeOfSupply = LocalPartyTaxStatePolicy.stateForParty(partyStates, salePartyId)
                        val rateRows = db.dao().localProductGstRates(scope!!).map { row ->
                            ProductGstRatePolicy.Rate(
                                scope = row.scope,
                                productId = row.productId,
                                effectiveFrom = java.time.LocalDate.parse(row.effectiveFrom),
                                rateBps = row.gstRateBps,
                            )
                        }
                        val taxLines = lines.map { line ->
                            val rate = ProductGstRatePolicy.rateOn(scope!!, line.product.id, saleDate, rateRows)
                                ?: error("No GST rate is configured for " + line.product.name + " on " + saleDate + "; refresh company configuration")
                            line.copy(product = line.product.copy(gstRateBps = rate))
                        }
                        val calculation = LocalSaleCalculationPolicy.calculate(
                            lines = taxLines,
                            sellerStateCode = sellerStateCode,
                            placeOfSupply = placeOfSupply,
                            defaultPriceMode = priceMode,
                            registration = registration,
                            invoiceDiscountPaise = invoiceDiscountPaise,
                            roundOffEnabled = roundOff,
                        )
                        check(calculation.totalPaise == total.toLong()) {
                            "Local sale calculation does not match the amount shown; refresh the company settings before retrying"
                        }
                        val settlementRows = if (selectedMode == "split") {
                            paymentAllocations.map { it.paymentMode to it.amountPaise.toLong() }
                        } else null
                        val documentDetails = (pendingSaleDocumentDetails ?: JSONObject()).apply {
                            put("_invoice_discount_paise", invoiceDiscountPaise)
                            put("_offline_bill_settings", settings.getJSONObject("offline_bill_settings"))
                        }.toString()
                        val sourceJson = LocalSaleSnapshotPolicy.sourceJson(
                            lines = taxLines,
                            invoiceDiscountPaise = invoiceDiscountPaise,
                            defaultPriceMode = priceMode,
                            registration = registration,
                            sellerStateCode = sellerStateCode,
                            partyId = salePartyId,
                            partyName = selectedCustomerName ?: selectedSalePartyName,
                            recipientGstin = recipientGstin,
                            recipientKnown = salePartyId == null || (saleParty != null && (cachedRecipientGstin == null || recipientGstin != null)),
                            placeOfSupply = placeOfSupply,
                            paymentMode = selectedMode,
                            settlements = settlementRows,
                            totalPaise = total.toLong(),
                            roundOffEnabled = roundOff,
                            documentDetailsJson = documentDetails,
                        )
                        val calculationJson = LocalSaleSnapshotPolicy.calculationJson(
                            sourceLines = taxLines,
                            calculation = calculation,
                            registration = registration,
                            placeOfSupply = placeOfSupply,
                        )
                        val fy = LocalInvoiceNumberPolicy.financialYear(saleDate, fyStart)
                        val dbDao = db.dao()
                        val posting = LocalSalePostingRepository(db).post(
                            LocalSalePostingDraft(
                                scope = scope,
                                deviceId = deviceId,
                                clientRef = ref,
                                businessDate = saleDate.toString(),
                                financialYear = fy,
                                invoiceSeries = series,
                                createdAtMillis = sale.soldAtMillis,
                                totalPaise = total.toLong(),
                                paymentMode = selectedMode,
                                settlements = settlementRows,
                                partyId = salePartyId?.toString(),
                                goodsTaxablePaise = calculation.goodsTaxablePaise,
                                serviceTaxablePaise = calculation.serviceTaxablePaise,
                                cgstPaise = calculation.cgstPaise,
                                sgstPaise = calculation.sgstPaise,
                                igstPaise = calculation.igstPaise,
                                roundOffPaise = calculation.roundOffPaise,
                                sourceJson = sourceJson,
                                calculationJson = calculationJson,
                                lines = taxLines.map { line ->
                                    LocalSalePostingLine(
                                        productId = line.product.id,
                                        kind = line.product.kind,
                                        quantityMilli = Math.multiplyExact(line.deliveredQty.toLong(), StockQuantityPolicy.SCALE),
                                    )
                                },
                            ),
                        )
                        localInvoiceNumber = dbDao.localSaleDocument(scope, ref)?.documentNumber
                            ?: error("Local sale was posted without its invoice record")
                        postedLocally = posting == LocalSalePostResult.POSTED || posting == LocalSalePostResult.ALREADY_POSTED
                    } else {
                        db.withTransaction {
                            dao.queueSale(sale)
                            sold.forEach { (id, qty) ->
                                dao.decrementStock(id, qty.toLong() * StockQuantityPolicy.SCALE)
                            }
                        }
                    }
                }
                pendingChequeDetails = null
                pendingSaleDocumentDetails = null
            } catch (e: Exception) {
                val message = QueueSaveFailurePolicy.userMessage(e, getString(R.string.pos_sale_rejected))
                b.charge.isEnabled = true
                b.charge.setText(R.string.pos_charge_sale)
                showSaleFeedback(message, isError = true)
                return@launch
            }

            cart.clear()
            selectedSalePartyId = null
            selectedSalePartyName = null
            invoiceDiscountPaise = 0
            clearCartScope()
            splitPayments = emptyList()
            clearCreditCustomer()
            if (cashSaleDefault) {
                b.paymode.setSelection(payModes.indexOf("cash").coerceAtLeast(0), false)
            }
            cartView.lastId = null
            catalog = withContext(Dispatchers.IO) { dao.products() }
            renderCategoryFilters()
            showFiltered()
            renderCart()
            showItemSelection()

            lastRef = ref
            lastInvoiceNo = localInvoiceNumber
            b.print.isEnabled = true
            b.share.isEnabled = true

            if (!postedLocally) {
                SyncWorker.schedule(this@MainActivity)
                refreshSyncStatus()
            }
            clearSaleFeedback()
            Sections.success(
                b.charge,
                if (postedLocally) "Saved locally · Invoice ${localInvoiceNumber.orEmpty()}"
                else getString(R.string.pos_sale_pending, formatMoney(total)),
            )
            b.entry.requestFocus()
        }
    }

    private fun showSaleDocumentDetailsDialog(upiPaymentConfirmed: Boolean) {
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val fields = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
        }
        fun addField(label: String, visible: Boolean): android.widget.EditText? {
            if (!visible) return null
            val input = android.widget.EditText(this).apply {
                hint = label
                maxLines = if (label == "Additional details" || label == "Transportation details") 3 else 1
                inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                setSingleLine(label == "Customer PO number")
            }
            fields.addView(input)
            return input
        }
        val po = addField("Customer PO number", customerPoDetailsEnabled)
        val additional = addField("Additional details", additionalDetailsEnabled)
        val transportation = addField("Transportation details", transportationDetailsEnabled)
        val ewayBill = addField("E-way bill number", ewayBillNumberEnabled)
        fun proceed() {
            pendingSaleDocumentDetails = JSONObject().apply {
                po?.text?.toString()?.trim()?.takeIf(String::isNotEmpty)?.let { put("customer_po_number", it) }
                additional?.text?.toString()?.trim()?.takeIf(String::isNotEmpty)?.let { put("additional_details", it) }
                transportation?.text?.toString()?.trim()?.takeIf(String::isNotEmpty)?.let { put("transportation_details", it) }
                ewayBill?.text?.toString()?.trim()?.takeIf(String::isNotEmpty)?.let { put("eway_bill_number", it) }
            }
            charge(upiPaymentConfirmed)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Invoice details")
            .setView(fields)
            .setPositiveButton("Continue") { _, _ -> proceed() }
            .setNegativeButton("Skip") { _, _ ->
                pendingSaleDocumentDetails = JSONObject()
                charge(upiPaymentConfirmed)
            }
            .setOnCancelListener { pendingSaleDocumentDetails = null }
            .show()
    }

    /** A UPI QR is only a payment request. Posting still follows the cashier's confirmation. */
    @SuppressLint("RestrictedApi") // Zero dialog insets keep the payment poster aligned to its square border.
    private fun showUpiPaymentQr(amountPaise: Int, selectedMode: String) {
        val fingerprint = buildString {
            append(selectedMode).append('|').append(amountPaise).append('|')
            append(invoiceDiscountPaise).append('|')
            append(cartSnapshot()).append('|')
            append(splitPayments.joinToString(",") { "${it.paymentMode}:${it.amountPaise}" })
        }
        if (pendingUpiFingerprint != fingerprint || pendingUpiClientRef == null) {
            pendingUpiFingerprint = fingerprint
            pendingUpiClientRef = UUID.randomUUID().toString()
        }
        val clientRef = pendingUpiClientRef ?: return
        b.charge.isEnabled = false
        showSaleFeedback(getString(R.string.pos_upi_preparing))
        lifecycleScope.launch {
            val payment = withContext(Dispatchers.IO) {
                PosApi.fetchUpiPaymentUri(
                    amountPaise = amountPaise,
                    note = "Hisab sale ${clientRef.take(12)}",
                    ref = clientRef,
                )
            }
            if (isFinishing || isDestroyed) return@launch
            updatePaymentControls()
            if (payment == null) {
                showSaleFeedback(getString(R.string.pos_upi_qr_failed), isError = true)
                return@launch
            }
            val qr = withContext(Dispatchers.Default) {
                UpiPaymentPosterView.preloadPoster(this@MainActivity)
                UpiPaymentPosterView.createQr(payment.uri)
            }
            if (isFinishing || isDestroyed) return@launch
            val poster = UpiPaymentPosterView(this@MainActivity, payment.vpa, qr).apply {
                contentDescription = getString(
                    R.string.pos_upi_qr_accessibility,
                    displayName(payment.payeeName),
                    payment.vpa,
                )
            }
            val dialog = MaterialAlertDialogBuilder(this@MainActivity)
                .setTitle(getString(R.string.pos_upi_title, formatMoney(amountPaise)))
                .setMessage(R.string.pos_upi_instructions)
                .setView(poster, 0, 0, 0, 0)
                .setPositiveButton(R.string.pos_upi_confirm, null)
                .setNegativeButton(R.string.close, null)
                .create()
            dialog.setOnShowListener {
                dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                    dialog.dismiss()
                    charge(upiPaymentConfirmed = true)
                }
                dialog.getButton(android.app.AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
                    dialog.dismiss()
                    clearSaleFeedback()
                }
            }
            dialog.show()
            dialog.window?.let { qrWindow ->
                val previousBrightness = qrWindow.attributes.screenBrightness
                dialog.setOnDismissListener {
                    qrWindow.attributes = qrWindow.attributes.apply {
                        screenBrightness = previousBrightness
                    }
                }
                qrWindow.attributes = qrWindow.attributes.apply {
                    screenBrightness = UpiQrDisplayPolicy.temporaryBrightness(previousBrightness)
                }
            }
            val density = resources.displayMetrics.density
            val dialogWidth = minOf(
                (500 * density).toInt(),
                resources.displayMetrics.widthPixels - (8 * density).toInt(),
            )
            dialog.window?.setLayout(dialogWidth, WindowManager.LayoutParams.WRAP_CONTENT)
        }
    }

    private fun updatePaymentControls() {
        discardStaleCreditCustomer()
        val selectedMode = payModes.getOrNull(b.paymode.selectedItemPosition) ?: "cash"
        val isSplit = selectedMode == "split"
        val isCredit = CreditSalePolicy.requiresCustomer(selectedMode)
        if (isCredit && selectedCustomerId == null && selectedSalePartyId != null &&
            !selectedSalePartyName.isNullOrBlank() && PosApi.customerLookupSessionId != null
        ) {
            selectedCustomerId = selectedSalePartyId
            selectedCustomerName = selectedSalePartyName
            selectedCustomerSessionId = PosApi.customerLookupSessionId
        }
        b.customerSelector.isVisible = isCredit
        b.customerSelector.isEnabled = !customerLookupLoading
        if (isCredit) {
            b.customerSelector.text = selectedCustomerName?.let { getString(R.string.credit_customer_selected, it) }
                ?: getString(R.string.credit_customer_select)
        }
        b.splitPayment.isVisible = isSplit
        if (isSplit) {
            val total = totalPaise(cart.values.toList(), priceMode, roundOff, registration, invoiceDiscountPaise)
            b.splitPayment.text = if (validSplitPayments(splitPayments, total)) {
                "Split payment set · ${formatMoney(total)}"
            } else {
                "Set split payment"
            }
        }
        val total = totalPaise(cart.values.toList(), priceMode, roundOff, registration, invoiceDiscountPaise)
        b.charge.isEnabled = (serverCatalogLoaded || localBootstrapReady) && cart.isNotEmpty() && cartScopeIsCurrent() &&
            (!isSplit || validSplitPayments(splitPayments, total)) &&
            CreditSalePolicy.validateCustomer(selectedMode, selectedCustomerId) == null
    }

    private fun clearCreditCustomer() {
        selectedCustomerId = null
        selectedCustomerName = null
        selectedCustomerSessionId = null
    }

    private fun captureCartScope() {
        cartCompanyId = PosApi.currentCompanyId
        cartSessionScopeId = PosApi.currentPosDraftScopeId
    }

    private fun clearCartScope() {
        cartCompanyId = null
        cartSessionScopeId = null
    }

    private fun clearCartScopeIfEmpty() {
        if (cart.isEmpty()) {
            clearCartScope()
            invoiceDiscountPaise = 0
            invalidatePaymentDraftForAmountChange()
        }
    }

    private fun cartScopeIsCurrent(): Boolean = CustomerLookupPolicy.isUnchangedScope(
        cartCompanyId,
        cartSessionScopeId,
        PosApi.currentCompanyId,
        PosApi.currentPosDraftScopeId,
    )

    private fun catalogRequestIsCurrent(companyId: String?, sessionId: String?): Boolean =
        CustomerLookupPolicy.isUnchangedScope(
            companyId,
            sessionId,
            PosApi.currentCompanyId,
            PosApi.currentSessionScopeId,
        )

    private fun discardStaleCreditCustomer() {
        if (!CustomerLookupPolicy.isCurrentSession(selectedCustomerSessionId, PosApi.customerLookupSessionId)) {
            clearCreditCustomer()
        }
    }

    private fun showCustomerLookupFailure(reason: CustomerLookupPolicy.Failure) {
        clearCreditCustomer()
        updatePaymentControls()
        toast(getString(when (reason) {
            CustomerLookupPolicy.Failure.SIGN_IN_REQUIRED -> R.string.credit_customer_signin
            CustomerLookupPolicy.Failure.FORBIDDEN -> R.string.credit_customer_forbidden
            CustomerLookupPolicy.Failure.UNAVAILABLE -> R.string.credit_customer_api_unavailable
            CustomerLookupPolicy.Failure.CONNECTION -> R.string.credit_customer_unavailable
        }))
    }

    private fun chooseCreditCustomer() {
        if (customerLookupLoading) return
        if (!PosApi.signedIn) {
            showCustomerLookupFailure(CustomerLookupPolicy.Failure.SIGN_IN_REQUIRED)
            return
        }
        if (PosApi.customerLookupSessionId == null) {
            showCustomerLookupFailure(CustomerLookupPolicy.Failure.FORBIDDEN)
            return
        }
        val cacheScope = PosApi.customerCacheScope
        if (cacheScope.isNullOrBlank()) {
            showCustomerLookupFailure(CustomerLookupPolicy.Failure.FORBIDDEN)
            return
        }
        customerLookupLoading = true
        updatePaymentControls()
        val cached = PosApi.cachedCustomers()
        if (cached is PosApi.CustomerLookupResult.Loaded && CustomerCachePolicy.canUse(
                cached.sessionId,
                PosApi.customerLookupSessionId,
                cached.customers.size,
            )) {
            customerLookupLoading = false
            updatePaymentControls()
            showCustomerChoices(cached)
            // Refresh in the background. The next opening of the picker sees
            // the newest successful server result without blocking offline use.
            lifecycleScope.launch(Dispatchers.IO) { refreshCustomerCache(cacheScope) }
            return
        }
        toast(getString(R.string.credit_customer_loading))
        lifecycleScope.launch {
            val roomCached = withContext(Dispatchers.IO) { dao.customers(cacheScope) }
            val currentLookup = PosApi.customerLookupSessionId
            if (roomCached.isNotEmpty() && CustomerLookupPolicy.isCurrentSession(
                    currentLookup,
                    PosApi.customerLookupSessionId,
                )) {
                customerLookupLoading = false
                updatePaymentControls()
                showCustomerChoices(
                    PosApi.CustomerLookupResult.Loaded(
                        roomCached.map(::customerFromEntity),
                        currentLookup!!,
                    )
                )
                // The cache is usable offline; refresh it without blocking the
                // selection dialog or changing the queued sale's party ID.
                launch(Dispatchers.IO) { refreshCustomerCache(cacheScope) }
                return@launch
            }
            val result = try {
                withContext(Dispatchers.IO) { refreshCustomerCache(cacheScope) }
            } finally {
                customerLookupLoading = false
                updatePaymentControls()
            }
            if (!CreditSalePolicy.requiresCustomer(payModes.getOrNull(b.paymode.selectedItemPosition) ?: "cash")) {
                return@launch
            }
            if (result is PosApi.CustomerLookupResult.Failed) {
                showCustomerLookupFailure(result.reason)
                return@launch
            }
            val loaded = result as PosApi.CustomerLookupResult.Loaded
            if (!CustomerLookupPolicy.isCurrentSession(loaded.sessionId, PosApi.customerLookupSessionId)) {
                showCustomerLookupFailure(CustomerLookupPolicy.Failure.SIGN_IN_REQUIRED)
                return@launch
            }
            val customers = loaded.customers
            if (customers.none { it.id == selectedCustomerId }) {
                clearCreditCustomer()
                updatePaymentControls()
            }
            if (customers.isEmpty()) {
                MaterialAlertDialogBuilder(this@MainActivity)
                    .setTitle(R.string.credit_customer_title)
                    .setMessage(R.string.credit_customer_empty)
                    .setPositiveButton(R.string.close, null)
                    .show()
                return@launch
            }
            showCustomerChoices(loaded)
        }
    }

    private fun customerFromEntity(row: CustomerEntity): PosApi.Customer =
        PosApi.Customer(row.id, row.code, row.name)

    private suspend fun refreshCustomerCache(scope: String): PosApi.CustomerLookupResult {
        val result = PosApi.fetchCustomers()
        if (result is PosApi.CustomerLookupResult.Loaded &&
            result.sessionId == PosApi.customerLookupSessionId &&
            scope == PosApi.customerCacheScope
        ) {
            dao.replaceCustomerCache(
                scope,
                result.customers.map { CustomerEntity(scope, it.id, it.code, it.name) },
            )
        }
        return result
    }

    private fun showCustomerChoices(loaded: PosApi.CustomerLookupResult.Loaded) {
        val customers = loaded.customers
        if (!CustomerLookupPolicy.isCurrentSession(loaded.sessionId, PosApi.customerLookupSessionId)) {
            showCustomerLookupFailure(CustomerLookupPolicy.Failure.SIGN_IN_REQUIRED)
            return
        }
        if (customers.none { it.id == selectedCustomerId }) {
            clearCreditCustomer()
            updatePaymentControls()
        }
        val labels = customers.map { masterRecordName(it.name) }.toTypedArray()
        val selected = customers.indexOfFirst { it.id == selectedCustomerId }
        MaterialAlertDialogBuilder(this@MainActivity)
            .setTitle(R.string.credit_customer_title)
            .setSingleChoiceItems(labels, selected) { dialog, which ->
                dialog.dismiss()
                if (!CustomerLookupPolicy.isCurrentSession(loaded.sessionId, PosApi.customerLookupSessionId)) {
                    showCustomerLookupFailure(CustomerLookupPolicy.Failure.SIGN_IN_REQUIRED)
                    return@setSingleChoiceItems
                }
                if (!CreditSalePolicy.requiresCustomer(payModes.getOrNull(b.paymode.selectedItemPosition) ?: "cash")) {
                    return@setSingleChoiceItems
                }
                val party = customers[which]
                selectedCustomerId = party.id
                selectedCustomerName = masterRecordName(party.name)
                selectedCustomerSessionId = loaded.sessionId
                selectedSalePartyId = party.id
                selectedSalePartyName = masterRecordName(party.name)
                updatePartySelector()
                updatePaymentControls()
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun showChequeDetailsDialog() {
        val number = EditText(this).apply {
            hint = getString(R.string.pos_cheque_number)
            inputType = InputType.TYPE_CLASS_NUMBER
            setSingleLine(true)
        }
        val bank = EditText(this).apply { hint = getString(R.string.pos_cheque_bank); setSingleLine(true) }
        val date = EditText(this).apply {
            hint = getString(R.string.pos_cheque_date)
            setSingleLine(true)
            setText(SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()))
        }
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 8, 48, 0)
            addView(number)
            addView(bank)
            addView(date)
        }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.pos_cheque_dialog_title)
            .setMessage(R.string.pos_cheque_secure_hint)
            .setView(form)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.action_continue, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val instrumentNumber = number.text?.toString()?.trim().orEmpty()
                val bankName = bank.text?.toString()?.trim().orEmpty()
                val chequeDate = date.text?.toString()?.trim().orEmpty()
                if (!instrumentNumber.matches(Regex("[0-9]{1,20}"))) {
                    number.error = getString(R.string.pos_cheque_error_number)
                    return@setOnClickListener
                }
                if (bankName.isBlank() || bankName.length > 100 || bankName.any { it.code < 32 || it.code == 127 }) {
                    bank.error = getString(R.string.pos_cheque_error_bank)
                    return@setOnClickListener
                }
                val parsed = runCatching {
                    val parser = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { isLenient = false }
                    parser.parse(chequeDate)?.let { parser.format(it) == chequeDate } == true
                }.getOrDefault(false)
                if (!parsed) { date.error = getString(R.string.pos_cheque_error_date); return@setOnClickListener }
                pendingChequeDetails = JSONObject()
                    .put("instrument_number", instrumentNumber)
                    .put("bank_name", bankName)
                    .put("instrument_date", chequeDate)
                dialog.dismiss()
                charge()
            }
        }
        dialog.show()
    }

    private fun configureSplitPayment() {
        if (cart.isEmpty()) return
        val total = totalPaise(cart.values.toList(), priceMode, roundOff, registration, invoiceDiscountPaise)
        val fields = SINGLE_PAYMENT_MODES.associateWith { mode ->
            EditText(this).apply {
                hint = getString(R.string.pos_payment_mode_amount_hint, displayName(mode))
                inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
                gravity = Gravity.CENTER_VERTICAL
                setSingleLine(true)
                splitPayments.firstOrNull { it.paymentMode == mode }?.amountPaise?.let {
                    setText(IndianNumberPolicy.amountFromPaise(it.toLong()))
                    setSelection(text?.length ?: 0)
                }
            }
        }
        val balance = TextView(this).apply {
            setPadding(0, 16, 0, 8)
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 0, 48, 0)
            addView(balance, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ))
            fields.values.forEach { field ->
                addView(field, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ))
            }
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(content)
        }

        fun evaluate(): SplitPaymentEvaluation = evaluateSplitPaymentAmounts(
            fields.map { (mode, field) -> mode to field.text?.toString().orEmpty() },
            total,
        )

        fun renderBalance() {
            val evaluation = evaluate()
            fields.forEach { (mode, field) ->
                field.error = if (evaluation.invalidMode == mode) {
                    getString(R.string.split_payment_invalid_amount)
                } else null
            }
            balance.text = when {
                evaluation.invalidMode != null -> getString(R.string.split_payment_fix_amount)
                evaluation.remainingPaise > 0L -> getString(
                    R.string.split_payment_remaining,
                    formatMoney(evaluation.remainingPaise),
                )
                evaluation.remainingPaise < 0L -> getString(
                    R.string.split_payment_over,
                    formatMoney(-evaluation.remainingPaise),
                )
                else -> getString(R.string.split_payment_exact)
            }
        }
        fields.values.forEach { it.doAfterTextChanged { renderBalance() } }

        val dialog = MaterialAlertDialogBuilder(this)
        .setTitle(getString(R.string.pos_split_payment_title, formatMoney(total)))
        .setMessage(R.string.pos_split_payment_message)
            .setView(scroll)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.action_apply, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val evaluation = evaluate()
                if (evaluation.invalidMode != null ||
                    !validSplitPayments(evaluation.payments, total)
                ) {
                    renderBalance()
                    return@setOnClickListener
                }
                splitPayments = evaluation.payments
                updatePaymentControls()
                dialog.dismiss()
            }
        }
        dialog.show()
        renderBalance()
    }

    // -----------------------------------------------------------------------
    // Bill
    // -----------------------------------------------------------------------

    /** Reprint the immutable Room invoice snapshot first, then fall back to legacy server bills. */
    private fun bill(share: Boolean) {
        val ref = lastRef ?: return toast(getString(R.string.home_no_sale_to_print))
        billForRef(ref, share)
    }

    private fun showLocalInvoiceHistory() {
        val scope = PosApi.currentCompanyId?.takeIf(String::isNotBlank)
            ?: return toast(getString(R.string.pos_invoice_history_unavailable))
        lifecycleScope.launch {
            val rows = try {
                withContext(Dispatchers.IO) {
                    PosDb.get(this@MainActivity).dao().recentLocalSaleDocuments(scope, LOCAL_HISTORY_LIMIT)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return@launch toast(getString(R.string.pos_invoice_history_load_failed))
            }
            if (rows.isEmpty()) return@launch toast(getString(R.string.pos_invoice_history_empty))
            val labels = rows.map { row ->
                "${row.documentNumber} · ${row.businessDate} · ${LocalInvoiceHistoryPolicy.formatAmount(row.totalPaise)}"
            }.toTypedArray()
            MaterialAlertDialogBuilder(this@MainActivity)
                .setTitle(R.string.pos_invoice_history_title)
                .setItems(labels) { _, index -> billForRef(rows[index].clientRef, share = false) }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    private fun billForRef(ref: String, share: Boolean) {
        val format = formats[b.format.selectedItemPosition]

        lifecycleScope.launch {
            val localRecord = withContext(Dispatchers.IO) {
                val scope = PosApi.currentCompanyId ?: return@withContext null
                PosDb.get(this@MainActivity).dao().localSaleDocument(scope, ref)
            }
            if (localRecord != null) {
                val localBill = try {
                    val scope = localRecord.scope
                    val shop = withContext(Dispatchers.IO) {
                        PosDb.get(this@MainActivity).dao().localShopSnapshot(scope)
                    } ?: error("Local invoice settings are unavailable")
                    val snapshot = LocalSaleBillSnapshotPolicy.decode(localRecord, shop.settingsJson, format)
                    LocalSaleBillRenderer.render(snapshot.document, snapshot.settings)
                } catch (e: Exception) {
                    toast(e.message ?: "Could not render the saved local invoice")
                    return@launch
                }
                lastInvoiceNo = localRecord.documentNumber
                presentBill(localBill, localRecord.documentNumber, share)
                return@launch
            }

            val bill = SuspendFallbackPolicy.capture { PosApi.fetchBill(ref, format) }.getOrNull()

            if (bill == null) {
                toast(
                    if (dao.pendingCount() > 0)
                        "Bill needs the server — this sale hasn't synced yet"
                    else "Could not fetch the bill"
                )
                return@launch
            }

            // Remember the number so a reprint or share names the file after the
            // invoice rather than "draft".
            lastInvoiceNo = bill.invoiceNo
            presentBill(bill.html, bill.invoiceNo, share)
        }
    }

    private fun presentBill(html: String, invoiceNo: String?, share: Boolean) {
        if (share && (PosApi.cachedShopForCurrentScope()?.shareTransactionAs ?: shareTransactionAs) == "text") {
            BillPrinter.shareText(this@MainActivity, html, invoiceNo)
        } else if (share) BillPrinter.share(this@MainActivity, html, invoiceNo)
        else if (invoicePreviewEnabled) showInvoicePreview(html, invoiceNo)
        else BillPrinter.print(this@MainActivity, html, invoiceNo ?: "Bill")
    }

    /** Full-screen, offline-rendered invoice preview before handing the bill to Android Print. */
    private fun showInvoicePreview(html: String, invoiceNo: String?) {
        val dialog = android.app.Dialog(this)
        val root = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setBackgroundColor(androidx.core.content.ContextCompat.getColor(this@MainActivity, R.color.color_surface_base))
        }
        val actions = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            val density = resources.displayMetrics.density
            setPadding((16 * density).toInt(), (10 * density).toInt(), (16 * density).toInt(), (10 * density).toInt())
        }
        actions.addView(android.widget.TextView(this).apply {
            text = invoiceNo?.let { "Invoice $it" } ?: getString(R.string.home_bill_title)
            setTextAppearance(R.style.TextAppearance_Hisab_SectionTitle)
        }, android.widget.LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val preview = android.webkit.WebView(this).apply {
            settings.javaScriptEnabled = false
            webViewClient = object : android.webkit.WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: android.webkit.WebView?, request: android.webkit.WebResourceRequest?,
                ): Boolean = true
            }
        }
        actions.addView(android.widget.Button(this).apply {
            setText(R.string.close)
            setOnClickListener { dialog.dismiss() }
        })
        actions.addView(android.widget.Button(this).apply {
            setText(R.string.pos_print_bill_action)
            setOnClickListener {
                dialog.dismiss()
                BillPrinter.print(this@MainActivity, html, invoiceNo ?: "Bill")
            }
        })
        root.addView(actions)
        root.addView(preview, android.widget.LinearLayout.LayoutParams(
            android.view.ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f,
        ))
        dialog.setContentView(root)
        dialog.setOnShowListener {
            dialog.window?.setLayout(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
        dialog.setOnDismissListener { preview.destroy() }
        dialog.show()
        dialog.window?.setLayout(
            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
        )
        preview.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
    }

    override fun onResume() {
        super.onResume()
        if (pendingGeoPermissionFlow && PartyGeofenceManager.hasForegroundLocation(this) && PartyGeofenceManager.hasBackgroundLocation(this)) {
            pendingGeoPermissionFlow = false
            val scope = PartyGeofenceManager.currentScope()
            if (scope != null && android.os.Build.VERSION.SDK_INT >= 33 && !PartyGeofenceManager.hasNotificationPermission(this)) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_GEOFENCE_NOTIFICATIONS)
            } else if (scope != null) activateGeofenceShift(scope)
        }
        inactivityLock.onResume()
        lifecycleScope.launch(Dispatchers.IO) { PosApi.refreshSessionOnForeground() }
        updatePaymentControls()
        // Sync may have finished while backgrounded; refresh the counts.
        lifecycleScope.launch { refreshSyncStatus() }

        // Also re-read the catalog and the shop settings. A till stays open all
        // day, and the pricing mode, rounding rule or registration can change
        // mid-shift — with stale values the counter quotes one figure while the
        // server records and prints another. Skipped when a cart is open so a
        // sale in progress is never repriced under the cashier.
        if (cart.isEmpty()) loadCatalog()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(EXTRA_START_WITH_PARTY_PICKER, false)) {
            val ids = intent.getIntArrayExtra(EXTRA_NEARBY_PARTY_IDS)?.toSet().orEmpty()
            pendingNearbyPartyIds = ids
            intent.removeExtra(EXTRA_START_WITH_PARTY_PICKER)
            intent.removeExtra(EXTRA_NEARBY_PARTY_IDS)
            if (cart.isEmpty()) b.root.post { updatePartySelector() }
        }
    }

    override fun onPause() {
        inactivityLock.onPause()
        super.onPause()
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        inactivityLock.onUserInteraction()
    }

    override fun onDestroy() {
        inactivityLock.onDestroy()
        super.onDestroy()
    }

    /**
     * Rejected sales are the one thing here that needs a human, so they take
     * priority over the pending count in the status line.
     */
    private suspend fun refreshSyncStatus() {
        val failed = dao.failedCount()
        val pending = dao.pendingCount()
        when {
            failed > 0 -> {
                b.syncStatus.text = getString(R.string.pos_queue_rejected, failed)
                b.syncStatus.setTextColor(ContextCompat.getColor(this@MainActivity, R.color.color_text_primary))
            }
            pending > 0 -> {
                b.syncStatus.text = getString(R.string.pos_queue_pending, pending)
                b.syncStatus.setTextColor(ContextCompat.getColor(this@MainActivity, R.color.color_pending))
            }
            else -> {
                b.syncStatus.setText(R.string.pos_queue_clear)
                b.syncStatus.setTextColor(ContextCompat.getColor(this@MainActivity, R.color.color_text_secondary))
            }
        }
    }

    /**
     * Theme changes recreate the Activity. Save the cart as a private snapshot,
     * including displayed prices and tax metadata, rather than reconstructing it
     * from a potentially refreshed server catalog.
     */
    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(KEY_CATEGORY, selectedCategory)
        val paymentDraft = paymentDraftSnapshot(
            payModes.getOrNull(b.paymode.selectedItemPosition) ?: "cash",
            splitPayments,
        )
        outState.putString(KEY_PAYMENT_MODE, paymentDraft.selectedMode)
        outState.putStringArrayList(KEY_PAYMENT_MODES, ArrayList(paymentDraft.paymentModes))
        outState.putIntegerArrayList(KEY_PAYMENT_AMOUNTS, ArrayList(paymentDraft.amountsPaise))
        outState.putInt(KEY_CUSTOMER_ID, selectedCustomerId ?: 0)
        outState.putString(KEY_CUSTOMER_NAME, selectedCustomerName)
        outState.putString(KEY_CUSTOMER_SESSION, selectedCustomerSessionId)
        outState.putInt(KEY_SALE_PARTY_ID, selectedSalePartyId ?: 0)
        outState.putString(KEY_SALE_PARTY_NAME, selectedSalePartyName)
        outState.putIntArray(KEY_NEARBY_PARTY_IDS, pendingNearbyPartyIds.toIntArray())
        outState.putString(KEY_CART, cartSnapshot())
        outState.putString(KEY_CART_COMPANY, cartCompanyId)
        outState.putString(KEY_CART_SESSION, cartSessionScopeId)
        outState.putInt(KEY_ADD_QUANTITY, nextAddQuantity)
        outState.putBoolean(KEY_REVIEWING_SALE, isReviewingSale)
        outState.putString(KEY_PENDING_UPI_CLIENT_REF, pendingUpiClientRef)
        outState.putString(KEY_PENDING_UPI_FINGERPRINT, pendingUpiFingerprint)
        outState.putInt(KEY_INVOICE_DISCOUNT, invoiceDiscountPaise)
        outState.putString(KEY_PRICE_MODE, priceMode)
        outState.putBoolean(KEY_ROUND_OFF, roundOff)
        outState.putString(KEY_REGISTRATION, registration)
        outState.putString(KEY_LAST_REF, lastRef)
        outState.putString(KEY_LAST_INVOICE, lastInvoiceNo)
        super.onSaveInstanceState(outState)
    }

    private fun restoreState(state: Bundle?): String {
        if (state == null) return "cash"
        pendingNearbyPartyIds = state.getIntArray(KEY_NEARBY_PARTY_IDS)?.toSet().orEmpty()
        priceMode = state.getString(KEY_PRICE_MODE, priceMode)
        roundOff = state.getBoolean(KEY_ROUND_OFF, roundOff)
        registration = state.getString(KEY_REGISTRATION, registration)
        lastRef = state.getString(KEY_LAST_REF)
        lastInvoiceNo = state.getString(KEY_LAST_INVOICE)
        state.getString(KEY_CART)?.let(::restoreCart)
        if (cart.isNotEmpty()) {
            cartCompanyId = state.getString(KEY_CART_COMPANY)
            cartSessionScopeId = state.getString(KEY_CART_SESSION)
        }
        pendingUpiClientRef = state.getString(KEY_PENDING_UPI_CLIENT_REF)
        pendingUpiFingerprint = state.getString(KEY_PENDING_UPI_FINGERPRINT)
        invoiceDiscountPaise = state.getInt(KEY_INVOICE_DISCOUNT, 0).coerceAtLeast(0)
        val paymentDraft = restorePaymentDraft(
            selectedMode = state.getString(KEY_PAYMENT_MODE),
            paymentModes = state.getStringArrayList(KEY_PAYMENT_MODES),
            amountsPaise = state.getIntegerArrayList(KEY_PAYMENT_AMOUNTS),
            totalPaise = totalPaise(cart.values.toList(), priceMode, roundOff, registration, invoiceDiscountPaise),
        )
        splitPayments = paymentDraft.payments
        selectedCustomerId = state.getInt(KEY_CUSTOMER_ID, 0).takeIf { it > 0 }
        selectedCustomerName = state.getString(KEY_CUSTOMER_NAME)
            ?.takeIf { selectedCustomerId != null }
            ?.let(::displayName)
        selectedCustomerSessionId = state.getString(KEY_CUSTOMER_SESSION)
        selectedSalePartyId = state.getInt(KEY_SALE_PARTY_ID, 0).takeIf { it > 0 }
        selectedSalePartyName = state.getString(KEY_SALE_PARTY_NAME).takeIf { selectedSalePartyId != null }
        discardStaleCreditCustomer()
        if (!CreditSalePolicy.requiresCustomer(paymentDraft.selectedMode)) {
            clearCreditCustomer()
        }
        return paymentDraft.selectedMode
    }

    private fun cartSnapshot(): String {
        val array = JSONArray()
        cart.values.forEach { line ->
            val product = line.product
            array.put(
                JSONObject()
                    .put("id", product.id)
                    .put("name", product.name)
                    .put("price_paise", product.pricePaise)
                    .put("qty", line.qty)
                    .put("free_qty", line.freeQty)
                    .put("discount_paise", line.lineDiscountPaise)
                    .put("display_count", line.displayCount ?: JSONObject.NULL)
                    .put("count_label", line.countLabel ?: JSONObject.NULL)
                    .put("stock", product.stockMilli?.let { StockQuantityPolicy.decimalText(it) } ?: JSONObject.NULL)
                    .put("kind", product.kind)
                    .put("tax_code", product.taxCode)
                    .put("gst_rate_bps", product.gstRateBps)
                    .put("unit", product.unit)
                    .put("price_mode", product.priceMode ?: JSONObject.NULL)
                    .put("code", product.code ?: JSONObject.NULL)
                    .put("barcode", product.barcode ?: JSONObject.NULL)
                    .put("category", product.category)
                    .put("image_key", product.imageKey ?: JSONObject.NULL)
            )
        }
        return array.toString()
    }

    private fun restoreCart(snapshot: String) {
        runCatching {
            val array = JSONArray(snapshot)
            repeat(array.length()) { index ->
                val item = array.getJSONObject(index)
                val qty = item.optInt("qty", 0)
                if (qty < 1) return@repeat
                val product = ProductEntity(
                    id = item.getString("id"),
                    name = item.getString("name"),
                    pricePaise = item.getInt("price_paise"),
                    stockMilli = if (item.isNull("stock")) null else
                        StockQuantityPolicy.parseMilli(item.get("stock").toString()),
                    kind = item.optString("kind", "good"),
                    taxCode = item.optString("tax_code", ""),
                    gstRateBps = item.optInt("gst_rate_bps", 0),
                    unit = item.optString("unit", "PCS"),
                    priceMode = item.optNullableString("price_mode"),
                    code = item.optNullableString("code"),
                    barcode = item.optNullableString("barcode"),
                    category = item.optString("category", "general"),
                    imageKey = item.optNullableString("image_key"),
                )
                cart[product.id] = CartLine(
                    product = product,
                    qty = qty,
                    displayCount = item.optNullableString("display_count"),
                    countLabel = item.optNullableString("count_label"),
                    lineDiscountPaise = item.optInt("discount_paise", 0).coerceAtLeast(0),
                    freeQty = item.optInt("free_qty", 0).coerceAtLeast(0),
                )
            }
        }.onFailure {
            // A malformed framework state must never block the till from opening.
            cart.clear()
        }
    }

    private fun JSONObject.optNullableString(key: String): String? =
        if (isNull(key)) null else optString(key).ifBlank { null }

    companion object {
        const val EXTRA_OPEN_SALES_QUEUE = "com.hisab.pos.extra.OPEN_SALES_QUEUE"
        const val EXTRA_START_WITH_PARTY_PICKER = "com.hisab.pos.extra.START_WITH_PARTY_PICKER"
        const val EXTRA_NEARBY_PARTY_IDS = "com.hisab.pos.extra.NEARBY_PARTY_IDS"
        const val EXTRA_SELECTED_PARTY_ID = "com.hisab.pos.extra.SELECTED_PARTY_ID"
        const val EXTRA_SELECTED_PARTY_NAME = "com.hisab.pos.extra.SELECTED_PARTY_NAME"
        const val EXTRA_START_CREDIT_SALE = "com.hisab.pos.extra.START_CREDIT_SALE"
        private const val REQUEST_GEOFENCE_FOREGROUND = 7317
        private const val REQUEST_GEOFENCE_BACKGROUND = 7318
        private const val REQUEST_GEOFENCE_NOTIFICATIONS = 7319
        private const val LOCAL_HISTORY_LIMIT = 100
        private const val ALL_CATEGORIES = "__all_categories__"
        private const val KEY_CATEGORY = "selected_category"
        private const val KEY_PAYMENT_MODE = "payment_mode"
        private const val KEY_PAYMENT_MODES = "payment_modes"
        private const val KEY_PAYMENT_AMOUNTS = "payment_amounts_paise"
        private const val KEY_CUSTOMER_ID = "credit_customer_id"
        private const val KEY_CUSTOMER_NAME = "credit_customer_name"
        private const val KEY_CUSTOMER_SESSION = "credit_customer_login_scope"
        private const val KEY_SALE_PARTY_ID = "sale_party_id"
        private const val KEY_SALE_PARTY_NAME = "sale_party_name"
        private const val KEY_NEARBY_PARTY_IDS = "nearby_party_ids"
        private const val KEY_CART = "cart_snapshot"
        private const val KEY_CART_COMPANY = "cart_company_scope"
        private const val KEY_CART_SESSION = "cart_session_scope"
        private const val KEY_ADD_QUANTITY = "next_add_quantity"
        private const val KEY_REVIEWING_SALE = "reviewing_sale"
        private const val KEY_PENDING_UPI_CLIENT_REF = "pending_upi_client_ref"
        private const val KEY_INVOICE_DISCOUNT = "invoice_discount_paise"
        private const val KEY_PENDING_UPI_FINGERPRINT = "pending_upi_fingerprint"
        private const val KEY_PRICE_MODE = "cart_price_mode"
        private const val KEY_ROUND_OFF = "cart_round_off"
        private const val KEY_REGISTRATION = "cart_registration"
        private const val KEY_LAST_REF = "last_sale_ref"
        private const val KEY_LAST_INVOICE = "last_invoice_no"
    }
}
