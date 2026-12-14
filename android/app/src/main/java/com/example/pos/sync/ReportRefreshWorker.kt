package com.example.pos.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.pos.data.CachedPartyEntity
import com.example.pos.data.PosDb
import com.example.pos.data.ReportSnapshotStore
import com.example.pos.geofence.PartyGeofenceManager
import com.example.pos.net.PosApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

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
        var failed = false

        val products = if (PosApi.isAdmin) try {
            withContext(Dispatchers.IO) { PosApi.fetchProducts() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } else null
        if (PosApi.isAdmin && products != null && scope == PosApi.customerCacheScope) {
            withContext(Dispatchers.IO) { dao.replaceCatalogWhenSalesQueueIsClear(products) }
        } else if (PosApi.isAdmin) {
            failed = true
        }

        val geofenceParties = try {
            if (PosApi.isSalesUser) withContext(Dispatchers.IO) { PosApi.fetchPartyGeofences() } else null
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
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
            withContext(Dispatchers.IO) {
                PosApi.fetchParties()?.map { party ->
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
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (parties != null && scope == PosApi.customerCacheScope) {
            withContext(Dispatchers.IO) {
                dao.replaceCompanyParties(scope, parties, preserveGeofencePins = geofenceParties == null)
            }
            geofenceParties?.let {
                PartyGeofenceManager.refreshRegistration(applicationContext, scope, it)
            }
        } else {
            failed = true
        }

        // Sales reps need the party pin cache, but report snapshots and product
        // catalog refresh remain admin-only.
        if (!PosApi.isAdmin) return if (failed) Result.retry() else Result.success()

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
    }
}
