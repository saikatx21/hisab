package com.example.pos.sync

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import com.example.pos.data.PosDb
import com.example.pos.net.PosApi
import com.example.pos.payment.ChequePayloadCipher
import java.util.concurrent.TimeUnit

/**
 * Drains the offline sale queue to the POS API in the background.
 *
 * WorkManager is doing the hard part: the NetworkType.CONNECTED constraint
 * means the OS starts this worker when connectivity comes back, and the work
 * survives app death and reboot. Routine drains are scheduled in a 4–7 hour
 * WorkManager window; the OS may defer them further for connectivity or power.
 */
class SyncWorker(context: Context, params: WorkerParameters) :
    CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        return when (val outcome = WorkerRetryPolicy.capture { drainQueue() }) {
            is WorkerRetryPolicy.Outcome.Success -> outcome.value
            WorkerRetryPolicy.Outcome.Retry -> Result.retry()
        }
    }

    private suspend fun drainQueue(): Result {
        val dao = PosDb.get(applicationContext).dao()
        val pendingSales = dao.pendingSales()
        // Avoid even attempting API setup when the local outbox is empty.
        if (pendingSales.isEmpty() || !PosApi.configured) return Result.success()
        var deferred = false

        for (sale in pendingSales) {
            try {
                val uploadSale = sale.paymentsJson?.takeIf { it.startsWith("enc:v1:") }?.let { encrypted ->
                    sale.copy(paymentsJson = ChequePayloadCipher.decrypt(encrypted))
                } ?: sale
                if (PosApi.pushSale(uploadSale)) dao.markSynced(sale.clientRef)
                else deferred = true                        // 5xx: try again later
            } catch (e: ChequePayloadCipher.PayloadException) {
                Log.e(TAG, "encrypted cheque details unavailable, sale needs attention: " + sale.clientRef, e)
                dao.markFailed(sale.clientRef)
            } catch (e: PosApi.PermanentRejection) {
                // Server will never accept this row (bad token, rejected
                // payload). Take it out of the retry loop so one bad sale
                // can't block every sale behind it — but flag it rather than
                // marking it synced. Marking it synced would disguise a lost
                // sale as a completed one, so the money would silently vanish.
                // MainActivity surfaces the failed count so it gets noticed.
                Log.e(TAG, "sale rejected, needs attention: ${sale.clientRef}", e)
                dao.markFailed(sale.clientRef)
                try {
                    dao.replaceCatalogWhenLocalSalesAreClear(
                        PosApi.currentCompanyId,
                        PosApi.fetchProducts(),
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (refreshError: Exception) {
                    Log.w(TAG, "catalog refresh after rejected sale failed", refreshError)
                }
            } catch (e: CancellationException) {
                throw e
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
        private const val WORK = "sale-sync-now"
        private const val PERIODIC_WORK = "sale-sync-4-to-7-hours"

        /**
         * Schedule routine background sync. A seven-hour interval with a
         * three-hour flex window gives Android a 4–7 hour execution window.
         * Network constraints and OS power management can defer it further.
         */
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<SyncWorker>(7, TimeUnit.HOURS, 3, TimeUnit.HOURS)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .build()

            WorkManager.getInstance(context.applicationContext)
                .enqueueUniquePeriodicWork(PERIODIC_WORK, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        /** Explicit user retry; normal sale entry never calls this. */
        fun enqueueNow(context: Context) {
            val request = OneTimeWorkRequestBuilder<SyncWorker>()
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .build()

            WorkManager.getInstance(context)
                .enqueueUniqueWork(WORK, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context.applicationContext).cancelUniqueWork(WORK)
        }
    }
}
