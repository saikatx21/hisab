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
import com.example.pos.net.PosApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/** Refreshes the local catalogue, party list and reports without writing financial records. */
class ReportRefreshWorker(context: Context, params: WorkerParameters) :
    CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        return when (val outcome = ReportRefreshWorkPolicy.capture { refreshCompanySnapshots() }) {
            is ReportRefreshWorkPolicy.Outcome.Success -> outcome.value
            ReportRefreshWorkPolicy.Outcome.Retry -> Result.retry()
        }
    }

    private suspend fun refreshCompanySnapshots(): Result {
        PosApi.restoreSession(applicationContext)
        if (!PosApi.signedIn || !PosApi.isAdmin) return Result.success()
        val scope = PosApi.customerCacheScope ?: return Result.success()
        val db = PosDb.get(applicationContext)
        withContext(Dispatchers.IO) { PosDb.switchCatalogScope(applicationContext, scope) }
        val dao = db.dao()
        var failed = false

        val products = try {
            withContext(Dispatchers.IO) { PosApi.fetchProducts() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (products != null && scope == PosApi.customerCacheScope) {
            withContext(Dispatchers.IO) { dao.replaceCatalogWhenSalesQueueIsClear(products) }
        } else {
            failed = true
        }

        val parties = try {
            withContext(Dispatchers.IO) { PosApi.fetchParties() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (parties != null && scope == PosApi.customerCacheScope) {
            withContext(Dispatchers.IO) {
                dao.replaceCompanyParties(
                    scope,
                    parties.map { party ->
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
                    },
                )
            }
        } else {
            failed = true
        }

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
