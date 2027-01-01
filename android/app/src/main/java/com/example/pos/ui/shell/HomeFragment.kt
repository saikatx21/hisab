package com.example.pos.ui.shell

import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.isGone
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import androidx.room.withTransaction
import com.example.pos.R
import com.example.pos.data.CachedPartyEntity
import com.example.pos.data.LocalLedgerVoucherEntity
import com.example.pos.data.PosDb
import com.example.pos.data.ReportSnapshotStore
import com.example.pos.ledger.VoucherReferenceDisplayPolicy
import com.example.pos.net.PosApi
import com.example.pos.party.CustomerLookupPolicy
import com.example.pos.payment.SINGLE_PAYMENT_MODES
import com.example.pos.ui.IndianDatePolicy
import com.example.pos.ui.IndianNumberPolicy
import com.example.pos.ui.displayName
import com.example.pos.ui.masterRecordName
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/** Home workbench with swipeable transaction and party views backed by saved company data. */
class HomeFragment : BindingFragment<com.example.pos.databinding.FragmentHomeBinding>(
    com.example.pos.databinding.FragmentHomeBinding::inflate,
) {
    private data class Transaction(
        val kind: String,
        val number: String,
        val businessDate: String,
        val date: String,
        val mode: String,
        val totalPaise: Long,
        val outstandingPaise: Long?,
        val invoiceStatus: String?,
        val orderStatus: String?,
        val saleRef: String?,
        val partyId: Int?,
        val partyName: String?,
        val paymentStatus: String? = null,
        val purchaseStatus: String? = null,
        val secondaryText: String? = null,
    )
    private data class HomeLocalVoucher(
        val voucher: LocalLedgerVoucherEntity,
        val partyId: Int?,
        val partyName: String,
        val mode: String,
    )
    private data class QuickLink(val icon: Int, val label: Int, val action: () -> Unit)

    private var transactions: List<Transaction> = emptyList()
    private var parties: List<PosApi.Party> = emptyList()
    private var balances: Map<Int, Long> = emptyMap()
    private var transactionLoadFailed = false
    private var partyLoadFailed = false
    private var balancesAvailable = false
    private var homeCacheScope: String? = null
    private var activeTab = R.id.home_tab_transactions
    private var filter = 0
    private var loadGeneration = 0L
    private var resettingSearchForTabChange = false
    private var partyStatementPickerShowing = false
    private val transactionSourceArrays = listOf(
        listOf("documents"),
        listOf("transactions"),
        listOf("invoices", "purchases", "transactions"),
        listOf("orders"),
        listOf("purchases"),
        listOf("transactions"),
        listOf("transactions"),
    )

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        b.homePageTitle.isGone = true
        configurePullToRefresh(b.homeRefresh) { loadHomeData() }
        activeTab = savedInstanceState?.getInt(KEY_ACTIVE_TAB)
            ?.takeIf { it == R.id.home_tab_transactions || it == R.id.home_tab_parties }
            ?: R.id.home_tab_transactions
        b.homeTabs.check(activeTab)
        updateSectionControls()
        b.root.onHorizontalSwipe = { towardParties ->
            b.homeTabs.check(if (towardParties) R.id.home_tab_parties else R.id.home_tab_transactions)
        }
        b.homeFab.setOnClickListener {
            when (AddTransactionMenuPolicy.primaryCta(activeTab == R.id.home_tab_parties)) {
                AddTransactionMenuPolicy.PrimaryCta.ADD_PARTY -> shell.openParties(create = true)
                AddTransactionMenuPolicy.PrimaryCta.START_SALE -> shell.navigateTo(ShellDestination.SELL)
            }
        }
        b.homeSearch.setText("")
        b.homeSearch.doAfterTextChanged {
            if (!resettingSearchForTabChange) renderContent()
        }
        b.homeFilter.setOnClickListener { showFilter() }
        b.homeTabs.addOnButtonCheckedListener { _, checkedId, checked ->
            if (!checked) return@addOnButtonCheckedListener
            activeTab = checkedId
            filter = 0
            resettingSearchForTabChange = true
            b.homeSearch.setText("")
            resettingSearchForTabChange = false
            updateSectionControls()
            renderContent(animateTabTransition = true)
        }
        b.homeActivity.removeAllViews()
        Sections.loading(
            b.homeActivity,
            getString(R.string.loading_title),
            getString(R.string.home_transactions_unavailable),
        )
        renderQuickLinks()
        renderContent()
    }

    override fun onResume() {
        super.onResume()
        loadHomeData()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(KEY_ACTIVE_TAB, activeTab)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroyView() {
        loadGeneration++
        partyStatementPickerShowing = false
        super.onDestroyView()
    }

    private fun loadHomeData() {
        val request = ++loadGeneration
        val cacheScope = PosApi.customerCacheScope
        if (homeCacheScope != cacheScope) {
            homeCacheScope = cacheScope
            transactions = emptyList()
            parties = emptyList()
            balances = emptyMap()
            balancesAvailable = false
            transactionLoadFailed = false
            partyLoadFailed = false
            renderContent()
        }
        val firstDay = Calendar.getInstance().apply {
            set(Calendar.DAY_OF_MONTH, 1)
        }.let(::dateKey)
        val today = dateKey(Calendar.getInstance())
        val salesPath = "/reports/sales-register?from=$firstDay&to=$today"
        val gstTransactionsPath = "/reports/gst-transactions?from=$firstDay&to=$today&limit=100&offset=0"
        val invoiceBalancesPath = "/reports/party-invoice-balances?from=$firstDay&to=$today&as_of=$today"
        val openOrdersPath = "/reports/order-transactions?status=open&limit=100&offset=0"
        val legacyOpenOrdersPath = "/reports/order-transactions?type=sale&status=open&limit=100&offset=0"
        val purchasesPath = "/reports/purchase-register?from=$firstDay&to=$today"
        val expenseTransactionsPath = "/reports/expense-transactions?from=$firstDay&to=$today&limit=100&offset=0"
        val otherIncomeTransactionsPath = "/reports/other-income-transactions?from=$firstDay&to=$today&limit=100&offset=0"
        val customerBalancePath = "/reports/party-balances?party_type=customer"
        val supplierBalancePath = "/reports/party-balances?party_type=supplier"
        viewLifecycleOwner.lifecycleScope.launch {
            var cachedSalesJson: String? = null
            var cachedGstTransactionsJson: String? = null
            var cachedInvoiceBalancesJson: String? = null
            var cachedOpenOrdersJson: String? = null
            var cachedPurchasesJson: String? = null
            var cachedExpenseTransactionsJson: String? = null
            var cachedOtherIncomeTransactionsJson: String? = null
            var cachedCustomerBalances: Map<Int, Long>? = null
            var cachedCustomerBalancesAtMillis: Long? = null
            var cachedSupplierBalances: Map<Int, Long>? = null
            try {
                val context = requireContext().applicationContext
                if (cacheScope != null && PosApi.signedIn && PosApi.isAdmin) {
                    val cached = SuspendFallbackPolicy.capture {
                        withContext(Dispatchers.IO) {
                            val dao = PosDb.get(context).dao()
                            val customerBalanceSnapshot = dao.reportSnapshot(cacheScope, customerBalancePath)
                            val supplierBalanceSnapshot = dao.reportSnapshot(cacheScope, supplierBalancePath)
                            CachedHomeData(
                                parties = dao.companyParties(cacheScope).map(::partyFromCache),
                                sales = dao.reportSnapshot(cacheScope, salesPath)?.payload,
                                gstTransactions = dao.reportSnapshot(cacheScope, gstTransactionsPath)?.payload,
                                invoiceBalances = dao.reportSnapshot(cacheScope, invoiceBalancesPath)?.payload,
                                openOrders = dao.reportSnapshot(cacheScope, openOrdersPath)?.payload
                                    ?: dao.reportSnapshot(cacheScope, legacyOpenOrdersPath)?.payload,
                                purchases = dao.reportSnapshot(cacheScope, purchasesPath)?.payload,
                                expenses = dao.reportSnapshot(cacheScope, expenseTransactionsPath)?.payload,
                                otherIncome = dao.reportSnapshot(cacheScope, otherIncomeTransactionsPath)?.payload,
                                customers = customerBalanceSnapshot?.payload,
                                suppliers = supplierBalanceSnapshot?.payload,
                                customerBalancesAtMillis = customerBalanceSnapshot?.cachedAtMillis,
                            )
                        }
                    }.getOrNull()
                    cachedSalesJson = cached?.sales
                    cachedGstTransactionsJson = cached?.gstTransactions
                    cachedInvoiceBalancesJson = cached?.invoiceBalances
                    cachedOpenOrdersJson = cached?.openOrders
                    cachedPurchasesJson = cached?.purchases
                    cachedExpenseTransactionsJson = cached?.expenses
                    cachedOtherIncomeTransactionsJson = cached?.otherIncome
                    cachedCustomerBalances = parsePartyBalances(cached?.customers)
                    cachedSupplierBalances = parsePartyBalances(cached?.suppliers)
                    cachedCustomerBalancesAtMillis = cached?.customerBalancesAtMillis
                    if (cached != null && isAdded && request == loadGeneration && cacheScope == PosApi.customerCacheScope) {
                        if (cached.parties.isNotEmpty()) parties = cached.parties
                        val cachedSources = listOf(
                            cachedSalesJson,
                            cachedGstTransactionsJson,
                            cachedInvoiceBalancesJson,
                            cachedOpenOrdersJson,
                            cachedPurchasesJson,
                            cachedExpenseTransactionsJson,
                            cachedOtherIncomeTransactionsJson,
                        )
                        val cachedOrigins = HomeTransactionSourcePolicy.resolve(
                            cachedSources.mapIndexed { index, raw ->
                                HomeTransactionSourcePolicy.Availability(
                                    freshValid = false,
                                    cachedValid = hasReportArrays(raw, transactionSourceArrays[index]),
                                )
                            },
                        ).origins
                        val usableCachedSources = cachedSources.mapIndexed { index, raw ->
                            raw.takeIf { cachedOrigins[index] == HomeTransactionSourcePolicy.Origin.CACHE }
                        }
                        if (usableCachedSources[0] != null || usableCachedSources[1] != null) {
                            val cachedTransactionState = HomeTransactionLoadPolicy.resolve(
                                parsedTransactions = parseTransactions(
                                    usableCachedSources[0],
                                    parseInvoiceBalances(usableCachedSources[2]),
                                    usableCachedSources[3],
                                    usableCachedSources[2],
                                    usableCachedSources[4],
                                    usableCachedSources[5],
                                    usableCachedSources[6],
                                    usableCachedSources[1],
                                ),
                                previousTransactions = transactions,
                                showFailureOnInvalidPayload = PosApi.signedIn && PosApi.isAdmin && cachedSalesJson != null,
                            )
                            transactions = cachedTransactionState.transactions
                            transactionLoadFailed = cachedTransactionState.failed
                        }
                        val cachedBalanceSnapshot = HomePartyBalanceCachePolicy.select(
                            freshCustomers = null,
                            freshSuppliers = null,
                            cachedCustomers = cachedCustomerBalances,
                            cachedSuppliers = cachedSupplierBalances,
                        )
                        cachedBalanceSnapshot?.let {
                            balances = it.byPartyId
                            balancesAvailable = true
                        }
                        partyLoadFailed = false
                        renderContent()
                    }
                }
                if (cacheScope != null && PosApi.signedIn && PosApi.isAdmin) {
                    val local = withContext(Dispatchers.IO) {
                        val dao = PosDb.get(context).dao()
                        val localParties = dao.companyParties(cacheScope).map(::partyFromCache)
                        val vouchers = listOf("sale", "credit_note", "expense", "other_income", "party_receipt", "party_payment", "journal")
                            .flatMap { type -> dao.recentLocalLedgerVouchers(cacheScope, type, 100) }
                            .sortedWith(compareByDescending<LocalLedgerVoucherEntity> { it.date }
                                .thenByDescending { it.postedAtMillis }
                                .thenByDescending { it.clientRef })
                            .take(100)
                        // Use the payment selector's order for display without reordering journal lines.
                        fun splitLabel(modes: List<String>) =
                            modes.sortedBy { SINGLE_PAYMENT_MODES.indexOf(it) }.joinToString(" + ")

                        val sources = vouchers.map { voucher ->
                            when (voucher.type) {
                                "sale" -> {
                                    val sale = dao.localSaleDocument(cacheScope, voucher.clientRef)
                                    HomeLocalVoucher(
                                        voucher,
                                        sale?.partyId?.toIntOrNull()?.takeIf { it > 0 },
                                        "",
                                        sale?.paymentMode.orEmpty(),
                                    )
                                }
                                "credit_note" -> {
                                    val note = dao.localCreditNote(cacheScope, voucher.clientRef)
                                    val sale = note?.let { dao.localSaleDocument(cacheScope, it.originalSaleClientRef) }
                                    HomeLocalVoucher(voucher, sale?.partyId?.toIntOrNull()?.takeIf { it > 0 }, "", "")
                                }
                                "party_receipt" -> {
                                    val receipt = dao.localCustomerReceipt(cacheScope, voucher.clientRef)
                                    val settlements = if (receipt?.mode == "split") {
                                        splitLabel(dao.localCustomerReceiptSettlements(cacheScope, voucher.clientRef).map { it.mode })
                                    } else ""
                                    HomeLocalVoucher(
                                        voucher, receipt?.partyId, receipt?.partyName.orEmpty(),
                                        settlements.ifBlank { receipt?.mode.orEmpty() },
                                    )
                                }
                                "party_payment" -> {
                                    val payment = dao.localSupplierAdvancePayment(cacheScope, voucher.clientRef)
                                    val settlements = if (payment?.mode == "split") {
                                        splitLabel(dao.localSupplierAdvanceSettlements(cacheScope, voucher.clientRef).map { it.mode })
                                    } else ""
                                    HomeLocalVoucher(
                                        voucher, payment?.partyId, payment?.partyName.orEmpty(),
                                        settlements.ifBlank { payment?.mode.orEmpty() },
                                    )
                                }
                                else -> HomeLocalVoucher(voucher, null, "", "")
                            }
                        }
                        Triple(localParties, sources, dao.localPartyBalanceMovements(cacheScope))
                    }
                    if (!isAdded || request != loadGeneration || cacheScope != PosApi.customerCacheScope) return@launch
                    if (local.first.isNotEmpty()) parties = local.first
                    if (local.second.isNotEmpty()) {
                        val localTransactions = local.second.mapNotNull { source ->
                            val voucher = source.voucher
                            val kind = when (voucher.type) {
                                "sale", "credit_note", "expense", "other_income", "journal" -> voucher.type
                                "party_receipt" -> "payin"
                                "party_payment" -> "payout"
                                else -> return@mapNotNull null
                            }
                            Transaction(
                                kind = kind,
                                number = VoucherReferenceDisplayPolicy.reference(voucher.reference)
                                    ?: VoucherReferenceDisplayPolicy.reference(voucher.clientRef).orEmpty(),
                                businessDate = voucher.date,
                                date = IndianDatePolicy.display(voucher.date),
                                mode = source.mode,
                                totalPaise = voucher.totalPaise,
                                outstandingPaise = null,
                                invoiceStatus = null,
                                orderStatus = null,
                                saleRef = voucher.clientRef.takeIf { kind == "sale" },
                                partyId = source.partyId,
                                partyName = source.partyName.ifBlank {
                                    source.partyId?.let { id -> local.first.firstOrNull { it.id == id }?.name }.orEmpty()
                                }.takeIf(String::isNotBlank),
                                secondaryText = voucher.narration,
                            )
                        }
                        transactions = (localTransactions + transactions)
                            .distinctBy { "${it.kind}:${it.saleRef ?: it.number}:${it.businessDate}" }
                            .sortedByDescending(Transaction::businessDate)
                            .take(100)
                        val freshBalanceBodies = withContext(Dispatchers.IO) {
                            coroutineScope {
                                val customers = async {
                                    SuspendFallbackPolicy.capture { PosApi.fetchReport(customerBalancePath) }.getOrNull()
                                }
                                val suppliers = async {
                                    SuspendFallbackPolicy.capture { PosApi.fetchReport(supplierBalancePath) }.getOrNull()
                                }
                                customers.await() to suppliers.await()
                            }
                        }
                        val freshBalanceResponses = freshBalanceBodies.first?.let(::parsePartyBalances) to
                            freshBalanceBodies.second?.let(::parsePartyBalances)
                        if (cacheScope != null && freshBalanceBodies.first?.let(::parsePartyBalances) != null &&
                            freshBalanceBodies.second?.let(::parsePartyBalances) != null
                        ) {
                            SuspendFallbackPolicy.capture {
                                withContext(Dispatchers.IO) {
                                    freshBalanceBodies.first?.let {
                                        ReportSnapshotStore.write(context, cacheScope, customerBalancePath, it)
                                    }
                                    freshBalanceBodies.second?.let {
                                        ReportSnapshotStore.write(context, cacheScope, supplierBalancePath, it)
                                    }
                                }
                            }
                        }
                        val balanceSnapshot = HomePartyBalanceCachePolicy.select(
                            freshCustomers = freshBalanceResponses.first,
                            freshSuppliers = freshBalanceResponses.second,
                            cachedCustomers = cachedCustomerBalances,
                            cachedSuppliers = cachedSupplierBalances,
                        )
                        val openingBaseline = HomePartyBalanceCachePolicy.openingBalanceBaseline(
                            local.first.map {
                                HomePartyBalanceCachePolicy.OpeningBalance(
                                    it.id,
                                    it.partyType,
                                    it.openingBalancePaise,
                                    it.openingBalanceDir,
                                    it.openingBalanceAsOn,
                                    it.lastTransactionDate,
                                )
                            },
                        )
                        val openingBalances = openingBaseline?.byPartyId
                        val customerIds = local.first.asSequence()
                            .filter { it.partyType == "customer" }
                            .map { it.id }
                            .toSet()
                        val supplierIds = local.first.asSequence()
                            .filter { it.partyType == "supplier" }
                            .map { it.id }
                            .toSet()
                        val offlineCustomers = cachedCustomerBalances ?: openingBalances
                            ?.filterKeys(customerIds::contains)
                        val offlineSuppliers = cachedSupplierBalances ?: openingBalances
                            ?.filterKeys(supplierIds::contains)
                        val resolvedBalances = if (freshBalanceResponses.first != null && freshBalanceResponses.second != null) {
                            balanceSnapshot?.byPartyId
                        } else if (offlineCustomers != null && offlineSuppliers != null) {
                            HomePartyBalanceCachePolicy.overlayLocalCustomerMovements(
                                offlineCustomers,
                                cachedCustomerBalancesAtMillis.takeIf { cachedCustomerBalances != null },
                                local.third.map {
                                    HomePartyBalanceCachePolicy.LocalMovement(
                                        it.partyId, it.occurredAtMillis, it.amountPaise, it.direction,
                                    )
                                },
                            )?.plus(offlineSuppliers)
                        } else {
                            balanceSnapshot?.byPartyId
                        }
                        balances = resolvedBalances.orEmpty()
                        balancesAvailable = resolvedBalances != null
                    }
                    transactionLoadFailed = false
                    partyLoadFailed = false
                    renderContent()
                    return@launch
                }
                val result = withContext(Dispatchers.IO) {
                    coroutineScope {
                        val profile = async {
                            SuspendFallbackPolicy.capture {
                                if (PosApi.signedIn) PosApi.fetchCompanyProfile() else null
                            }.getOrNull()
                        }
                        val sales = async {
                            SuspendFallbackPolicy.capture {
                                if (!PosApi.signedIn || !PosApi.isAdmin) null
                                else PosApi.fetchReport(salesPath)
                            }.getOrNull()
                        }
                        val gstTransactions = async {
                            SuspendFallbackPolicy.capture {
                                if (!PosApi.signedIn || !PosApi.isAdmin) null
                                else PosApi.fetchReport(gstTransactionsPath)
                            }.getOrNull()
                        }
                        val invoiceBalances = async {
                            SuspendFallbackPolicy.capture {
                                if (!PosApi.signedIn || !PosApi.isAdmin) null
                                else PosApi.fetchReport(invoiceBalancesPath)
                            }.getOrNull()
                        }
                        val openOrders = async {
                            SuspendFallbackPolicy.capture {
                                if (!PosApi.signedIn || !PosApi.isAdmin) null
                                else PosApi.fetchReport(openOrdersPath)
                            }.getOrNull()
                        }
                        val purchases = async {
                            SuspendFallbackPolicy.capture {
                                if (!PosApi.signedIn || !PosApi.isAdmin) null
                                else PosApi.fetchReport(purchasesPath)
                            }.getOrNull()
                        }
                        val expenses = async {
                            SuspendFallbackPolicy.capture {
                                if (!PosApi.signedIn || !PosApi.isAdmin) null
                                else PosApi.fetchReport(expenseTransactionsPath)
                            }.getOrNull()
                        }
                        val otherIncome = async {
                            SuspendFallbackPolicy.capture {
                                if (!PosApi.signedIn || !PosApi.isAdmin) null
                                else PosApi.fetchReport(otherIncomeTransactionsPath)
                            }.getOrNull()
                        }
                        val partiesRequest = async {
                            SuspendFallbackPolicy.capture {
                                if (!PosApi.signedIn || !PosApi.isAdmin) null
                                else PosApi.fetchParties()
                            }.getOrNull()
                        }
                        val customerBalances = async {
                            SuspendFallbackPolicy.capture {
                                if (!PosApi.signedIn || !PosApi.isAdmin) null
                                else PosApi.fetchReport(customerBalancePath)
                            }.getOrNull()
                        }
                        val supplierBalances = async {
                            SuspendFallbackPolicy.capture {
                                if (!PosApi.signedIn || !PosApi.isAdmin) null
                                else PosApi.fetchReport(supplierBalancePath)
                            }.getOrNull()
                        }
                        val queue = SuspendFallbackPolicy.capture {
                            PosDb.switchCatalogScope(context, PosApi.currentCompanyId)
                            val db = PosDb.get(context)
                            db.withTransaction { db.dao().pendingCount() to db.dao().failedCount() }
                        }.getOrNull()
                        val customers = customerBalances.await()
                        val suppliers = supplierBalances.await()
                        val partyRows = partiesRequest.await()
                        val salesRows = sales.await()
                        val gstTransactionRows = gstTransactions.await()
                        val invoiceBalanceRows = invoiceBalances.await()
                        val openOrderRows = openOrders.await()
                        val purchaseRows = purchases.await()
                        val expenseRows = expenses.await()
                        val otherIncomeRows = otherIncome.await()
                        if (cacheScope != null && PosApi.customerCacheScope == cacheScope) {
                            SuspendFallbackPolicy.capture {
                                val db = PosDb.get(context)
                                partyRows?.let { rows ->
                                    db.dao().replaceCompanyParties(cacheScope, rows.map { it.toCache(cacheScope) })
                                }
                                salesRows?.takeIf { hasReportArrays(it, transactionSourceArrays[0]) }
                                    ?.let { ReportSnapshotStore.write(context, cacheScope, salesPath, it) }
                                gstTransactionRows?.takeIf { hasReportArrays(it, transactionSourceArrays[1]) }
                                    ?.let { ReportSnapshotStore.write(context, cacheScope, gstTransactionsPath, it) }
                                invoiceBalanceRows?.takeIf { hasReportArrays(it, transactionSourceArrays[2]) }
                                    ?.let { ReportSnapshotStore.write(context, cacheScope, invoiceBalancesPath, it) }
                                openOrderRows?.takeIf { hasReportArrays(it, transactionSourceArrays[3]) }
                                    ?.let { ReportSnapshotStore.write(context, cacheScope, openOrdersPath, it) }
                                purchaseRows?.takeIf { hasReportArrays(it, transactionSourceArrays[4]) }
                                    ?.let { ReportSnapshotStore.write(context, cacheScope, purchasesPath, it) }
                                expenseRows?.takeIf { hasReportArrays(it, transactionSourceArrays[5]) }
                                    ?.let { ReportSnapshotStore.write(context, cacheScope, expenseTransactionsPath, it) }
                                otherIncomeRows?.takeIf { hasReportArrays(it, transactionSourceArrays[6]) }
                                    ?.let { ReportSnapshotStore.write(context, cacheScope, otherIncomeTransactionsPath, it) }
                                customers?.takeIf { parsePartyBalances(it) != null }
                                    ?.let { ReportSnapshotStore.write(context, cacheScope, customerBalancePath, it) }
                                suppliers?.takeIf { parsePartyBalances(it) != null }
                                    ?.let { ReportSnapshotStore.write(context, cacheScope, supplierBalancePath, it) }
                            }
                        }
                        HomeData(
                            profile = profile.await(),
                            salesJson = salesRows,
                            gstTransactionsJson = gstTransactionRows,
                            invoiceBalancesJson = invoiceBalanceRows,
                            openOrdersJson = openOrderRows,
                            purchasesJson = purchaseRows,
                            expenseTransactionsJson = expenseRows,
                            otherIncomeTransactionsJson = otherIncomeRows,
                            parties = partyRows,
                            customerBalances = parsePartyBalances(customers),
                            supplierBalances = parsePartyBalances(suppliers),
                            queue = queue,
                        )
                    }
                }
                if (!isAdded || request != loadGeneration || cacheScope != PosApi.customerCacheScope) return@launch
                val freshTransactionSources = listOf(
                    result.salesJson,
                    result.gstTransactionsJson,
                    result.invoiceBalancesJson,
                    result.openOrdersJson,
                    result.purchasesJson,
                    result.expenseTransactionsJson,
                    result.otherIncomeTransactionsJson,
                )
                val cachedTransactionSources = listOf(
                    cachedSalesJson,
                    cachedGstTransactionsJson,
                    cachedInvoiceBalancesJson,
                    cachedOpenOrdersJson,
                    cachedPurchasesJson,
                    cachedExpenseTransactionsJson,
                    cachedOtherIncomeTransactionsJson,
                )
                val sourceState = HomeTransactionSourcePolicy.resolve(
                    freshTransactionSources.indices.map { index ->
                        HomeTransactionSourcePolicy.Availability(
                            freshValid = hasReportArrays(freshTransactionSources[index], transactionSourceArrays[index]),
                            cachedValid = hasReportArrays(cachedTransactionSources[index], transactionSourceArrays[index]),
                        )
                    },
                )
                val currentTransactionSources = freshTransactionSources.indices.map { index ->
                    when (sourceState.origins[index]) {
                        HomeTransactionSourcePolicy.Origin.FRESH -> freshTransactionSources[index]
                        HomeTransactionSourcePolicy.Origin.CACHE -> cachedTransactionSources[index]
                        HomeTransactionSourcePolicy.Origin.UNAVAILABLE -> null
                    }
                }
                val parsedTransactions = parseTransactions(
                    currentTransactionSources[0],
                    parseInvoiceBalances(currentTransactionSources[2]),
                    currentTransactionSources[3],
                    currentTransactionSources[2],
                    currentTransactionSources[4],
                    currentTransactionSources[5],
                    currentTransactionSources[6],
                    currentTransactionSources[1],
                )
                val transactionState = HomeTransactionLoadPolicy.resolve(
                    parsedTransactions = parsedTransactions,
                    previousTransactions = transactions,
                    showFailureOnInvalidPayload = PosApi.signedIn && PosApi.isAdmin &&
                        (result.salesJson != null || cachedSalesJson != null),
                )
                transactions = transactionState.transactions
                transactionLoadFailed = transactionState.failed ||
                    (PosApi.signedIn && PosApi.isAdmin && sourceState.refreshFailed)
                val partyState = HomePartyLoadPolicy.resolve(result.parties, parties)
                parties = partyState.parties
                partyLoadFailed = PosApi.signedIn && PosApi.isAdmin && (
                    partyState.failed || result.customerBalances == null || result.supplierBalances == null
                )
                val balanceSnapshot = HomePartyBalanceCachePolicy.select(
                    freshCustomers = result.customerBalances,
                    freshSuppliers = result.supplierBalances,
                    cachedCustomers = cachedCustomerBalances,
                    cachedSuppliers = cachedSupplierBalances,
                )
                balances = balanceSnapshot?.byPartyId.orEmpty()
                balancesAvailable = balanceSnapshot != null
                val syncSummary = HomeSyncStatusPolicy.fromCounts(
                    pending = result.queue?.first,
                    failed = result.queue?.second,
                )
                val (syncLabel, syncTint) = when (syncSummary.state) {
                    HomeSyncStatusPolicy.State.CLEAR -> getString(R.string.home_sync_clear) to R.color.color_success
                    HomeSyncStatusPolicy.State.PENDING -> getString(
                        R.string.home_sync_pending,
                        syncSummary.count,
                    ) to R.color.color_pending
                    HomeSyncStatusPolicy.State.FAILED -> getString(
                        R.string.home_sync_rejected,
                        syncSummary.count,
                    ) to R.color.color_danger
                    HomeSyncStatusPolicy.State.UNAVAILABLE -> getString(R.string.home_sync_error) to R.color.color_pending
                }
                shell.updateShellSyncStatus(syncLabel, syncTint)
                renderContent()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                if (!isAdded || request != loadGeneration || cacheScope != PosApi.customerCacheScope) return@launch
                transactionLoadFailed = HomeTransactionLoadPolicy.preserveFailureOnReadException(
                    previousFailed = transactionLoadFailed,
                    hasCachedSales = cachedSalesJson != null,
                )
                val partyState = HomePartyLoadPolicy.resolve<PosApi.Party>(null, parties)
                parties = partyState.parties
                partyLoadFailed = PosApi.signedIn && PosApi.isAdmin && partyState.failed
                val balanceSnapshot = HomePartyBalanceCachePolicy.select(
                    freshCustomers = null,
                    freshSuppliers = null,
                    cachedCustomers = cachedCustomerBalances,
                    cachedSuppliers = cachedSupplierBalances,
                )
                balances = balanceSnapshot?.byPartyId.orEmpty()
                balancesAvailable = balanceSnapshot != null
                renderContent()
            } finally {
                if (request == loadGeneration) finishPullToRefresh()
            }
        }
    }

    private data class HomeData(
        val profile: PosApi.CompanyProfile?,
        val salesJson: String?,
        val gstTransactionsJson: String?,
        val invoiceBalancesJson: String?,
        val openOrdersJson: String?,
        val purchasesJson: String?,
        val expenseTransactionsJson: String?,
        val otherIncomeTransactionsJson: String?,
        val parties: List<PosApi.Party>?,
        val customerBalances: Map<Int, Long>?,
        val supplierBalances: Map<Int, Long>?,
        val queue: Pair<Int, Int>?,
    )

    private data class CachedHomeData(
        val parties: List<PosApi.Party>,
        val sales: String?,
        val gstTransactions: String?,
        val invoiceBalances: String?,
        val openOrders: String?,
        val purchases: String?,
        val expenses: String?,
        val otherIncome: String?,
        val customers: String?,
        val suppliers: String?,
        val customerBalancesAtMillis: Long?,
    )

    private fun parsePartyBalances(raw: String?): Map<Int, Long>? {
        if (raw.isNullOrBlank()) return null
        return runCatching {
            val rows = JSONObject(raw).getJSONArray("parties")
            val parsedRows = ArrayList<HomePartyBalancePayloadPolicy.Row>(rows.length())
            for (index in 0 until rows.length()) {
                val row = rows.optJSONObject(index) ?: throw IllegalArgumentException("invalid party balance row")
                val id = HomePartyBalancePayloadPolicy.exactInteger(row.opt("id"))
                    ?.takeIf { it in 1..Int.MAX_VALUE.toLong() }
                    ?.toInt()
                val balance = HomePartyBalancePayloadPolicy.exactInteger(row.opt("outstanding_paise"))
                parsedRows += HomePartyBalancePayloadPolicy.Row(id, balance)
            }
            HomePartyBalancePayloadPolicy.toBalances(parsedRows)
        }.getOrNull()
    }

    private fun partyFromCache(row: CachedPartyEntity) = PosApi.Party(
        id = row.id,
        code = row.code,
        name = row.name,
        partyType = row.partyType,
        gstin = row.gstin,
        phone = row.phone,
        groupId = row.groupId,
        lastTransactionDate = row.lastTransactionDate,
        openingBalancePaise = row.openingBalancePaise,
        openingBalanceDir = row.openingBalanceDir,
        openingBalanceAsOn = row.openingBalanceAsOn,
    )

    private fun PosApi.Party.toCache(scope: String) = CachedPartyEntity(
        scope = scope,
        id = id,
        code = code,
        name = name,
        partyType = partyType,
        gstin = gstin,
        phone = phone,
        groupId = groupId,
        lastTransactionDate = lastTransactionDate,
        openingBalancePaise = openingBalancePaise,
        openingBalanceDir = openingBalanceDir,
        openingBalanceAsOn = openingBalanceAsOn,
    )

    private fun renderQuickLinks() {
        b.homeQuickLinks.removeAllViews()
        val heading = text(getString(R.string.home_quick_links_title), R.style.TextAppearance_Hisab_Label)
        heading.setPadding(dp(3), dp(8), 0, dp(2))
        b.homeQuickLinks.addView(heading)
        val row = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        b.homeQuickLinks.addView(row)
        val links = if (activeTab == R.id.home_tab_parties) {
            listOf(
                QuickLink(R.drawable.ic_people, R.string.home_quick_party_network) { showPartyNetworkDialog() },
                QuickLink(R.drawable.ic_nav_books, R.string.home_quick_party_statement) { showPartyStatementPicker() },
                QuickLink(R.drawable.ic_people, R.string.party_settings_shortcut) { shell.openParties() },
                QuickLink(R.drawable.ic_nav_more, R.string.home_quick_show_all) { showHomeMoreOptions() },
            )
        } else {
            listOf(
                QuickLink(R.drawable.ic_nav_sell, R.string.home_quick_add_transaction) { showAddTransactionOptions() },
                QuickLink(R.drawable.ic_nav_books, R.string.home_quick_sales_report) { shell.openBookReport(BookReportKind.SALES_REGISTER) },
                QuickLink(R.drawable.ic_palette, R.string.home_quick_transaction_settings) { shell.openTransactionSettings() },
                QuickLink(R.drawable.ic_nav_more, R.string.home_quick_show_all) { showHomeMoreOptions() },
            )
        }
        links.forEach { (icon, label, action) ->
            val tile = MaterialCardView(requireContext()).apply {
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
                setOnClickListener { action() }
            }
            val content = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(4), dp(8), dp(4), dp(8))
                minimumHeight = dp(74)
            }
            val iconView = android.widget.ImageView(requireContext()).apply {
                setImageResource(icon)
                imageTintList = android.content.res.ColorStateList.valueOf(
                    ContextCompat.getColor(context, R.color.color_brand_navy),
                )
                layoutParams = LinearLayout.LayoutParams(dp(22), dp(22))
            }
            content.addView(iconView)
            val labelView = text(getString(label), R.style.TextAppearance_Hisab_Label).apply {
                gravity = Gravity.CENTER
                maxLines = 2
                setPadding(0, dp(4), 0, 0)
            }
            content.addView(labelView)
            tile.addView(content)
            row.addView(tile, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
            })
        }
    }

    private fun showPartyStatementPicker() {
        if (partyStatementPickerShowing) return
        if (!PosApi.signedIn || !PosApi.isAdmin) {
            Snackbar.make(b.root, R.string.home_parties_requires_admin, Snackbar.LENGTH_LONG).show()
            return
        }
        partyStatementPickerShowing = true
        val expectedSession = PosApi.customerLookupSessionId
        val expectedScope = PosApi.customerCacheScope
        val cachedParties = parties.takeIf { homeCacheScope == expectedScope }.orEmpty()
        viewLifecycleOwner.lifecycleScope.launch {
            var availableParties = if (cachedParties.isNotEmpty()) cachedParties else withContext(Dispatchers.IO) {
                PosApi.fetchParties()
            }
            if (!isAdded || expectedSession != PosApi.customerLookupSessionId || expectedScope != PosApi.customerCacheScope) {
                partyStatementPickerShowing = false
                return@launch
            }
            if (availableParties == null) {
                partyStatementPickerShowing = false
                Snackbar.make(b.root, R.string.home_party_statement_failed, Snackbar.LENGTH_INDEFINITE)
                    .setAction(R.string.company_users_retry) { showPartyStatementPicker() }
                    .show()
                return@launch
            }
            if (availableParties.isEmpty()) {
                partyStatementPickerShowing = false
                Snackbar.make(b.root, R.string.home_party_statement_empty, Snackbar.LENGTH_LONG).show()
                return@launch
            }
            parties = availableParties
            val partiesForSearch = availableParties

            var visibleParties = availableParties
            val adapter = ArrayAdapter(
                requireContext(),
                android.R.layout.simple_list_item_1,
                visibleParties.map { masterRecordName(it.name) },
            )
            val content = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(20), dp(8), dp(20), dp(4))
            }
            val search = EditText(requireContext()).apply {
                hint = getString(R.string.home_party_statement_search)
                inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS
                setSingleLine(true)
            }
            content.addView(search, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ))
            val refreshStatus = TextView(requireContext()).apply {
                setText(R.string.home_party_statement_failed)
                setPadding(dp(4), dp(6), dp(4), dp(6))
                visibility = View.GONE
            }
            content.addView(refreshStatus)
            val list = ListView(requireContext()).apply {
                configureThinVerticalScrollbar(this)
                this.adapter = adapter
                dividerHeight = dp(1)
            }
            val noMatches = TextView(requireContext()).apply {
                text = getString(R.string.home_party_statement_no_matches)
                gravity = Gravity.CENTER
                setPadding(dp(16), dp(20), dp(16), dp(20))
            }
            list.emptyView = noMatches
            val listContainer = FrameLayout(requireContext()).apply {
                addView(list, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                addView(noMatches, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            }
            val listRefresh = SwipeRefreshLayout(requireContext()).apply {
                addView(listContainer)
                setColorSchemeColors(MaterialColors.getColor(this, com.google.android.material.R.attr.colorPrimary))
                setOnChildScrollUpCallback { _, _ -> list.canScrollVertically(-1) }
            }
            content.addView(listRefresh, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(360),
            ))
            search.doAfterTextChanged { editable ->
                val query = editable?.toString().orEmpty().trim()
                val filteredParties = partiesForSearch.filter { party ->
                    party.name.contains(query, ignoreCase = true) || party.code.contains(query, ignoreCase = true)
                }
                visibleParties = filteredParties
                adapter.clear()
                adapter.addAll(filteredParties.map { masterRecordName(it.name) })
            }
            val dialog = MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.home_party_statement_choose)
                .setView(content)
                .setNegativeButton(R.string.close, null)
                .create()
            var refreshGeneration = 0L
            fun refreshParties() {
                val request = ++refreshGeneration
                listRefresh.isRefreshing = true
                viewLifecycleOwner.lifecycleScope.launch {
                    try {
                        val refreshed = withContext(Dispatchers.IO) { PosApi.fetchParties() }
                        if (!isAdded || !dialog.isShowing || request != refreshGeneration ||
                            expectedSession != PosApi.customerLookupSessionId || expectedScope != PosApi.customerCacheScope
                        ) return@launch
                        if (refreshed == null) {
                            refreshStatus.visibility = View.VISIBLE
                            return@launch
                        }
                        availableParties = refreshed
                        parties = refreshed
                        homeCacheScope = expectedScope
                        refreshStatus.visibility = View.GONE
                        val query = search.text?.toString().orEmpty().trim()
                        visibleParties = refreshed.filter { party ->
                            party.name.contains(query, ignoreCase = true) || party.code.contains(query, ignoreCase = true)
                        }
                        adapter.clear()
                        adapter.addAll(visibleParties.map { masterRecordName(it.name) })
                        renderContent()
                    } finally {
                        if (request == refreshGeneration) listRefresh.isRefreshing = false
                    }
                }
            }
            listRefresh.setOnRefreshListener { refreshParties() }
            list.setOnItemClickListener { _, _, position, _ ->
                val selected = visibleParties.getOrNull(position) ?: return@setOnItemClickListener
                dialog.dismiss()
                shell.openPartyDetails(selected)
            }
            dialog.setOnDismissListener { partyStatementPickerShowing = false }
            dialog.show()
        }
    }

    private fun showPartyReminderSettingsDialog() {
        if (!PosApi.signedIn || !PosApi.isAdmin) return
        val companyId = PosApi.currentCompanyId
        val sessionId = PosApi.customerLookupSessionId
        viewLifecycleOwner.lifecycleScope.launch {
            val settings = SuspendFallbackPolicy.capture {
                withContext(Dispatchers.IO) { PosApi.fetchPartyReminderSettings() }
            }.getOrNull()
            if (!isAdded || !CustomerLookupPolicy.isCurrentScope(companyId, sessionId, PosApi.currentCompanyId, PosApi.customerLookupSessionId)) return@launch
            if (settings == null) {
                Snackbar.make(b.root, getString(R.string.party_reminder_load_failed), Snackbar.LENGTH_LONG)
                    .setAction(R.string.company_users_retry) { showPartyReminderSettingsDialog() }.show()
                return@launch
            }
            val enabled = com.google.android.material.switchmaterial.SwitchMaterial(requireContext()).apply {
                text = getString(R.string.party_reminder_enabled)
                isChecked = settings.enabled
                minHeight = dp(48)
            }
            fun daysInput(value: Int?): EditText = EditText(requireContext()).apply {
                inputType = android.text.InputType.TYPE_CLASS_NUMBER
                setSingleLine(true)
                hint = getString(R.string.party_reminder_days_hint)
                value?.let { setText(it.toString()) }
            }
            val firstAfter = daysInput(settings.firstAfterDays)
            val repeatEvery = daysInput(settings.repeatEveryDays)
            val note = text(getString(R.string.party_reminder_delivery_disabled), R.style.TextAppearance_Hisab_Label)
            val fields = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(20), dp(8), dp(20), dp(8))
                addView(enabled)
                addView(text(getString(R.string.party_reminder_first_after), R.style.TextAppearance_Hisab_Label))
                addView(firstAfter)
                addView(text(getString(R.string.party_reminder_repeat_every), R.style.TextAppearance_Hisab_Label))
                addView(repeatEvery)
                addView(note)
            }
            fun updateFields() {
                firstAfter.isEnabled = enabled.isChecked
                repeatEvery.isEnabled = enabled.isChecked
            }
            enabled.setOnCheckedChangeListener { _, _ -> updateFields() }
            updateFields()
            val editor = MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.party_reminder_settings_title)
                .setView(fields)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.party_reminder_save, null)
                .create()
            editor.setOnShowListener {
                editor.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                    val first = firstAfter.text?.toString()?.toIntOrNull()
                    val repeat = repeatEvery.text?.toString()?.toIntOrNull()
                    if (!com.example.pos.party.PartyReminderSettingsPolicy.isValid(enabled.isChecked, first, repeat)) {
                        firstAfter.error = if (first == null || first !in 1..365) getString(R.string.party_reminder_invalid_days) else null
                        repeatEvery.error = if (repeat == null || repeat !in 1..365) getString(R.string.party_reminder_invalid_days) else null
                        return@setOnClickListener
                    }
                    val saveButton = editor.getButton(android.app.AlertDialog.BUTTON_POSITIVE)
                    saveButton.isEnabled = false
                    viewLifecycleOwner.lifecycleScope.launch {
                        val result = SuspendFallbackPolicy.capture {
                            withContext(Dispatchers.IO) {
                                PosApi.savePartyReminderSettings(
                                    PosApi.PartyReminderSettings(enabled.isChecked, first, repeat),
                                )
                            }
                        }.getOrNull()
                        if (!isAdded || !editor.isShowing || !CustomerLookupPolicy.isCurrentScope(companyId, sessionId, PosApi.currentCompanyId, PosApi.customerLookupSessionId)) {
                            editor.dismiss()
                            return@launch
                        }
                        if (result == PosApi.WriteResult.Ok) {
                            editor.dismiss()
                            Sections.success(b.root, getString(R.string.party_reminder_saved))
                        } else {
                            saveButton.isEnabled = true
                            Snackbar.make(b.root, getString(R.string.party_reminder_save_failed), Snackbar.LENGTH_LONG).show()
                        }
                    }
                }
            }
            editor.show()
        }
    }

    fun openPartyReminderSettingsFromSettings() = showPartyReminderSettingsDialog()
    private fun showPartyNetworkDialog() {
        if (!PosApi.signedIn || !PosApi.isAdmin) return
        val requestCompanyId = PosApi.currentCompanyId
        val requestSessionId = PosApi.customerLookupSessionId
        val dialog = android.app.Dialog(requireContext())
        val content = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(20))
            setBackgroundColor(ContextCompat.getColor(context, R.color.color_surface_base))
        }
        val header = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(text(getString(R.string.party_network_title), R.style.TextAppearance_Hisab_SectionTitle),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        MaterialButton(requireContext()).apply {
            text = getString(R.string.close)
            isAllCaps = false
            minHeight = dp(48)
            setOnClickListener { dialog.dismiss() }
            header.addView(this)
        }
        content.addView(header)
        val actions = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        fun action(label: Int, onClick: () -> Unit) {
            actions.addView(MaterialButton(requireContext()).apply {
                text = getString(label)
                isAllCaps = false
                minHeight = dp(48)
                setOnClickListener { onClick() }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
            })
        }
        content.addView(actions)
        val status = text(getString(R.string.party_network_loading), R.style.TextAppearance_Hisab_Label)
        status.setPadding(0, dp(8), 0, dp(8))
        content.addView(status)
        val retry = MaterialButton(requireContext(), null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = getString(R.string.company_users_retry)
            isAllCaps = false
            visibility = View.GONE
        }
        content.addView(retry)
        val rows = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
        val scroll = android.widget.ScrollView(requireContext()).apply {
            isFillViewport = true
            addView(rows)
        }
        content.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            0,
            1f,
        ))
        dialog.setContentView(content)

        var generation = 0L
        lateinit var load: () -> Unit
        fun revoke(entry: PosApi.PartyNetworkEntry, refresh: () -> Unit) {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.party_network_revoke_title)
                .setMessage(R.string.party_network_revoke_body)
                .setNegativeButton(R.string.close, null)
                .setPositiveButton(R.string.party_network_remove_action) { _, _ ->
                    viewLifecycleOwner.lifecycleScope.launch {
                        val result = SuspendFallbackPolicy.capture {
                            withContext(Dispatchers.IO) {
                                PosApi.revokePartyNetworkInvitation(entry.invitationId)
                            }
                        }.getOrElse { PosApi.WriteResult.NetworkError }
                        if (!isAdded || !dialog.isShowing) return@launch
                        if (!CustomerLookupPolicy.isCurrentScope(
                                requestCompanyId, requestSessionId,
                                PosApi.currentCompanyId, PosApi.customerLookupSessionId,
                            )
                        ) {
                            dialog.dismiss()
                            return@launch
                        }
                        if (result == PosApi.WriteResult.Ok) {
                            Sections.success(b.root, getString(R.string.party_network_revoke_done))
                            refresh()
                        } else {
                            Snackbar.make(b.root, getString(R.string.party_network_revoke_failed), Snackbar.LENGTH_LONG).show()
                        }
                    }
                }
                .show()
        }
        load = {
            val request = ++generation
            status.visibility = View.VISIBLE
            status.setText(R.string.party_network_loading)
            retry.visibility = View.GONE
            rows.removeAllViews()
            viewLifecycleOwner.lifecycleScope.launch {
                val entries = try {
                    withContext(Dispatchers.IO) { PosApi.fetchPartyNetwork() }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    null
                }
                if (!isAdded || !dialog.isShowing || request != generation) return@launch
                if (!CustomerLookupPolicy.isCurrentScope(
                        requestCompanyId, requestSessionId,
                        PosApi.currentCompanyId, PosApi.customerLookupSessionId,
                    )
                ) {
                    dialog.dismiss()
                    return@launch
                }
                if (entries == null) {
                    status.setText(R.string.party_network_load_failed)
                    retry.visibility = View.VISIBLE
                    return@launch
                }
                status.visibility = View.GONE
                if (entries.isEmpty()) {
                    Sections.empty(
                        rows,
                        R.drawable.ic_people,
                        getString(R.string.party_network_empty_title),
                        getString(R.string.party_network_empty_body),
                    )
                } else {
                    entries.forEach { entry ->
                        val subtitle = if (entry.status == "accepted") {
                            getString(R.string.party_network_linked)
                        } else {
                            getString(R.string.party_network_pending, entry.expiresAt)
                        }
                        Sections.row(
                            rows,
                            R.drawable.ic_people,
                            masterRecordName(entry.name),
                            subtitle,
                            if (entry.status == "accepted") null else displayName(entry.direction),
                        ) { revoke(entry, load) }
                    }
                }
            }
        }
        action(R.string.party_network_invite_action) { showInvitePartyDialog(load) }
        action(R.string.party_network_accept_action) { showAcceptPartyInviteDialog(load) }
        retry.setOnClickListener { load() }
        dialog.window?.apply {
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setWindowAnimations(R.style.TransactionWindowAnimation)
        }
        dialog.show()
        load()
    }

    private fun showInvitePartyDialog(onChanged: (() -> Unit)? = null) {
        if (!PosApi.signedIn || !PosApi.isAdmin) return
        val requestCompanyId = PosApi.currentCompanyId
        val requestSessionId = PosApi.customerLookupSessionId
        viewLifecycleOwner.lifecycleScope.launch {
            val available = SuspendFallbackPolicy.capture {
                withContext(Dispatchers.IO) { PosApi.fetchParties(activeOnly = true) }
            }.getOrNull()
            if (!isAdded || !CustomerLookupPolicy.isCurrentScope(
                    requestCompanyId, requestSessionId,
                    PosApi.currentCompanyId, PosApi.customerLookupSessionId,
                )
            ) return@launch
            if (available == null) {
                Snackbar.make(b.root, getString(R.string.party_network_party_load_failed), Snackbar.LENGTH_LONG)
                    .setAction(R.string.company_users_retry) { showInvitePartyDialog(onChanged) }
                    .show()
                return@launch
            }
            if (available.isEmpty()) {
                Snackbar.make(b.root, getString(R.string.party_network_no_parties), Snackbar.LENGTH_LONG).show()
                return@launch
            }
            val labels = available.map { masterRecordName(it.name) }.toTypedArray()
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.party_network_select_party)
                .setItems(labels) { _, selected ->
                    val party = available.getOrNull(selected) ?: return@setItems
                    viewLifecycleOwner.lifecycleScope.launch {
                        val invite = SuspendFallbackPolicy.capture {
                            withContext(Dispatchers.IO) {
                                PosApi.createPartyNetworkInvitation(party.id)
                            }
                        }.getOrNull()
                        if (!isAdded || !CustomerLookupPolicy.isCurrentScope(
                                requestCompanyId, requestSessionId,
                                PosApi.currentCompanyId, PosApi.customerLookupSessionId,
                            )
                        ) return@launch
                        if (invite == null) {
                            Snackbar.make(b.root, getString(R.string.party_network_invite_failed), Snackbar.LENGTH_LONG).show()
                            return@launch
                        }
                        onChanged?.invoke()
                        val share = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(
                                Intent.EXTRA_TEXT,
                                getString(R.string.party_network_share_text, invite.code, invite.expiresAt),
                            )
                        }
                        startActivity(Intent.createChooser(share, getString(R.string.party_network_invite_action)))
                    }
                }
                .setNegativeButton(R.string.close, null)
                .show()
        }
    }

    private fun showAcceptPartyInviteDialog(onChanged: (() -> Unit)? = null) {
        if (!PosApi.signedIn || !PosApi.isAdmin) return
        val requestCompanyId = PosApi.currentCompanyId
        val requestSessionId = PosApi.customerLookupSessionId
        val input = EditText(requireContext()).apply {
            hint = getString(R.string.party_network_code_hint)
            setSingleLine(true)
        }
        val status = text("", R.style.TextAppearance_Hisab_Label).apply { visibility = View.GONE }
        val body = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(input)
            addView(status)
        }
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.party_network_accept_action)
            .setView(body)
            .setNegativeButton(R.string.close, null)
            .setPositiveButton(R.string.continue_label, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val code = input.text?.toString()?.trim().orEmpty()
                if (!code.matches(Regex("[0-9a-fA-F]{64}"))) {
                    status.visibility = View.VISIBLE
                    status.setText(R.string.party_network_invalid_code)
                    return@setOnClickListener
                }
                status.visibility = View.VISIBLE
                status.setText(R.string.party_network_loading)
                val submit = dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE)
                submit.isEnabled = false
                viewLifecycleOwner.lifecycleScope.launch {
                    val available = SuspendFallbackPolicy.capture {
                        withContext(Dispatchers.IO) { PosApi.fetchParties(activeOnly = true) }
                    }.getOrNull()
                    if (!isAdded || !dialog.isShowing) return@launch
                    if (!CustomerLookupPolicy.isCurrentScope(
                            requestCompanyId, requestSessionId,
                            PosApi.currentCompanyId, PosApi.customerLookupSessionId,
                        )
                    ) {
                        dialog.dismiss()
                        return@launch
                    }
                    submit.isEnabled = true
                    if (available == null) {
                        status.setText(R.string.party_network_party_load_failed)
                        return@launch
                    }
                    if (available.isEmpty()) {
                        status.setText(R.string.party_network_no_parties)
                        return@launch
                    }
                    val labels = available.map { masterRecordName(it.name) }.toTypedArray()
                    MaterialAlertDialogBuilder(requireContext())
                        .setTitle(R.string.party_network_select_party)
                        .setItems(labels) { _, selected ->
                            val party = available.getOrNull(selected) ?: return@setItems
                            viewLifecycleOwner.lifecycleScope.launch {
                                val result = SuspendFallbackPolicy.capture {
                                    withContext(Dispatchers.IO) {
                                        PosApi.acceptPartyNetworkInvitation(code, party.id)
                                    }
                                }.getOrElse { PosApi.WriteResult.NetworkError }
                                if (!isAdded || !dialog.isShowing) return@launch
                                if (!CustomerLookupPolicy.isCurrentScope(
                                        requestCompanyId, requestSessionId,
                                        PosApi.currentCompanyId, PosApi.customerLookupSessionId,
                                    )
                                ) {
                                    dialog.dismiss()
                                    return@launch
                                }
                                if (result == PosApi.WriteResult.Ok) {
                                    dialog.dismiss()
                                    Sections.success(b.root, getString(R.string.party_network_link_done))
                                    onChanged?.invoke()
                                } else {
                                    status.visibility = View.VISIBLE
                                    status.setText(R.string.party_network_accept_failed)
                                }
                            }
                        }
                        .setNegativeButton(R.string.close, null)
                        .show()
                }
            }
        }
        dialog.show()
    }

    private fun showHomeMoreOptions() {
        val isParties = activeTab == R.id.home_tab_parties
        val actions = if (isParties) {
            listOf(
                QuickLink(R.drawable.ic_people, R.string.home_quick_party_network) { showPartyNetworkDialog() },
                QuickLink(R.drawable.ic_people, R.string.party_network_invite_action) { showInvitePartyDialog() },
                QuickLink(R.drawable.ic_nav_more, R.string.party_reminder_settings_title) { showPartyReminderSettingsDialog() },
                QuickLink(R.drawable.ic_nav_stock, R.string.home_quick_import_party) { shell.openParties(openImport = true) },
                QuickLink(R.drawable.ic_nav_books, R.string.home_quick_party_statement) { showPartyStatementPicker() },
                QuickLink(R.drawable.ic_people, R.string.party_settings_shortcut) { shell.openParties() },
                QuickLink(R.drawable.ic_people, R.string.parties_report_all) { shell.openPartyBalanceBreakdown("all") },
                QuickLink(R.drawable.ic_nav_books, R.string.report_party_items) {
                    shell.openBookReport(BookReportKind.ITEM_PARTY_ACTIVITY)
                },
                QuickLink(R.drawable.ic_nav_books, R.string.report_party_trade_summary) {
                    shell.openBookReport(BookReportKind.PARTY_TRADE_SUMMARY)
                },
                QuickLink(R.drawable.ic_nav_books, R.string.report_party_profitability) {
                    shell.openBookReport(BookReportKind.PARTY_PROFITABILITY)
                },
                QuickLink(R.drawable.ic_nav_dashboard, R.string.dashboard_debtors) { shell.openPartyBalanceBreakdown("customer") },
                QuickLink(R.drawable.ic_nav_dashboard, R.string.dashboard_creditors) { shell.openPartyBalanceBreakdown("supplier") },
            )
        } else {
            buildList {
                add(QuickLink(R.drawable.ic_nav_sell, R.string.home_quick_add_transaction) { showAddTransactionOptions() })
                if (PosApi.signedIn && PosApi.isAdmin) {
                    add(QuickLink(R.drawable.ic_nav_books, R.string.bank_accounts_title) { shell.openBankAccounts() })
                }
                add(QuickLink(R.drawable.ic_nav_books, R.string.home_quick_sales_report) { shell.openBookReport(BookReportKind.SALES_REGISTER) })
                add(QuickLink(R.drawable.ic_nav_books, R.string.report_all_transactions) { shell.openBookReport(BookReportKind.ALL_TRANSACTIONS) })
                add(QuickLink(R.drawable.ic_nav_books, R.string.report_order_transactions) { shell.openBookReport(BookReportKind.ORDER_TRANSACTIONS) })
                add(QuickLink(R.drawable.ic_nav_books, R.string.report_order_items) { shell.openBookReport(BookReportKind.ORDER_ITEMS) })
                add(QuickLink(R.drawable.ic_nav_books, R.string.report_day_book) { shell.openBookReport(BookReportKind.DAY_BOOK) })
                add(QuickLink(R.drawable.ic_nav_books, R.string.report_cash_book) { shell.openBookReport(BookReportKind.CASH_BOOK) })
                add(QuickLink(R.drawable.ic_nav_books, R.string.report_bill_wise_profit) { shell.openBookReport(BookReportKind.BILL_WISE_PROFIT) })
                add(QuickLink(R.drawable.ic_nav_books, R.string.report_profit_loss) { shell.openBookReport(BookReportKind.PROFIT_LOSS) })
                add(QuickLink(R.drawable.ic_nav_books, R.string.report_balance_sheet) { shell.openBookReport(BookReportKind.BALANCE_SHEET) })
                add(QuickLink(R.drawable.ic_palette, R.string.home_quick_transaction_settings) { shell.openTransactionSettings() })
                add(QuickLink(R.drawable.ic_nav_more, R.string.recycle_bin_title) { shell.openRecycleBin() })
                add(QuickLink(R.drawable.ic_nav_more, R.string.settings_invoice_print) { shell.openBillFormatSettings() })
                add(QuickLink(R.drawable.ic_nav_more, R.string.more_reports_title) { shell.navigateTo(ShellDestination.BOOKS) })
            }
        }

        val dialog = android.app.Dialog(requireContext())
        val content = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(24))
            setBackgroundColor(ContextCompat.getColor(context, R.color.color_surface_base))
        }
        val heading = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        heading.addView(text(getString(R.string.home_more_options_title), R.style.TextAppearance_Hisab_SectionTitle),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        MaterialButton(requireContext()).apply {
            text = getString(R.string.close)
            isAllCaps = false
            minHeight = dp(48)
            setOnClickListener { dialog.dismiss() }
            heading.addView(this)
        }
        content.addView(heading)

        val grid = GridLayout(requireContext()).apply {
            columnCount = 3
            setPadding(0, dp(8), 0, 0)
        }
        actions.forEach { (icon, label, action) ->
            val tile = MaterialCardView(requireContext()).apply {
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
                    action()
                }
            }
            val tileContent = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(4), dp(8), dp(4), dp(8))
                minimumHeight = dp(88)
            }
            val iconView = android.widget.ImageView(requireContext()).apply {
                setImageResource(icon)
                imageTintList = android.content.res.ColorStateList.valueOf(
                    ContextCompat.getColor(context, R.color.color_brand_navy),
                )
                layoutParams = LinearLayout.LayoutParams(dp(23), dp(23))
            }
            tileContent.addView(iconView)
            tileContent.addView(text(getString(label), R.style.TextAppearance_Hisab_Label).apply {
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
        content.addView(grid)
        dialog.setContentView(androidx.core.widget.NestedScrollView(requireContext()).apply {
            isFillViewport = true
            addView(content)
        })
        dialog.window?.apply {
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setWindowAnimations(R.style.TransactionWindowAnimation)
        }
        dialog.show()
    }

    private fun showAddTransactionOptions() {
        val dialog = android.app.Dialog(requireContext())
        val root = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ContextCompat.getColor(context, R.color.color_surface_base))
        }
        val header = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        MaterialButton(requireContext()).apply {
            text = getString(R.string.close)
            isAllCaps = false
            minHeight = dp(48)
            setOnClickListener { dialog.dismiss() }
            header.addView(this)
        }
        header.addView(text(getString(R.string.home_add_transaction_title), R.style.TextAppearance_Hisab_SectionTitle),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(12)
            })
        root.addView(header)
        val content = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), 0, dp(16), dp(24))
        }
        val scroll = androidx.core.widget.NestedScrollView(requireContext()).apply {
            isFillViewport = true
            addView(content)
        }
        val labels = mapOf(
            AddTransactionMenuPolicy.Action.PAY_IN to R.string.home_add_transaction_pay_in,
            AddTransactionMenuPolicy.Action.SALE_RETURN to R.string.home_add_transaction_sale_return,
            AddTransactionMenuPolicy.Action.DELIVERY_CHALLAN to R.string.home_add_transaction_delivery_challan,
            AddTransactionMenuPolicy.Action.ESTIMATE to R.string.home_add_transaction_estimate,
            AddTransactionMenuPolicy.Action.PROFORMA_INVOICE to R.string.home_add_transaction_proforma,
            AddTransactionMenuPolicy.Action.SALE_ORDER to R.string.home_add_transaction_sale_order,
            AddTransactionMenuPolicy.Action.SALE_INVOICE to R.string.home_add_transaction_sale_invoice,
            AddTransactionMenuPolicy.Action.SALE_ASSET to R.string.home_add_transaction_sale_asset,
            AddTransactionMenuPolicy.Action.PURCHASE to R.string.home_add_transaction_purchase,
            AddTransactionMenuPolicy.Action.PAY_OUT to R.string.home_add_transaction_payout,
            AddTransactionMenuPolicy.Action.PURCHASE_RETURN to R.string.home_add_transaction_purchase_return,
            AddTransactionMenuPolicy.Action.PURCHASE_ORDER to R.string.home_add_transaction_purchase_order,
            AddTransactionMenuPolicy.Action.PURCHASE_ASSET to R.string.home_add_transaction_purchase_asset,
            AddTransactionMenuPolicy.Action.JOURNAL to R.string.home_add_transaction_journal,
            AddTransactionMenuPolicy.Action.EXPENSE to R.string.home_add_transaction_expense,
            AddTransactionMenuPolicy.Action.OTHER_INCOME to R.string.home_add_transaction_other_income,
            AddTransactionMenuPolicy.Action.PARTY_TRANSFER to R.string.home_add_transaction_party_transfer,
        )
        val groups = listOf(
            AddTransactionMenuPolicy.Group.SALE to R.string.home_add_transaction_group_sale,
            AddTransactionMenuPolicy.Group.PURCHASE to R.string.home_add_transaction_group_purchase,
            AddTransactionMenuPolicy.Group.OTHER to R.string.home_add_transaction_group_other,
        )
        val entries = AddTransactionMenuPolicy.entries(PosApi.signedIn && PosApi.isAdmin)
        groups.forEach { (group, titleRes) ->
            content.addView(text(getString(titleRes), R.style.TextAppearance_Hisab_SectionTitle).apply {
                setPadding(0, dp(16), 0, dp(6))
            })
            val grid = GridLayout(requireContext()).apply { columnCount = 2 }
            entries.filter { it.group == group }.forEach { entry ->
                val enabled = entry.available
                val label = getString(labels.getValue(entry.action))
                val tile = MaterialCardView(requireContext()).apply {
                    radius = dp(14).toFloat()
                    cardElevation = 0f
                    strokeWidth = dp(1)
                    setStrokeColor(ContextCompat.getColor(context, R.color.color_border))
                    setCardBackgroundColor(ContextCompat.getColor(context, R.color.color_surface_container))
                    isEnabled = enabled
                    alpha = if (enabled) 1f else 0.58f
                    isClickable = enabled
                    isFocusable = enabled
                    if (enabled) setOnClickListener {
                        dialog.dismiss()
                        openTransactionAction(entry.action)
                    }
                }
                val tileContent = LinearLayout(requireContext()).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    setPadding(dp(8), dp(9), dp(8), dp(9))
                    minimumHeight = dp(82)
                }
                tileContent.addView(text(label, R.style.TextAppearance_Hisab_Label).apply {
                    gravity = Gravity.CENTER
                    maxLines = 2
                })
                if (!enabled) {
                    tileContent.addView(text(
                        getString(if (PosApi.signedIn && PosApi.isAdmin) R.string.home_add_transaction_unavailable else R.string.home_add_transaction_admin_required),
                        R.style.TextAppearance_Hisab_Label,
                    ).apply {
                        gravity = Gravity.CENTER
                        maxLines = 2
                        setPadding(0, dp(3), 0, 0)
                    })
                }
                tile.addView(tileContent)
                grid.addView(tile, GridLayout.LayoutParams().apply {
                    rowSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                    columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                    width = 0
                    height = ViewGroup.LayoutParams.WRAP_CONTENT
                    setMargins(dp(4), dp(4), dp(4), dp(4))
                })
            }
            content.addView(grid)
        }
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        dialog.setContentView(root)
        dialog.window?.apply {
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setBackgroundDrawableResource(android.R.color.transparent)
            setWindowAnimations(R.style.TransactionWindowAnimation)
        }
        dialog.show()
    }

    private fun openTransactionAction(action: AddTransactionMenuPolicy.Action) {
        when (action) {
            AddTransactionMenuPolicy.Action.SALE_INVOICE -> shell.navigateTo(ShellDestination.SELL)
            AddTransactionMenuPolicy.Action.PAY_IN -> shell.openPartyTransactionShortcut("customer")
            AddTransactionMenuPolicy.Action.PAY_OUT -> shell.openPartyTransactionShortcut("supplier")
            else -> shell.openHomeTransactionShortcut(action)
        }
    }

    private fun renderContent(animateTabTransition: Boolean = false) {
        if (!isAdded) return
        renderQuickLinks()
        val term = b.homeSearch.text?.toString().orEmpty().trim()
        b.homeActivity.removeAllViews()
        b.homeSecondaryLinks.removeAllViews()
        if (activeTab == R.id.home_tab_parties) renderParties(term) else renderTransactions(term)
        if (animateTabTransition) animateTabContents()
    }

    private fun animateTabContents() {
        val enteringFrom = if (activeTab == R.id.home_tab_parties) dp(24).toFloat() else -dp(24).toFloat()
        listOf(
            b.homeQuickLinks,
            b.homeSearchLayout,
            b.homeFilter,
            b.homeActivity,
            b.homeSecondaryLinks,
        ).forEach { content ->
            content.animate().cancel()
            content.translationX = enteringFrom
            content.alpha = 0.45f
            content.animate()
                .translationX(0f)
                .alpha(1f)
                .setDuration(180)
                .start()
        }
    }

    private fun updateSectionControls() {
        val isParties = activeTab == R.id.home_tab_parties
        b.homeSearchLayout.hint = getString(
            if (isParties) R.string.home_party_search else R.string.home_transaction_search,
        )
        b.homeFab.setText(if (isParties) R.string.home_add_party else R.string.home_start_sale)
    }

    private fun renderTransactions(term: String) {
        val title = text(getString(R.string.home_recent_transactions), R.style.TextAppearance_Hisab_SectionTitle)
        title.setPadding(dp(3), dp(12), 0, dp(4))
        b.homeActivity.addView(title)
        if (!PosApi.signedIn || !PosApi.isAdmin) {
            Sections.empty(
                b.homeActivity,
                R.drawable.ic_lock,
                getString(R.string.signin_required_title),
                getString(R.string.signin_required_body),
            )
            return
        }
        if (transactionLoadFailed && transactions.isEmpty()) {
            Sections.empty(b.homeActivity, R.drawable.ic_info, getString(R.string.home_activity_unavailable_title), getString(R.string.home_transactions_unavailable))
            Sections.row(
                b.homeActivity,
                R.drawable.ic_cloud,
                getString(R.string.company_users_retry),
                onClick = { loadHomeData() },
            )
            return
        }
        if (transactionLoadFailed) {
            Sections.row(
                b.homeActivity,
                R.drawable.ic_cloud,
                getString(R.string.home_transactions_unavailable),
                onClick = { loadHomeData() },
            )
        }
        val filtered = transactions.asReversed().filter { txn ->
            HomeTransactionActionPolicy.matchesFilter(txn.kind, filter) &&
                listOf(txn.number, txn.date, txn.mode, txn.kind, txn.partyName.orEmpty(), txn.secondaryText.orEmpty())
                    .any { it.contains(term, ignoreCase = true) }
        }.take(8)
        if (filtered.isEmpty()) {
            Sections.empty(
                b.homeActivity,
                R.drawable.ic_nav_books,
                getString(R.string.home_no_transactions_title),
                getString(R.string.home_no_transactions_body),
            )
            return
        }
        filtered.forEach { txn -> b.homeActivity.addView(transactionCard(txn)) }
        linkRow(b.homeSecondaryLinks, R.string.home_open_sales_report) { shell.navigateTo(ShellDestination.BOOKS) }
    }

    private fun renderParties(term: String) {
        val title = text(getString(R.string.home_recent_parties), R.style.TextAppearance_Hisab_SectionTitle)
        title.setPadding(dp(3), dp(12), 0, dp(4))
        b.homeActivity.addView(title)
        if (!PosApi.signedIn || !PosApi.isAdmin) {
            Sections.empty(
                b.homeActivity,
                R.drawable.ic_lock,
                getString(R.string.signin_required_title),
                getString(R.string.home_parties_requires_admin),
            )
            return
        }
        if (partyLoadFailed && parties.isEmpty()) {
            Sections.empty(b.homeActivity, R.drawable.ic_info, getString(R.string.home_parties_unavailable_title), getString(R.string.home_parties_unavailable))
            Sections.row(
                b.homeActivity,
                R.drawable.ic_cloud,
                getString(R.string.company_users_retry),
                onClick = { loadHomeData() },
            )
            return
        }
        if (partyLoadFailed) {
            Sections.row(
                b.homeActivity,
                R.drawable.ic_cloud,
                getString(R.string.home_parties_unavailable),
                onClick = { loadHomeData() },
            )
        }
        val filtered = parties.filter { party ->
            (filter == 0 || (filter == 1 && party.partyType == "customer") || (filter == 2 && party.partyType == "supplier")) &&
                listOf(party.name, party.code, party.phone.orEmpty()).any { it.contains(term, ignoreCase = true) }
        }.take(8)
        if (filtered.isEmpty()) {
            Sections.empty(b.homeActivity, R.drawable.ic_people, getString(R.string.home_no_parties_title), getString(R.string.home_no_parties_body))
            return
        }
        filtered.forEach { party -> b.homeActivity.addView(partyCard(party)) }
        linkRow(b.homeSecondaryLinks, R.string.home_open_party_list) { shell.openParties() }
    }

    private fun transactionCard(txn: Transaction): View = MaterialCardView(requireContext()).apply {
        radius = dp(14).toFloat()
        cardElevation = 0f
        strokeWidth = dp(1)
        setStrokeColor(ContextCompat.getColor(context, R.color.color_border))
        setCardBackgroundColor(ContextCompat.getColor(context, R.color.color_surface_container))
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(13), dp(12), dp(13), dp(12))
        }
        val top = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val title = if (txn.kind == "sale_order" || txn.kind == "purchase_order") {
            txn.number.takeIf(String::isNotBlank)?.let { getString(R.string.home_order_reference, it) }
                ?: getString(if (txn.kind == "sale_order") R.string.home_document_type_sale_order else R.string.home_document_type_purchase_order)
        } else if (txn.kind == "payin" || txn.kind == "payout") {
            txn.number.takeIf(String::isNotBlank)?.let { getString(R.string.home_payment_reference, it) }
                ?: getString(if (txn.kind == "payin") R.string.home_document_type_payin else R.string.home_document_type_payout)
        } else if (txn.kind == "purchase") {
            txn.number.takeIf(String::isNotBlank)?.let { getString(R.string.home_purchase_reference, it) }
                ?: getString(R.string.home_document_type_purchase)
        } else if (txn.kind == "expense") {
            txn.number.takeIf(String::isNotBlank)?.let { getString(R.string.home_expense_reference, it) }
                ?: getString(R.string.home_document_type_expense)
        } else if (txn.kind == "other_income") {
            txn.number.takeIf(String::isNotBlank)?.let { getString(R.string.home_other_income_reference, it) }
                ?: getString(R.string.home_document_type_other_income)
        } else if (txn.kind == "journal") {
            txn.number.takeIf(String::isNotBlank)?.let { getString(R.string.home_journal_reference, it) }
                ?: getString(R.string.home_document_type_journal)
        } else if (txn.kind == "debit_note") {
            txn.number.takeIf(String::isNotBlank)?.let { getString(R.string.home_invoice_number, it) }
                ?: getString(R.string.report_debit_note)
        } else txn.number.takeIf(String::isNotBlank)?.let {
            getString(R.string.home_invoice_number, it)
        } ?: getString(if (txn.kind == "sale") R.string.home_document_type_sale else R.string.home_document_type_credit_note)
        val name = text(
            title,
            R.style.TextAppearance_Hisab_Title,
        )
        top.addView(name, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        top.addView(text(txn.date, R.style.TextAppearance_Hisab_Label))
        content.addView(top)
        (txn.partyName ?: txn.secondaryText)?.takeIf(String::isNotBlank)?.let { supportingText ->
            val displayText = if (txn.partyName != null) masterRecordName(supportingText) else supportingText
            content.addView(text(displayText, R.style.TextAppearance_Hisab_Label).apply {
                setPadding(0, dp(5), 0, 0)
            })
        }
        val middle = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(8))
        }
        val kind = text(getString(when (txn.kind) {
            "sale" -> R.string.home_document_type_sale
            "sale_order" -> R.string.home_document_type_sale_order
            "purchase_order" -> R.string.home_document_type_purchase_order
            "expense" -> R.string.home_document_type_expense
            "other_income" -> R.string.home_document_type_other_income
            "journal" -> R.string.home_document_type_journal
            "payin" -> R.string.home_document_type_payin
            "payout" -> R.string.home_document_type_payout
            "purchase" -> R.string.home_document_type_purchase
            "debit_note" -> R.string.report_debit_note
            else -> R.string.home_document_type_credit_note
        }), R.style.TextAppearance_Hisab_Label)
        middle.addView(kind, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        middle.addView(text(
            if (txn.mode.isBlank() || txn.kind == "credit_note") "" else getString(R.string.home_payment_mode, displayName(txn.mode)),
            R.style.TextAppearance_Hisab_Label,
        ))
        content.addView(middle)
        HomeTransactionActionPolicy.settlementStatus(txn.kind, txn.mode)?.let { status ->
            val label = when (status) {
                HomeTransactionActionPolicy.SettlementStatus.PAID_AT_SALE -> getString(R.string.home_transaction_paid_at_sale)
                HomeTransactionActionPolicy.SettlementStatus.CREDIT_SALE -> when (
                    HomeTransactionActionPolicy.invoiceStatus(txn.outstandingPaise, txn.invoiceStatus)
                ) {
                    HomeTransactionActionPolicy.InvoiceStatus.PAID -> getString(R.string.home_transaction_invoice_paid)
                    HomeTransactionActionPolicy.InvoiceStatus.CREDITED -> getString(R.string.home_transaction_invoice_credited)
                    HomeTransactionActionPolicy.InvoiceStatus.PARTIAL -> getString(
                        R.string.home_transaction_invoice_partially_paid,
                        money(txn.outstandingPaise ?: 0L),
                    )
                    HomeTransactionActionPolicy.InvoiceStatus.PARTIAL_CREDIT -> getString(
                        R.string.home_transaction_invoice_partially_credited,
                        money(txn.outstandingPaise ?: 0L),
                    )
                    HomeTransactionActionPolicy.InvoiceStatus.UNPAID -> getString(
                        R.string.home_transaction_invoice_unpaid,
                        money(txn.outstandingPaise ?: 0L),
                    )
                    HomeTransactionActionPolicy.InvoiceStatus.OUTSTANDING -> getString(
                        R.string.home_transaction_invoice_outstanding,
                        money(txn.outstandingPaise ?: 0L),
                    )
                    null -> getString(R.string.home_transaction_credit_sale)
                }
            }
            content.addView(text(label, R.style.TextAppearance_Hisab_Label).apply {
                setPadding(0, 0, 0, dp(6))
            })
        }
        HomeTransactionActionPolicy.creditNoteRefundStatus(txn.kind, txn.mode)?.let { status ->
            val label = when (status) {
                HomeTransactionActionPolicy.CreditNoteRefundStatus.CREDITED_TO_PARTY ->
                    getString(R.string.home_credit_note_credited_to_party)
                HomeTransactionActionPolicy.CreditNoteRefundStatus.REFUNDED ->
                    getString(R.string.home_credit_note_refunded_via, displayName(txn.mode))
            }
            content.addView(text(label, R.style.TextAppearance_Hisab_Label).apply {
                setPadding(0, 0, 0, dp(6))
            })
        }
        HomeTransactionActionPolicy.orderStatus(txn.kind, txn.orderStatus)?.let {
            val statusLabel = if (txn.kind == "purchase_order") R.string.home_transaction_purchase_order_open else R.string.home_transaction_order_open
            content.addView(text(getString(statusLabel), R.style.TextAppearance_Hisab_Label).apply {
                setPadding(0, 0, 0, dp(6))
            })
        }
        HomeTransactionActionPolicy.paymentStatus(txn.kind, txn.paymentStatus)?.let { status ->
            val label = when (status) {
                HomeTransactionActionPolicy.PaymentStatus.PAYIN_USED -> getString(R.string.home_transaction_payin_used)
                HomeTransactionActionPolicy.PaymentStatus.PAYIN_UNUSED -> getString(R.string.home_transaction_payin_unused)
                HomeTransactionActionPolicy.PaymentStatus.PAYIN_PARTIAL -> getString(
                    R.string.home_transaction_payin_partial,
                    money(txn.outstandingPaise ?: 0L),
                )
                HomeTransactionActionPolicy.PaymentStatus.PAYOUT_USED -> getString(R.string.home_transaction_payout_used)
                HomeTransactionActionPolicy.PaymentStatus.PAYOUT_UNUSED -> getString(R.string.home_transaction_payout_unused)
                HomeTransactionActionPolicy.PaymentStatus.PAYOUT_PARTIAL -> getString(
                    R.string.home_transaction_payout_partial,
                    money(txn.outstandingPaise ?: 0L),
                )
            }
            content.addView(text(label, R.style.TextAppearance_Hisab_Label).apply {
                setPadding(0, 0, 0, dp(6))
            })
        }
        HomeTransactionActionPolicy.purchaseStatus(txn.kind, txn.purchaseStatus, txn.mode)?.let { status ->
            val label = when (status) {
                HomeTransactionActionPolicy.PurchaseStatus.PAID -> getString(R.string.home_transaction_purchase_paid)
                HomeTransactionActionPolicy.PurchaseStatus.CREDITED -> getString(R.string.home_transaction_purchase_credited)
                HomeTransactionActionPolicy.PurchaseStatus.PARTIAL -> getString(
                    R.string.home_transaction_purchase_partial,
                    money(txn.outstandingPaise ?: 0L),
                )
                HomeTransactionActionPolicy.PurchaseStatus.PARTIAL_CREDIT -> getString(
                    R.string.home_transaction_purchase_partial_credit,
                    money(txn.outstandingPaise ?: 0L),
                )
                HomeTransactionActionPolicy.PurchaseStatus.UNPAID -> getString(
                    R.string.home_transaction_purchase_unpaid,
                    money(txn.outstandingPaise ?: 0L),
                )
                HomeTransactionActionPolicy.PurchaseStatus.SETTLEMENT_UNAVAILABLE ->
                    getString(R.string.home_transaction_purchase_settlement_unavailable)
            }
            content.addView(text(label, R.style.TextAppearance_Hisab_Label).apply {
                setPadding(0, 0, 0, dp(6))
            })
        }
        if (txn.kind == "expense" || txn.kind == "other_income") {
            content.addView(text(getString(R.string.home_transaction_recorded), R.style.TextAppearance_Hisab_Label).apply {
                setPadding(0, 0, 0, dp(6))
            })
        }
        fun amountRow(label: String, amountPaise: Long, emphasized: Boolean) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            row.addView(text(label, R.style.TextAppearance_Hisab_Label), LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                1f,
            ))
            row.addView(text(
                money(amountPaise),
                if (emphasized) R.style.TextAppearance_Hisab_Title else R.style.TextAppearance_Hisab_Label,
            ))
            content.addView(row)
        }
        amountRow(getString(R.string.report_total), txn.totalPaise, emphasized = true)
        HomeTransactionActionPolicy.transactionAmountSummary(
            kind = txn.kind,
            paymentMode = txn.mode,
            outstandingPaise = txn.outstandingPaise,
            savedInvoiceStatus = txn.invoiceStatus,
            savedPurchaseStatus = txn.purchaseStatus,
            savedPaymentStatus = txn.paymentStatus,
        )?.let { summary ->
            val label = when (summary.label) {
                HomeTransactionActionPolicy.AmountLabel.BALANCE -> getString(R.string.report_balance)
                HomeTransactionActionPolicy.AmountLabel.UNUSED -> getString(R.string.home_transaction_unused)
            }
            amountRow(label, summary.amountPaise, emphasized = false)
        }
        val actions = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, 0)
        }
        fun actionButton(label: Int, action: () -> Unit) {
            actions.addView(MaterialButton(context).apply {
                text = getString(label)
                isAllCaps = false
                minHeight = dp(44)
                minWidth = dp(48)
                setPadding(dp(8), 0, dp(8), 0)
                setOnClickListener { action() }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)).apply {
                marginStart = dp(4)
            })
        }
        val availableActions = HomeTransactionActionPolicy.actions(
            txn.kind,
            txn.saleRef,
            hasParty = txn.partyId?.let { id -> parties.any { it.id == id } } == true,
        )
        val saleRef = txn.saleRef
        if (HomeTransactionActionPolicy.Action.PRINT_BILL in availableActions && saleRef != null) {
            actionButton(R.string.home_print_bill) { shell.printOrShareSaleBill(saleRef, share = false) }
            actionButton(R.string.home_share_bill) { shell.printOrShareSaleBill(saleRef, share = true) }
        }
        actionButton(R.string.home_transaction_actions) { showTransactionActions(txn) }
        content.addView(actions)
        addView(content)
        val party = txn.partyId?.let { partyId -> parties.firstOrNull { it.id == partyId } }
        if (party != null) {
            isClickable = true
            isFocusable = true
            setOnClickListener { shell.openPartyDetails(party) }
            contentDescription = getString(R.string.home_transaction_party_content_description, masterRecordName(party.name))
        }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(8)
        }
    }

    private fun showTransactionActions(txn: Transaction) {
        val party = txn.partyId?.let { id -> parties.firstOrNull { it.id == id } }
        val actions = HomeTransactionActionPolicy.actions(txn.kind, txn.saleRef, party != null)
        val labels = actions.map { action ->
            getString(when (action) {
                HomeTransactionActionPolicy.Action.OPEN_PARTY -> R.string.home_transaction_open_party
                HomeTransactionActionPolicy.Action.PRINT_BILL -> R.string.home_print_bill
                HomeTransactionActionPolicy.Action.SHARE_BILL -> R.string.home_share_bill
                HomeTransactionActionPolicy.Action.OPEN_SALES_REGISTER -> R.string.home_transaction_open_report
                HomeTransactionActionPolicy.Action.OPEN_ORDER_REGISTER -> R.string.report_order_transactions
                HomeTransactionActionPolicy.Action.OPEN_DAY_BOOK -> R.string.home_transaction_open_day_book
                HomeTransactionActionPolicy.Action.OPEN_PURCHASE_REGISTER -> R.string.report_purchase_register
                HomeTransactionActionPolicy.Action.OPEN_GST_TRANSACTION_REGISTER -> R.string.report_gst_transactions
                HomeTransactionActionPolicy.Action.OPEN_EXPENSE_REGISTER -> R.string.report_expense_transactions
                HomeTransactionActionPolicy.Action.OPEN_OTHER_INCOME_REGISTER -> R.string.report_other_income
            })
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(txn.number.takeIf(String::isNotBlank)?.let { getString(R.string.home_invoice_number, it) }
                ?: getString(R.string.home_recent_transactions))
            .setItems(labels.toTypedArray()) { _, which ->
                when (actions[which]) {
                    HomeTransactionActionPolicy.Action.OPEN_PARTY -> party?.let(shell::openPartyDetails)
                    HomeTransactionActionPolicy.Action.PRINT_BILL -> txn.saleRef?.let { shell.printOrShareSaleBill(it, share = false) }
                    HomeTransactionActionPolicy.Action.SHARE_BILL -> txn.saleRef?.let { shell.printOrShareSaleBill(it, share = true) }
                    HomeTransactionActionPolicy.Action.OPEN_SALES_REGISTER -> shell.openBookReport(BookReportKind.SALES_REGISTER)
                    HomeTransactionActionPolicy.Action.OPEN_ORDER_REGISTER -> shell.openBookReport(BookReportKind.ORDER_TRANSACTIONS)
                    HomeTransactionActionPolicy.Action.OPEN_DAY_BOOK -> shell.openBookReport(BookReportKind.DAY_BOOK)
                    HomeTransactionActionPolicy.Action.OPEN_PURCHASE_REGISTER -> shell.openBookReport(BookReportKind.PURCHASE_REGISTER)
                    HomeTransactionActionPolicy.Action.OPEN_GST_TRANSACTION_REGISTER -> shell.openBookReport(BookReportKind.GST_TRANSACTIONS)
                    HomeTransactionActionPolicy.Action.OPEN_EXPENSE_REGISTER -> shell.openBookReport(BookReportKind.EXPENSE_TRANSACTIONS)
                    HomeTransactionActionPolicy.Action.OPEN_OTHER_INCOME_REGISTER -> shell.openBookReport(BookReportKind.OTHER_INCOME_TRANSACTIONS)
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun partyCard(party: PosApi.Party): View = MaterialCardView(requireContext()).apply {
        radius = dp(14).toFloat()
        cardElevation = 0f
        strokeWidth = dp(1)
        setStrokeColor(ContextCompat.getColor(context, R.color.color_border))
        setCardBackgroundColor(ContextCompat.getColor(context, R.color.color_surface_container))
        isClickable = true
        isFocusable = true
        setOnClickListener { shell.openPartyDetails(party) }
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(11), dp(12), dp(11))
        }
        val left = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val nameRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        nameRow.addView(text(masterRecordName(party.name), R.style.TextAppearance_Hisab_Title),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (party.networkLinked) {
            nameRow.addView(text(getString(R.string.party_network_marker), R.style.TextAppearance_Hisab_Label).apply {
                setTextColor(ContextCompat.getColor(context, R.color.color_brand_navy))
            })
        }
        left.addView(nameRow)
        left.addView(text(
            displayName(party.partyType),
            R.style.TextAppearance_Hisab_Label,
        ))
        left.addView(text(
            party.lastTransactionDate?.let { getString(R.string.home_party_last_transaction, displayDate(it)) }
                ?: getString(R.string.home_party_no_transactions),
            R.style.TextAppearance_Hisab_Label,
        ))
        row.addView(left, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val amount = balances[party.id]
        val balanceColumn = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END }
        val amountText = text(
            if (!balancesAvailable) getString(R.string.home_balance_unavailable)
            else money(amount ?: 0L),
            R.style.TextAppearance_Hisab_Title,
        ).apply {
            if (balancesAvailable && (amount ?: 0L) > 0L) setTextColor(ContextCompat.getColor(
                context,
                if (party.partyType == "customer") R.color.color_credit else R.color.color_debit,
            ))
        }
        balanceColumn.addView(amountText)
        balanceColumn.addView(text(
            getString(when {
                !balancesAvailable -> R.string.home_balance_unavailable
                amount == null || amount == 0L -> R.string.home_party_settled
                party.partyType == "customer" && amount > 0L -> R.string.home_balance_get
                party.partyType == "supplier" && amount > 0L -> R.string.home_balance_give
                party.partyType == "customer" -> R.string.home_customer_credit
                else -> R.string.home_supplier_advance
            }),
            R.style.TextAppearance_Hisab_Label,
        ))
        row.addView(balanceColumn)
        addView(row)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(8)
        }
    }

    private fun linkRow(parent: LinearLayout, label: Int, action: () -> Unit) {
        val button = MaterialButton(requireContext(), null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = getString(label)
            isAllCaps = false
            minHeight = dp(48)
            setOnClickListener { action() }
        }
        parent.addView(button)
    }

    private fun showFilter() {
        val labels = if (activeTab == R.id.home_tab_parties) {
            arrayOf(getString(R.string.home_filter_all), getString(R.string.home_filter_customers), getString(R.string.home_filter_suppliers))
        } else {
            arrayOf(
                getString(R.string.home_filter_all),
                getString(R.string.home_filter_sales),
                getString(R.string.home_filter_credit_notes),
                getString(R.string.home_filter_purchase_returns),
            )
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.home_filter_content_description)
            .setSingleChoiceItems(labels, filter) { dialog, selected ->
                filter = selected
                renderContent()
                dialog.dismiss()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private data class InvoiceBalance(val outstandingPaise: Long, val status: String)
    private data class PurchaseBalance(val outstandingPaise: Long, val status: String, val partyId: Int?, val partyName: String?)

    private fun parseInvoiceBalances(raw: String?): Map<String, InvoiceBalance> {
        if (raw.isNullOrBlank()) return emptyMap()
        val rows = runCatching { JSONObject(raw).optJSONArray("invoices") }.getOrNull() ?: return emptyMap()
        return buildMap {
            for (index in 0 until rows.length()) {
                val row = rows.optJSONObject(index) ?: continue
                val ref = row.optString("sale_ref").takeUnless { it.isBlank() || it == "null" } ?: continue
                if (row.has("outstanding_paise") && !row.isNull("outstanding_paise")) {
                    val amount = row.optLong("outstanding_paise", -1L)
                    if (amount >= 0L) put(ref, InvoiceBalance(amount, row.optString("status")))
                }
            }
        }
    }

    private fun parsePurchaseBalances(raw: String?): Map<Int, PurchaseBalance> {
        if (raw.isNullOrBlank()) return emptyMap()
        val rows = runCatching { JSONObject(raw).optJSONArray("purchases") }.getOrNull() ?: return emptyMap()
        return buildMap {
            for (index in 0 until rows.length()) {
                val row = rows.optJSONObject(index) ?: continue
                val id = row.optInt("purchase_id", -1)
                val outstanding = row.optLong("outstanding_paise", -1L)
                val status = row.optString("status").takeUnless { it.isBlank() || it == "null" }
                if (id > 0 && outstanding >= 0L && status != null) {
                    put(id, PurchaseBalance(
                        outstandingPaise = outstanding,
                        status = status,
                        partyId = row.optInt("party_id").takeIf { !row.isNull("party_id") && it > 0 },
                        partyName = row.optString("party_name").takeUnless { it.isBlank() || it == "null" },
                    ))
                }
            }
        }
    }

    private fun hasReportArrays(raw: String?, requiredArrays: List<String>): Boolean {
        if (raw.isNullOrBlank()) return false
        return runCatching {
            val payload = JSONObject(raw)
            requiredArrays.all { payload.optJSONArray(it) != null }
        }.getOrDefault(false)
    }

    private fun parseTransactions(
        raw: String?,
        invoiceBalances: Map<String, InvoiceBalance> = emptyMap(),
        openOrdersRaw: String? = null,
        partyTransactionsRaw: String? = null,
        purchasesRaw: String? = null,
        expenseTransactionsRaw: String? = null,
        otherIncomeTransactionsRaw: String? = null,
        gstTransactionsRaw: String? = null,
    ): List<Transaction>? = runCatching {
        val docs = JSONObject(raw.orEmpty()).optJSONArray("documents")
            ?: error("Sales response is missing documents")
        val sales = List(docs.length()) { index ->
            val doc = docs.getJSONObject(index)
            val saleRef = doc.optString("sale_ref").takeIf { it.isNotBlank() && it != "null" }
            Transaction(
                kind = doc.optString("document_type"),
                number = VoucherReferenceDisplayPolicy.reference(doc.optString("document_no"))
                    ?: VoucherReferenceDisplayPolicy.reference(doc.optString("document_ref")).orEmpty(),
                businessDate = doc.optString("document_date").take(10),
                date = displayTransactionDate(doc.optString("document_date")),
                mode = doc.optString("payment_mode").takeUnless { it == "null" }.orEmpty(),
                totalPaise = doc.optLong("total_paise"),
                outstandingPaise = saleRef?.let(invoiceBalances::get)?.outstandingPaise,
                invoiceStatus = saleRef?.let(invoiceBalances::get)?.status,
                orderStatus = null,
                saleRef = saleRef,
                partyId = doc.optInt("party_id").takeIf { !doc.isNull("party_id") && it > 0 },
                partyName = doc.optString("party_name").takeUnless { it == "null" || it.isBlank() },
            )
        }
        val orderRows = runCatching { JSONObject(openOrdersRaw.orEmpty()).optJSONArray("orders") }.getOrNull()
        val orders = orderRows?.let { rows -> List(rows.length()) { index ->
            val row = rows.optJSONObject(index) ?: return@List null
            val status = row.optString("status")
            val orderType = row.optString("order_type")
            if (HomeTransactionActionPolicy.orderStatus("sale_order", status) == null || orderType != "sale") {
                return@List null
            }
            val date = row.optString("order_date").take(10)
            Transaction(
                kind = "sale_order",
                number = VoucherReferenceDisplayPolicy.reference(row.optString("client_ref")).orEmpty(),
                businessDate = date,
                date = date.let(::displayDate),
                mode = "",
                totalPaise = row.optLong("subtotal_paise"),
                outstandingPaise = row.optLong("outstanding_paise", -1L).takeIf { it >= 0L },
                invoiceStatus = null,
                orderStatus = status,
                saleRef = null,
                partyId = row.optInt("party_id").takeIf { !row.isNull("party_id") && it > 0 },
                partyName = row.optString("party_name").takeUnless { it == "null" || it.isBlank() },
            )
        }.filterNotNull() } ?: emptyList()
        val purchaseOrders = orderRows?.let { rows -> List(rows.length()) { index ->
            val row = rows.optJSONObject(index) ?: return@List null
            val status = row.optString("status")
            val orderType = row.optString("order_type")
            if (HomeTransactionActionPolicy.orderStatus("purchase_order", status) == null || orderType != "purchase") {
                return@List null
            }
            val date = row.optString("order_date").take(10)
            Transaction(
                kind = "purchase_order",
                number = VoucherReferenceDisplayPolicy.reference(row.optString("client_ref")).orEmpty(),
                businessDate = date,
                date = date.let(::displayDate),
                mode = "",
                totalPaise = row.optLong("subtotal_paise"),
                outstandingPaise = null,
                invoiceStatus = null,
                orderStatus = status,
                saleRef = null,
                partyId = row.optInt("party_id").takeIf { !row.isNull("party_id") && it > 0 },
                partyName = row.optString("party_name").takeUnless { it == "null" || it.isBlank() },
            )
        }.filterNotNull() } ?: emptyList()
        val partyTxnRows = runCatching { JSONObject(partyTransactionsRaw.orEmpty()).optJSONArray("transactions") }.getOrNull()
        val partyTxnCards = partyTxnRows?.let { rows -> List(rows.length()) { index ->
            val row = rows.optJSONObject(index) ?: return@List null
            val kind = when (row.optString("kind")) {
                "receipt" -> "payin"
                "payment" -> "payout"
                else -> return@List null
            }
            val date = row.optString("transaction_date").take(10)
            val amount = row.optLong("amount_paise", -1L)
            if (amount < 0L) return@List null
            val unused = row.optLong("unused_paise", -1L)
            Transaction(
                kind = kind,
                number = VoucherReferenceDisplayPolicy.reference(row.optString("client_ref")).orEmpty(),
                businessDate = date,
                date = date.let(::displayDate),
                mode = row.optString("mode").takeUnless { it == "null" }.orEmpty(),
                totalPaise = amount,
                outstandingPaise = unused.takeIf { it >= 0L },
                invoiceStatus = null,
                orderStatus = null,
                saleRef = null,
                partyId = row.optInt("party_id").takeIf { !row.isNull("party_id") && it > 0 },
                partyName = row.optString("party_name").takeUnless { it == "null" || it.isBlank() },
                paymentStatus = row.optString("status").takeUnless { it == "null" || it.isBlank() },
            )
        }.filterNotNull() } ?: emptyList()
        val purchaseBalances = parsePurchaseBalances(partyTransactionsRaw)
        val purchaseRows = runCatching { JSONObject(purchasesRaw.orEmpty()).optJSONArray("purchases") }.getOrNull()
        val purchaseCards = purchaseRows?.let { rows -> List(rows.length()) { index ->
            val row = rows.optJSONObject(index) ?: return@List null
            val date = row.optString("invoice_date").take(10)
            val purchaseId = row.optInt("purchase_id", -1)
            val balance = purchaseBalances[purchaseId]
            val mode = row.optString("payment_mode").takeUnless { it == "null" }.orEmpty()
            Transaction(
                kind = "purchase",
                number = row.optString("supplier_inv_no").takeUnless { it == "null" }.orEmpty(),
                businessDate = date,
                date = date.let(::displayDate),
                mode = mode,
                totalPaise = row.optLong("total_paise"),
                outstandingPaise = balance?.outstandingPaise,
                invoiceStatus = null,
                orderStatus = null,
                saleRef = null,
                partyId = balance?.partyId,
                partyName = balance?.partyName ?: row.optString("supplier_name").takeUnless { it == "null" || it.isBlank() },
                purchaseStatus = balance?.status,
            )
        }.filterNotNull() } ?: emptyList()
        val expenseRows = runCatching { JSONObject(expenseTransactionsRaw.orEmpty()).optJSONArray("transactions") }.getOrNull()
        val expenseCards = expenseRows?.let { rows -> List(rows.length()) { index ->
            val row = rows.optJSONObject(index) ?: return@List null
            val date = row.optString("txn_date").take(10)
            val amount = row.optLong("amount_paise", -1L)
            if (date.isBlank() || amount < 0L) return@List null
            Transaction(
                kind = "expense",
                number = VoucherReferenceDisplayPolicy.reference(row.optString("client_ref")).orEmpty(),
                businessDate = date,
                date = date.let(::displayDate),
                mode = row.optString("mode").takeUnless { it == "null" }.orEmpty(),
                totalPaise = amount,
                outstandingPaise = null,
                invoiceStatus = null,
                orderStatus = null,
                saleRef = null,
                partyId = null,
                partyName = null,
                secondaryText = row.optString("category_name").takeUnless { it == "null" || it.isBlank() },
            )
        }.filterNotNull() } ?: emptyList()
        val otherIncomeRows = runCatching { JSONObject(otherIncomeTransactionsRaw.orEmpty()).optJSONArray("transactions") }.getOrNull()
        val otherIncomeCards = otherIncomeRows?.let { rows -> List(rows.length()) { index ->
            val row = rows.optJSONObject(index) ?: return@List null
            val date = row.optString("txn_date").take(10)
            val amount = row.optLong("amount_paise", -1L)
            if (date.isBlank() || amount < 0L) return@List null
            Transaction(
                kind = "other_income",
                number = VoucherReferenceDisplayPolicy.reference(row.optString("client_ref")).orEmpty(),
                businessDate = date,
                date = date.let(::displayDate),
                mode = row.optString("mode").takeUnless { it == "null" }.orEmpty(),
                totalPaise = amount,
                outstandingPaise = null,
                invoiceStatus = null,
                orderStatus = null,
                saleRef = null,
                partyId = null,
                partyName = null,
                secondaryText = row.optString("narration").takeUnless { it == "null" || it.isBlank() },
            )
        }.filterNotNull() } ?: emptyList()
        val gstTransactionRows = runCatching {
            JSONObject(gstTransactionsRaw.orEmpty()).optJSONArray("transactions")
        }.getOrNull()
        val debitNoteCards = gstTransactionRows?.let { rows -> List(rows.length()) { index ->
            val row = rows.optJSONObject(index) ?: return@List null
            if (row.optString("document_type") != "debit_note") return@List null
            val date = row.optString("document_date").take(10)
            val amount = row.optLong("total_paise", -1L)
            if (date.isBlank() || amount < 0L) return@List null
            Transaction(
                kind = "debit_note",
                number = VoucherReferenceDisplayPolicy.reference(row.optString("document_no"))
                    ?: VoucherReferenceDisplayPolicy.reference(row.optString("document_ref")).orEmpty(),
                businessDate = date,
                date = date.let(::displayDate),
                mode = "",
                totalPaise = amount,
                outstandingPaise = null,
                invoiceStatus = null,
                orderStatus = null,
                saleRef = null,
                partyId = null,
                partyName = row.optString("counterparty_name")
                    .takeUnless { it == "null" || it.isBlank() },
            )
        }.filterNotNull() } ?: emptyList()
        (sales + orders + purchaseOrders + partyTxnCards + purchaseCards + expenseCards + otherIncomeCards + debitNoteCards)
            .sortedBy { it.businessDate }
    }.getOrNull()

    private fun money(paise: Long): String = IndianNumberPolicy.currencyFromPaise(paise)

    private fun displayDate(value: String): String = IndianDatePolicy.display(value)

    private fun displayTransactionDate(timestamp: String): String {
        val date = timestamp.take(10)
        val base = displayDate(date)
        if (PosApi.cachedShopForCurrentScope()?.addTimeOnTransactions != true) return base

        val isUtc = timestamp.endsWith("Z", ignoreCase = true)
        val inputPatterns = if (isUtc) {
            listOf("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", "yyyy-MM-dd'T'HH:mm:ss'Z'")
        } else {
            listOf("yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd'T'HH:mm:ss")
        }
        val parsed = inputPatterns.firstNotNullOfOrNull { pattern ->
            runCatching {
                SimpleDateFormat(pattern, Locale.ROOT).apply {
                    isLenient = false
                    timeZone = TimeZone.getTimeZone(if (isUtc) "UTC" else "Asia/Kolkata")
                }.parse(timestamp)
            }.getOrNull()
        } ?: return base
        val time = SimpleDateFormat("h:mm a", Locale.getDefault()).apply {
            timeZone = TimeZone.getTimeZone("Asia/Kolkata")
        }.format(parsed)
        return "$base · $time"
    }

    private fun dateKey(calendar: Calendar): String {
        val formatter = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).apply {
            timeZone = TimeZone.getTimeZone("Asia/Kolkata")
        }
        return formatter.format(calendar.time)
    }

    private fun text(value: String, appearance: Int): TextView = TextView(requireContext()).apply {
        text = value
        setTextAppearance(appearance)
        maxLines = 2
        ellipsize = android.text.TextUtils.TruncateAt.END
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private companion object {
        const val KEY_ACTIVE_TAB = "home_active_content_tab"
    }
}
