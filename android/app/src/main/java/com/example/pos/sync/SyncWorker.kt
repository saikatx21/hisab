package com.example.pos.sync

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.pos.data.PosDb
import com.example.pos.net.PosApi

/**
 * Drains the offline sale queue to the POS API.
 *
 * WorkManager supplies the connectivity trigger and persists the request. The
 * named session is Keystore-backed; if it is expired or revoked, rows remain
 * pending for foreground re-authentication rather than being marked failed.
 */
class SyncWorker(context: Context, params: WorkerParameters) :
    CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        PosApi.initialize(applicationContext)
        if (!PosApi.configured) return Result.success()   // nothing to sync to

        val context = PosApi.syncContext() ?: return Result.success()
        val expectedCompany = inputData.getString(KEY_COMPANY_ID)
        if (expectedCompany != null && expectedCompany != context.companyId) {
            Log.w(TAG, "sync context changed before work started")
            return Result.failure()
        }
        val dao = PosDb.get(applicationContext).dao()
        val companyId = context.companyId
        var deferred = false

        for (sale in dao.pendingSales(companyId)) {
            try {
                dao.markAttempt(companyId, sale.clientRef, System.currentTimeMillis())
                if (PosApi.pushSale(sale, context.bearer)) dao.markSynced(companyId, sale.clientRef)
                else deferred = true                        // 5xx: try again later
            } catch (e: PosApi.PermanentRejection) {
                // Server will never accept this row (bad token, rejected
                // payload). Take it out of the retry loop so one bad sale
                // can't block every sale behind it — but flag it rather than
                // marking it synced. Marking it synced would disguise a lost
                // sale as a completed one, so the money would silently vanish.
                // MainActivity surfaces the failed count so it gets noticed.
                Log.e(TAG, "sale rejected, needs attention: ${sale.clientRef}", e)
                dao.markFailed(
                    companyId,
                    sale.clientRef,
                    "http_${e.status}",
                    e.message?.take(240),
                )
            } catch (e: PosApi.AuthenticationRequired) {
                // Keep the row pending. Re-authentication must happen in the
                // foreground; replaying the same expired bearer is not useful.
                Log.w(TAG, "sale sync needs authentication: ${sale.clientRef}", e)
                return Result.failure()
            } catch (e: Exception) {
                // Network died mid-drain. Stop; retry keeps the rest queued.
                Log.w(TAG, "sync interrupted", e)
                return Result.retry()
            }
        }

        return if (deferred) Result.retry() else Result.success()
    }

    companion object {
        private const val TAG = "SyncWorker"
        private const val WORK_PREFIX = "sale-sync-"
        private const val KEY_COMPANY_ID = "company_id"

        /**
         * Request a drain. Safe to call on every sale and on app start:
         * KEEP means an already-queued run is reused rather than stacked.
         */
        fun enqueue(context: Context) {
            val syncContext = PosApi.syncContext() ?: return
            val request = OneTimeWorkRequestBuilder<SyncWorker>()
                .setInputData(workDataOf(KEY_COMPANY_ID to syncContext.companyId))
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .build()

            WorkManager.getInstance(context)
                .enqueueUniqueWork(
                    WORK_PREFIX + syncContext.companyId,
                    ExistingWorkPolicy.KEEP,
                    request,
                )
        }
    }
}
