package com.example.pos.sync

import android.content.Context
import androidx.room.withTransaction
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.pos.data.CachedPartyEntity
import com.example.pos.data.LocalLedgerAccountEntity
import com.example.pos.data.LocalFifoLotEntity
import com.example.pos.data.LocalPurchaseOrderEntity
import com.example.pos.data.LocalPurchaseOrderLineEntity
import com.example.pos.data.LocalProductGstRateEntity
import com.example.pos.data.LocalBootstrapStateEntity
import com.example.pos.data.LocalShopSnapshotEntity
import com.example.pos.data.LocalShopSnapshotPolicy
import com.example.pos.data.PosDb
import com.example.pos.data.ReportSnapshotStore
import com.example.pos.data.ReportSnapshotEntity
import com.example.pos.geofence.PartyGeofenceManager
import com.example.pos.net.PosApi
import com.example.pos.ledger.LocalPartyTaxStatePolicy
import com.example.pos.ledger.PartyTaxState
import com.example.pos.ledger.LocalInvoiceNumberPolicy
import com.example.pos.ledger.LocalVoucherCounterReadinessPolicy
import com.example.pos.ledger.ProductGstRatePolicy
import com.example.pos.ledger.LocalLedgerRepository
import com.example.pos.ledger.LocalJournalVoucherDraft
import com.example.pos.ui.shell.ExpenseCategorySnapshotPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import org.json.JSONObject

