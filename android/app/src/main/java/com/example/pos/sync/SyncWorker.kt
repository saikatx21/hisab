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
import androidx.room.withTransaction
import com.example.pos.data.LocalGrnRemoteLotMappingEntity
import com.example.pos.data.PosDb
import com.example.pos.ledger.LocalGrnPostingRepository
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
        val db = PosDb.get(applicationContext)
        val dao = db.dao()
        val pendingSales = dao.pendingSales()
        val companyScope = PosApi.currentCompanyId
        val pendingGrns = companyScope?.let { dao.pendingLocalGrnSyncOutbox(it) }.orEmpty()
        val pendingPartyGeofences = companyScope?.let { dao.pendingLocalPartyGeofenceSyncOutbox(it) }.orEmpty()
        val pendingCashBankOperations = companyScope?.let { dao.pendingLocalCashBankOperations(it) }.orEmpty()
        // Avoid even attempting API setup when all local outboxes are empty.
        if (pendingSales.isEmpty() && pendingGrns.isEmpty() && pendingPartyGeofences.isEmpty() && pendingCashBankOperations.isEmpty()) return Result.success()
        if (!PosApi.configured) return if (pendingCashBankOperations.isEmpty()) Result.success() else Result.retry()
        var deferred = false

        for (outbox in pendingGrns) {
            val grn = dao.localGrn(outbox.scope, outbox.grnClientRef)
            val grnLines = dao.localGrnLines(outbox.scope, outbox.grnClientRef)
            if (grn == null || grnLines.isEmpty()) {
                dao.failLocalGrnSync(outbox.scope, outbox.grnClientRef, "Local GRN source is incomplete")
                break
            }
            val currentUserId = PosApi.currentSessionUserId
            if (!PosApi.signedIn || !PosApi.isAdmin || currentUserId != grn.actorUserId ||
                !OfflineDeviceKeyStore(applicationContext).isApprovedPrimaryWriter(outbox.scope, grn.actorUserId)
            ) {
                deferred = true
                break
            }
            dao.recordLocalGrnSyncAttempt(outbox.scope, outbox.grnClientRef, System.currentTimeMillis())
            try {
                val supplierName = dao.companyParty(outbox.scope, grn.supplierId)?.name
                val remote = PosApi.pushGoodsReceipt(grn, grnLines, supplierName)
                if (remote == null) {
                    deferred = true
                    break
                }
                check(remote.lots.map { it.lineNumber }.toSet().size == grnLines.size)
                try {
                    LocalGrnPostingRepository(db).reconcileWorkerCosts(grn, grnLines, remote.lots)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "GRN cost reconciliation needs attention: ${outbox.grnClientRef}", e)
                    dao.failLocalGrnSync(
                        outbox.scope,
                        outbox.grnClientRef,
                        "Worker cost reconciliation: ${e.message.orEmpty()}".take(500),
                    )
                    break
                }
                db.withTransaction {
                    val byLine = grnLines.associateBy { it.lineNumber }
                    dao.insertLocalGrnRemoteLotMappings(
                        remote.lots.map { lot ->
                            val local = byLine[lot.lineNumber]
                                ?: throw IllegalStateException("Worker returned an unknown GRN line")
                            if (local.productId != lot.productId) {
                                throw IllegalStateException("Worker FIFO lot does not match the saved GRN item")
                            }
                            LocalGrnRemoteLotMappingEntity(
                                scope = outbox.scope,
                                grnClientRef = outbox.grnClientRef,
                                lineNumber = lot.lineNumber,
                                localLotId = local.lotId,
                                remoteLotId = lot.remoteLotId,
                                productId = lot.productId,
                            )
                        },
                    )
                    check(
                        dao.verifyLocalGrnSync(
                            outbox.scope,
                            outbox.grnClientRef,
                            remote.remoteGrnId,
                            System.currentTimeMillis(),
                        ) == 1,
                    ) { "Local GRN outbox state changed during verification" }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: PosApi.PermanentRejection) {
                Log.e(TAG, "GRN rejected, needs attention: ${outbox.grnClientRef}", e)
                dao.failLocalGrnSync(outbox.scope, outbox.grnClientRef, e.message.orEmpty().take(500))
                break
            } catch (e: Exception) {
                Log.w(TAG, "GRN sync interrupted: ${outbox.grnClientRef}", e)
                return Result.retry()
            }
        }

        for (outbox in pendingPartyGeofences) {
            if (!PosApi.signedIn || !PosApi.isSalesUser || PosApi.currentCompanyId != outbox.scope ||
                PosApi.currentSessionUserId != outbox.actorUserId
            ) continue

            dao.recordLocalPartyGeofenceSyncAttempt(outbox.scope, outbox.partyId, System.currentTimeMillis())
            when (val result = PosApi.savePartyGeofence(
                partyId = outbox.partyId,
                latitude = outbox.latitudeE7 / 10_000_000.0,
                longitude = outbox.longitudeE7 / 10_000_000.0,
                radiusM = outbox.radiusM,
                accuracyM = outbox.captureAccuracyM,
            )) {
                PosApi.WriteResult.Ok -> {
                    val verified = dao.verifyLocalPartyGeofenceSync(
                        scope = outbox.scope,
                        partyId = outbox.partyId,
                        actorUserId = outbox.actorUserId,
                        latitudeE7 = outbox.latitudeE7,
                        longitudeE7 = outbox.longitudeE7,
                        radiusM = outbox.radiusM,
                        captureAccuracyM = outbox.captureAccuracyM,
                        atMillis = System.currentTimeMillis(),
                    )
                    if (verified == 0) deferred = true
                }
                is PosApi.WriteResult.Rejected -> {
                    dao.recordLocalPartyGeofenceSyncError(
                        outbox.scope, outbox.partyId, "Worker ${result.code}: ${result.message}".take(500),
                    )
                    if (result.code >= 500) deferred = true
                }
                PosApi.WriteResult.NetworkError -> {
                    dao.recordLocalPartyGeofenceSyncError(outbox.scope, outbox.partyId, "Worker network error")
                    deferred = true
                }
                PosApi.WriteResult.NotSignedIn -> {
                    dao.recordLocalPartyGeofenceSyncError(outbox.scope, outbox.partyId, "Sales session is unavailable")
                }
            }
        }

        for (operation in pendingCashBankOperations) {
            if (!PosApi.signedIn || !PosApi.isAdmin || PosApi.currentCompanyId != operation.scope) {
                deferred = true
                continue
            }
            dao.startLocalCashBankOperationAttempt(operation.scope, operation.clientRef)
            val result = when (operation.operationType) {
                "cash_count" -> PosApi.recordCashCountAdjustment(
                    operation.kind, operation.amountPaise, operation.txnDate, operation.reason, operation.clientRef,
                )
                "bank_adjustment" -> PosApi.recordBankReconciliationAdjustment(
                    bankAccountId = operation.bankAccountId.orEmpty(),
                    kind = operation.kind,
                    amountPaise = operation.amountPaise,
                    date = operation.txnDate,
                    contraAccountCode = operation.contraAccountCode.orEmpty(),
                    reason = operation.reason,
                    clientRef = operation.clientRef,
                )
                "cash_bank_transfer" -> PosApi.recordBankCashTransfer(
                    bankAccountId = operation.bankAccountId.orEmpty(),
                    kind = operation.kind,
                    amountPaise = operation.amountPaise,
                    date = operation.txnDate,
                    narration = operation.narration,
                    clientRef = operation.clientRef,
                )
                else -> PosApi.WriteResult.Rejected(400, "Unknown local cash/bank operation")
            }
            when (result) {
                PosApi.WriteResult.Ok -> dao.markLocalCashBankOperationSynced(
                    operation.scope, operation.clientRef, System.currentTimeMillis(),
                )
                PosApi.WriteResult.NetworkError -> {
                    dao.recordLocalCashBankOperationError(operation.scope, operation.clientRef, "Worker network error")
                    deferred = true
                }
                PosApi.WriteResult.NotSignedIn -> {
                    dao.recordLocalCashBankOperationError(operation.scope, operation.clientRef, "Admin session is unavailable")
                    deferred = true
                }
                is PosApi.WriteResult.Rejected -> {
                    dao.rejectLocalCashBankOperation(
                        operation.scope, operation.clientRef, "Worker ${result.code}: ${result.message}".take(500),
                    )
                    Log.e(TAG, "cash/bank operation rejected, needs attention: ${operation.clientRef}")
                }
            }
        }

        for (sale in pendingSales) {
            if (dao.saleHasUnverifiedLocalGrn(sale.clientRef)) {
                continue
            }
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