/** Refreshes the local catalogue, party list and reports without writing financial records. */
class ReportRefreshWorker(context: Context, params: WorkerParameters) :
    CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        return when (val outcome = WorkerRetryPolicy.capture { refreshCompanySnapshots() }) {
            is WorkerRetryPolicy.Outcome.Success -> outcome.value
            WorkerRetryPolicy.Outcome.Retry -> Result.retry()
        }
    }

    private suspend fun refreshCompanySnapshots(): Result {
        PosApi.restoreSession(applicationContext)
        if (!PosApi.signedIn || (!PosApi.isAdmin && !PosApi.isSalesUser)) return Result.success()
        val scope = PosApi.customerCacheScope ?: return Result.success()
        val db = PosDb.get(applicationContext)
        withContext(Dispatchers.IO) { PosDb.switchCatalogScope(applicationContext, scope) }
        val dao = db.dao()
        val bootstrapWasReady = dao.localBootstrapState(scope)?.ready == true
        var failed = false

        val shop = try {
            withContext(Dispatchers.IO) { PosApi.fetchShop() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (shop != null && shop.companyId == scope && scope == PosApi.customerCacheScope) {
            val snapshot = runCatching {
                LocalShopSnapshotPolicy.validate(
                    scope,
                    LocalShopSnapshotEntity(
                        scope = scope,
                        companyId = scope,
                        settingsJson = shop.snapshotJson,
                        capturedAtMillis = System.currentTimeMillis(),
                    ),
                )
            }.getOrNull()
            if (snapshot != null) {
                withContext(Dispatchers.IO) { dao.replaceLocalShopSnapshot(snapshot) }
            } else {
                failed = true
            }
        } else {
            failed = true
        }

        var catalogSnapshotInstalled = false
        val products = if (PosApi.isAdmin) try {
            withContext(Dispatchers.IO) { PosApi.fetchProducts() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } else null
        if (PosApi.isAdmin && products != null && scope == PosApi.customerCacheScope) {
            catalogSnapshotInstalled = withContext(Dispatchers.IO) {
                dao.replaceCatalogWhenSalesQueueIsClear(scope, products)
            }
        } else if (PosApi.isAdmin) {
            failed = true
        }

        if (PosApi.isAdmin && scope == PosApi.customerCacheScope) {
            val purchaseSources = try {
                withContext(Dispatchers.IO) { PosApi.fetchPurchaseOrderSources() }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (purchaseSources == null) {
                failed = true
            } else {
                val (headers, sourceLines) = purchaseSources
                val headerIds = headers.mapTo(HashSet()) { it.id }
                val lineCounts = sourceLines.groupingBy { it.orderId }.eachCount()
                val valid = headers.all {
                    it.orderType == "purchase" && it.documentKind == "order" &&
                        it.status in setOf("open", "cancelled") && it.id.isNotBlank() &&
                        it.id.length <= 128 && it.clientRef.isNotBlank() && it.clientRef.length <= 128 &&
                        it.partyId > 0 && it.partyName.isNotBlank() &&
                        runCatching { LocalDate.parse(it.orderDate) }.isSuccess &&
                        it.subtotalPaise in 0..9_007_199_254_740_991L
                } && headers.map { it.id }.toSet().size == headers.size &&
                    sourceLines.all { line ->
                        line.orderId in headerIds && line.lineNumber > 0 &&
                            line.productId.isNotBlank() && line.productId.length <= 128 &&
                            line.productName.isNotBlank() && line.productName.length <= 200 &&
                            line.unit.isNotBlank() && line.unit.length <= 50 &&
                            line.quantityMilli in 1..100_000_000_000L &&
                            line.unitPricePaise in 0..9_007_199_254_740_991L
                    } && sourceLines.map { it.orderId to it.lineNumber }.toSet().size == sourceLines.size &&
                    headers.all { header -> (lineCounts[header.id] ?: 0) > 0 }
                if (!valid) {
                    failed = true
                } else if (scope == PosApi.customerCacheScope) {
                    val now = System.currentTimeMillis()
                    val orderRows = headers.map { order ->
                        LocalPurchaseOrderEntity(
                            scope = scope,
                            orderId = order.id,
                            clientRef = order.clientRef,
                            supplierId = order.partyId,
                            orderDate = order.orderDate,
                            documentKind = order.documentKind,
                            documentNumber = order.documentNumber,
                            status = order.status,
                            sourceJson = JSONObject()
                                .put("party_name", order.partyName)
                                .put("delivery_date", order.deliveryDate ?: JSONObject.NULL)
                                .put("subtotal_paise", order.subtotalPaise)
                                .toString(),
                            fetchedAtMillis = now,
                        )
                    }
                    val lineRows = sourceLines.map { line ->
                        LocalPurchaseOrderLineEntity(
                            scope = scope,
                            orderId = line.orderId,
                            lineNumber = line.lineNumber,
                            productId = line.productId,
                            productName = line.productName,
                            unit = line.unit,
                            quantityMilli = line.quantityMilli,
                            unitPricePaise = line.unitPricePaise,
                        )
                    }
                    // Keep the source snapshot unchanged once any GRN has captured PO evidence.
                    withContext(Dispatchers.IO) {
                        db.withTransaction {
                            if (dao.localGrnCount(scope) == 0) {
                                dao.clearLocalPurchaseOrders(scope)
                                orderRows.forEach { dao.insertLocalPurchaseOrder(it) }
                                if (lineRows.isNotEmpty()) dao.insertLocalPurchaseOrderLines(lineRows)
                            }
                        }
                    }
                }
            }
        }

        var gstRateSnapshotInstalled = false
        if (PosApi.isAdmin) {
            val productRates = try {
                withContext(Dispatchers.IO) { PosApi.fetchOfflineProductGstRates() }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (productRates != null && scope == PosApi.customerCacheScope) {
                try {
                    withContext(Dispatchers.IO) { dao.mergeLocalProductGstRates(scope, productRates) }
                    gstRateSnapshotInstalled = true
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    failed = true
                }
            } else {
                failed = true
            }
        }

        // Local voucher lines reference this company-scoped chart. Fetch the
        // Worker-owned account definitions instead of maintaining a second,
        // potentially drifting account-name/type list in Android.
        if (PosApi.isAdmin) {
            val journalAccounts = try {
                withContext(Dispatchers.IO) { PosApi.fetchJournalAccounts() }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (journalAccounts != null && journalAccounts.isNotEmpty() && scope == PosApi.customerCacheScope) {
                val rows = journalAccounts.map { account ->
                    LocalLedgerAccountEntity(scope, account.code, account.name, account.type)
                }
                val chartInstalled = withContext(Dispatchers.IO) {
                    dao.replaceLocalLedgerAccountsWhenPostingHasNotStarted(scope, rows)
                }
                if (!chartInstalled && withContext(Dispatchers.IO) { dao.localLedgerAccounts(scope).isEmpty() }) {
                    failed = true
                }
            } else {
                failed = true
            }
        }

        var fifoSnapshotInstalled = false
        if (PosApi.isAdmin) {
            val fifoLots: List<LocalFifoLotEntity>? = try {
                withContext(Dispatchers.IO) { PosApi.fetchOfflineFifoLots() }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (fifoLots != null && scope == PosApi.customerCacheScope) {
                // A refresh after local posting is intentionally a no-op: the
                // snapshot must never roll locally consumed lots back to D1's
                // last-uploaded quantities.
                fifoSnapshotInstalled = withContext(Dispatchers.IO) {
                    dao.replaceFifoLotSnapshotWhenPostingHasNotStarted(scope, fifoLots)
                }
            } else {
                failed = true
            }
        }

        var invoiceCounterSnapshotInstalled = false
        if (PosApi.isAdmin) {
            val businessDate = LocalDate.now(ZoneId.of("Asia/Kolkata")).toString()
            val invoiceCounter = try {
                withContext(Dispatchers.IO) { PosApi.fetchOfflineInvoiceCounter(businessDate) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (invoiceCounter != null && shop?.companyId == scope && invoiceCounter.companyId == scope &&
                scope == PosApi.customerCacheScope
            ) {
                val enrichedSnapshot = withContext(Dispatchers.IO) {
                    dao.localShopSnapshot(scope)?.let { snapshot ->
                        runCatching {
                            LocalShopSnapshotPolicy.withOfflineInvoiceConfiguration(
                                scope = scope,
                                snapshot = snapshot,
                                series = invoiceCounter.series,
                                financialYearStart = invoiceCounter.financialYearStart,
                                creditNoteSeries = invoiceCounter.creditNoteSeries,
                                billSettings = invoiceCounter.billSettings,
                            )
                        }.getOrNull()
                    }
                }
                if (enrichedSnapshot == null) {
                    failed = true
                } else {
                    withContext(Dispatchers.IO) {
                        dao.replaceLocalShopSnapshot(enrichedSnapshot)
                        PosApi.restoreShopSnapshot(scope, enrichedSnapshot)
                    }
                }
                withContext(Dispatchers.IO) {
                    dao.refreshLocalVoucherCounter(
                        scope = scope,
                        financialYear = invoiceCounter.financialYear,
                        series = invoiceCounter.series,
                        nextNumber = invoiceCounter.nextNumber,
                    )
                    dao.refreshLocalVoucherCounter(
                        scope = scope,
                        financialYear = invoiceCounter.financialYear,
                        series = invoiceCounter.paymentInSeries,
                        nextNumber = invoiceCounter.paymentInNextNumber,
                        postedType = "party_receipt",
                    )
                    dao.refreshLocalVoucherCounter(
                        scope = scope,
                        financialYear = invoiceCounter.financialYear,
                        series = invoiceCounter.creditNoteSeries,
                        nextNumber = invoiceCounter.creditNoteNextNumber,
                        postedType = "credit_note",
                    )
                }
                invoiceCounterSnapshotInstalled = enrichedSnapshot != null &&
                    LocalVoucherCounterReadinessPolicy.hasCurrentCounter(
                        scope = scope,
                        counters = withContext(Dispatchers.IO) { dao.localVoucherCounters(scope) },
                        financialYear = invoiceCounter.financialYear,
                        series = invoiceCounter.series,
                    ) && LocalVoucherCounterReadinessPolicy.hasCurrentCounter(
                        scope = scope,
                        counters = withContext(Dispatchers.IO) { dao.localVoucherCounters(scope) },
                        financialYear = invoiceCounter.financialYear,
                        series = invoiceCounter.paymentInSeries,
                    ) && LocalVoucherCounterReadinessPolicy.hasCurrentCounter(
                        scope = scope,
                        counters = withContext(Dispatchers.IO) { dao.localVoucherCounters(scope) },
                        financialYear = invoiceCounter.financialYear,
                        series = invoiceCounter.creditNoteSeries,
                    )
            } else {
                failed = true
            }
        }

        if (PosApi.isAdmin) {
            val businessDate = LocalDate.now(ZoneId.of("Asia/Kolkata")).toString()
            val journalCounter = try {
                withContext(Dispatchers.IO) { PosApi.fetchOfflineJournalCounter(businessDate) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (journalCounter != null && shop?.companyId == scope && journalCounter.companyId == scope &&
                scope == PosApi.customerCacheScope
            ) {
                withContext(Dispatchers.IO) {
                    dao.refreshLocalVoucherCounter(
                        scope = scope,
                        financialYear = journalCounter.financialYear,
                        series = "JV",
                        nextNumber = journalCounter.nextNumber,
                        postedType = "journal",
                        isLocked = journalCounter.isLocked,
                    )
                }
            }
        }

        val geofenceParties = try {
            if (PosApi.isSalesUser) withContext(Dispatchers.IO) { PosApi.fetchPartyGeofences() } else null
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        val adminParties = if (!PosApi.isSalesUser) try {
            withContext(Dispatchers.IO) { PosApi.fetchParties() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } else null
        val partyTaxStateSnapshot = adminParties?.let { rows ->
            runCatching {
                LocalPartyTaxStatePolicy.encode(rows.map { PartyTaxState(it.id, it.stateCode) })
            }.getOrNull()
        }
        val parties = if (geofenceParties != null) {
            geofenceParties.map { entry ->
                CachedPartyEntity(
                    scope = scope,
                    id = entry.id,
                    code = entry.code,
                    name = entry.name,
                    partyType = "customer",
                    gstin = null,
                    phone = null,
                    groupId = null,
                    lastTransactionDate = null,
                    latitudeE7 = entry.latitudeE7,
                    longitudeE7 = entry.longitudeE7,
                    radiusM = entry.radiusM,
                    captureAccuracyM = entry.captureAccuracyM,
                )
            }
        } else if (PosApi.isSalesUser) {
            null
        } else try {
            adminParties?.map { party ->
                    CachedPartyEntity(
                        scope = scope,
                        id = party.id,
                        code = party.code,
                        name = party.name,
                        partyType = party.partyType,
                        gstin = party.gstin,
                        phone = party.phone,
                        groupId = party.groupId,
                        lastTransactionDate = party.lastTransactionDate,
                        openingBalancePaise = party.openingBalancePaise,
                        openingBalanceDir = party.openingBalanceDir,
                        openingBalanceAsOn = party.openingBalanceAsOn,
                    )
                }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (parties != null && scope == PosApi.customerCacheScope) {
            withContext(Dispatchers.IO) {
                db.withTransaction {
                    dao.replaceCompanyParties(scope, parties, preserveGeofencePins = true)
                    if (adminParties != null) {
                        dao.deleteReportSnapshot(scope, "local_party_tax_states")
                        if (partyTaxStateSnapshot != null) {
                            dao.upsertReportSnapshot(
                                ReportSnapshotEntity(
                                    scope = scope,
                                    cacheKey = "local_party_tax_states",
                                    payload = partyTaxStateSnapshot,
                                    cachedAtMillis = System.currentTimeMillis(),
                                ),
                            )
                        }
                    }
                }
            }
            geofenceParties?.let {
                PartyGeofenceManager.refreshRegistration(applicationContext, scope, it)
            }
        } else {
            failed = true
        }

        var openingVoucherSnapshotInstalled = false
        if (PosApi.isAdmin) {
            val openingVouchers = try {
                withContext(Dispatchers.IO) { PosApi.fetchOfflineOpeningVouchers() }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (openingVouchers != null && scope == PosApi.customerCacheScope) {
                try {
                    val repository = LocalLedgerRepository(db)
                    for (voucher in openingVouchers) {
                        check(scope == PosApi.customerCacheScope) { "Company changed during opening-voucher import" }
                        repository.post(
                            LocalJournalVoucherDraft(
                                scope = scope,
                                clientRef = "offline-opening-voucher:${voucher.id}",
                                type = voucher.type,
                                reference = voucher.reference,
                                narration = voucher.narration,
                                date = voucher.date,
                                postedAtMillis = System.currentTimeMillis(),
                            ),
                            voucher.lines,
                        )
                    }
                    openingVoucherSnapshotInstalled = true
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    failed = true
                }
            } else {
                failed = true
            }
        }

        // Sales reps need the party pin cache, but report snapshots and product
        // catalog refresh remain admin-only.
        if (!PosApi.isAdmin) return if (failed) Result.retry() else Result.success()

        val expenseCategories = try {
            withContext(Dispatchers.IO) { PosApi.fetchExpenseCategories() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (expenseCategories != null && scope == PosApi.customerCacheScope) {
            withContext(Dispatchers.IO) {
                ReportSnapshotStore.write(
                    applicationContext,
                    scope,
                    ExpenseCategorySnapshotPolicy.CACHE_KEY,
                    ExpenseCategorySnapshotPolicy.encode(expenseCategories),
                )
            }
        } else {
            failed = true
        }

        // Mark Day-1 bootstrap ready only after the required company-scoped
        // masters have been fetched or a previously complete snapshot exists.
        // Reports are derived data and are intentionally not part of readiness.
        val hasShopSettings = dao.localShopSnapshot(scope)?.let { snapshot ->
            val restored = PosApi.restoreShopSnapshot(scope, snapshot)
            restored != null && !restored.financialYearStart.isNullOrBlank() &&
                !restored.invoiceSeries.isNullOrBlank() &&
                snapshot.settingsJson.contains("\"credit_note_series\":\"")
        } == true
        val cachedProducts = dao.products()
        val cachedRates = dao.localProductGstRates(scope).map { rate ->
            ProductGstRatePolicy.Rate(scope, rate.productId, LocalDate.parse(rate.effectiveFrom), rate.gstRateBps)
        }
        val rateDate = LocalDate.now(ZoneId.of("Asia/Kolkata"))
        val ratesCoverCatalog = cachedProducts.all { product ->
            ProductGstRatePolicy.rateOn(scope, product.id, rateDate, cachedRates) != null
        }
        val hasGstRateSnapshot = ratesCoverCatalog &&
            (gstRateSnapshotInstalled || cachedRates.isNotEmpty() || cachedProducts.isEmpty())
        val hasCatalog = catalogSnapshotInstalled || cachedProducts.isNotEmpty() || bootstrapWasReady
        val chartAccountTypes = dao.localLedgerAccounts(scope).associate { it.accountCode to it.type }
        val hasLots = fifoSnapshotInstalled || dao.allLocalFifoLots(scope).isNotEmpty() || bootstrapWasReady
        val hasPartyTaxStateSnapshot = !PosApi.isAdmin ||
            partyTaxStateSnapshot != null || dao.reportSnapshot(scope, "local_party_tax_states") != null
        val hasPartySnapshot = (parties != null || dao.companyParties(scope).isNotEmpty() || bootstrapWasReady) &&
            hasPartyTaxStateSnapshot
        val cachedShop = dao.localShopSnapshot(scope)?.let { PosApi.restoreShopSnapshot(scope, it) }
        val currentBusinessDate = LocalDate.now(ZoneId.of("Asia/Kolkata"))
        val cachedFinancialYear = cachedShop?.financialYearStart?.let { start ->
            runCatching { LocalInvoiceNumberPolicy.financialYear(currentBusinessDate, start) }.getOrNull()
        }
        val cachedInvoiceSeries = cachedShop?.invoiceSeries
        val hasInvoiceCounter = invoiceCounterSnapshotInstalled ||
            (cachedFinancialYear != null && cachedInvoiceSeries != null &&
                LocalVoucherCounterReadinessPolicy.hasCurrentCounter(
                    scope = scope,
                    counters = dao.localVoucherCounters(scope),
                    financialYear = cachedFinancialYear,
                    series = cachedInvoiceSeries,
                ))
        val bootstrapReady = LocalBootstrapReadinessPolicy.isReady(
            shopSettingsValid = hasShopSettings,
            catalogSnapshotAvailable = hasCatalog,
            gstRateSnapshotAvailable = hasGstRateSnapshot,
            chartAccountTypes = chartAccountTypes,
            fifoSnapshotAvailable = hasLots,
            partySnapshotAvailable = hasPartySnapshot,
            invoiceCounterAvailable = hasInvoiceCounter,
            openingVouchersAvailable = openingVoucherSnapshotInstalled || bootstrapWasReady,
        )
        dao.upsertLocalBootstrapState(
            LocalBootstrapStateEntity(
                scope = scope,
                ready = bootstrapReady,
                completedAtMillis = if (bootstrapReady) System.currentTimeMillis() else null,
                lastError = if (bootstrapReady) null else "bootstrap_incomplete",
            ),
        )

        val snapshots = dao.recentReportSnapshots(scope)

        for (snapshot in snapshots) {
            if (scope != PosApi.customerCacheScope) return Result.success()
            if (!snapshot.cacheKey.startsWith("/reports/")) continue
            if (System.currentTimeMillis() - snapshot.cachedAtMillis < MIN_REFRESH_AGE_MILLIS) continue

            val response = try {
                withContext(Dispatchers.IO) { PosApi.fetchReport(snapshot.cacheKey) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (response != null && scope == PosApi.customerCacheScope) {
                ReportSnapshotStore.write(applicationContext, scope, snapshot.cacheKey, response)
            } else {
                failed = true
            }
        }

        return if (failed) Result.retry() else Result.success()
    }

    companion object {
        private const val WORK_NAME = "company-cache-refresh"
        private const val MIN_REFRESH_AGE_MILLIS = 10 * 60 * 1000L

        /** A unique network-bound job refreshes persisted report snapshots periodically. */
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<ReportRefreshWorker>(15, TimeUnit.MINUTES)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build(),
                )
                .build()
            WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request,
            )
        }

        /** Start first-time company bootstrap immediately, then let the periodic refresh maintain it. */
        suspend fun enqueueBootstrapIfRequired(context: Context) {
            val app = context.applicationContext
            PosApi.restoreSession(app)
            if (!PosApi.signedIn || !PosApi.isAdmin) return
            val scope = PosApi.customerCacheScope ?: return
            val ready = withContext(Dispatchers.IO) {
                PosDb.get(app).dao().localBootstrapState(scope)?.ready == true
            }
            if (ready) return

            val request = OneTimeWorkRequestBuilder<ReportRefreshWorker>()
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build(),
                )
                .build()
            WorkManager.getInstance(app).enqueueUniqueWork(
                BOOTSTRAP_WORK_NAME,
                ExistingWorkPolicy.KEEP,
                request,
            )
        }

        private const val BOOTSTRAP_WORK_NAME = "company-cache-bootstrap"
    }
}
