package com.example.pos.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.pos.data.LocalLedgerLineEntity
import com.example.pos.data.LocalSaleFifoAllocationEntity
import com.example.pos.data.PosDb
import com.example.pos.ledger.LocalGrnRemoteLotMappingPolicy
import com.example.pos.net.PosApi
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject
import java.time.Duration
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Delivers local sale calculation snapshots on the two fixed IST checkpoints. */
class LocalSaleVerificationWorker(context: Context, params: WorkerParameters) :
    CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val scope = inputData.getString(KEY_SCOPE) ?: return Result.failure()
        val businessDate = inputData.getString(KEY_BUSINESS_DATE) ?: return Result.failure()
        val cutoffMillis = inputData.getLong(KEY_CUTOFF_MILLIS, -1L)
        val checkpointMillis = inputData.getLong(KEY_CHECKPOINT_MILLIS, -1L)
        if (cutoffMillis < 0L || checkpointMillis < 0L) return Result.failure()
        if (PosApi.currentCompanyId != scope || !PosApi.signedIn || !PosApi.isAdmin) return Result.success()
        // Queue the next checkpoint before doing fallible I/O so this run's retry or
        // permanent validation failure cannot strand the twice-daily schedule.
        scheduleNext(applicationContext, scope, Instant.ofEpochMilli(checkpointMillis))
        if (!PosApi.configured) return Result.retry()
        val keyStore = OfflineDeviceKeyStore(applicationContext)
        val deviceId = keyStore.identity()?.deviceId ?: return Result.failure()
        val userId = PosApi.currentSessionUserId ?: return Result.success()
        if (!keyStore.isApprovedPrimaryWriter(scope, userId)) return Result.failure()

        val dao = PosDb.get(applicationContext).dao()
        try {
            if (dao.unverifiedLocalGrnSyncCount(scope) > 0) return Result.retry()
            val localGrnLotIds = dao.localGrnLotIds(scope).toSet()
            val remoteLotIds = dao.localGrnRemoteLotMappings(scope).associate { it.localLotId to it.remoteLotId }
            while (true) {
                val pending = dao.localSaleVerificationDay(scope, businessDate, cutoffMillis)
                val documents = pending.map { row ->
                    dao.localSaleDocument(scope, row.clientRef) ?: return Result.retry()
                }.sortedBy { it.deviceSequence }
                val evidence = mutableMapOf<String, PostingEvidence>()
                for (row in pending) {
                    val localAllocations = dao.localSaleFifoAllocations(scope, row.clientRef)
                    val mappedAllocations = LocalGrnRemoteLotMappingPolicy.mapSaleAllocations(
                        localAllocations,
                        localGrnLotIds,
                        remoteLotIds,
                    ) ?: return Result.retry()
                    evidence[row.clientRef] = PostingEvidence(
                        fifoAllocations = mappedAllocations,
                        voucherLines = dao.localLedgerLines(scope, row.clientRef),
                    )
                }
                val batches = makeBatches(scope, documents, evidence, businessDate, cutoffMillis, checkpointMillis, deviceId)
                    ?: return Result.failure()
                for (batch in batches) {
                    val responseText = PosApi.verifyOfflineSalesBatch(batch.payload)
                    if (responseText == null) {
                        recordAttempt(dao, scope, batch.refs, "transport")
                        return Result.retry()
                    }
                    val results = parseResponse(responseText, batch) ?: run {
                        recordAttempt(dao, scope, batch.refs, "invalid_response")
                        return Result.retry()
                    }
                    val now = System.currentTimeMillis()
                    for (ref in batch.refs) {
                        dao.recordLocalSaleVerificationAttempt(scope, ref, now, null)
                        val mismatches = results.getValue(ref)
                        dao.finishLocalSaleVerification(
                            scope = scope,
                            clientRef = ref,
                            status = if (mismatches.isEmpty()) "verified" else "mismatch",
                            verifiedAtMillis = if (mismatches.isEmpty()) now else null,
                            errorCode = mismatches.takeIf { it.isNotEmpty() }?.joinToString(",")?.take(200),
                        )
                    }
                }
                break
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return Result.retry()
        }
        return Result.success()
    }

    private suspend fun recordAttempt(dao: com.example.pos.data.PosDao, scope: String, refs: List<String>, code: String) {
        val now = System.currentTimeMillis()
        refs.forEach { dao.recordLocalSaleVerificationAttempt(scope, it, now, code) }
    }

    private data class VerificationBatch(val payload: String, val refs: List<String>, val id: String, val businessDate: String)
    private data class PostingEvidence(
        val fifoAllocations: List<LocalSaleFifoAllocationEntity>,
        val voucherLines: List<LocalLedgerLineEntity>,
    )

    private fun makeBatches(
        scope: String,
        documents: List<com.example.pos.data.LocalSaleDocumentEntity>,
        evidence: Map<String, PostingEvidence>,
        businessDate: String,
        cutoffMillis: Long,
        checkpointMillis: Long,
        deviceId: String,
    ): List<VerificationBatch>? {
        if (documents.any { it.deviceId != deviceId || it.deviceSequence == null }) return null
        val documentsByRef = documents.associateBy { it.clientRef }
        val result = mutableListOf<VerificationBatch>()
        var entries = JSONArray()
        var refs = mutableListOf<String>()
        var batchId = "$checkpointMillis-${UUID.randomUUID()}"
        var encodedEntryBytes = 0

        fun buildPayload(): String? {
            val cutoffAt = Instant.ofEpochMilli(cutoffMillis).atZone(DailyVerificationSchedulePolicy.businessZone).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
            val manifest = LocalSaleSequenceManifestPolicy.create(
                deviceId = deviceId,
                businessDate = businessDate,
                cutoffAt = cutoffAt,
                entries = refs.map { ref ->
                    val document = documentsByRef[ref] ?: return null
                    LocalSaleSequenceManifestPolicy.Entry(document.deviceSequence ?: return null, ref)
                },
            ) ?: return null
            return JSONObject()
                .put("company_id", scope)
                .put("batch_id", batchId)
                .put("business_date", businessDate)
                .put("cutoff_at", cutoffAt)
                .put("entries", entries)
                .put("manifest", JSONObject()
                    .put("device_id", manifest.deviceId)
                    .put("business_date", manifest.businessDate)
                    .put("cutoff_at", manifest.cutoffAt)
                    .put("count", manifest.count)
                .put("first_sequence", manifest.firstSequence ?: JSONObject.NULL)
                .put("last_sequence", manifest.lastSequence ?: JSONObject.NULL)
                    .put("ordered_digest", manifest.orderedDigest))
                .toString()
        }

        fun flush(): Boolean {
            if (refs.isEmpty()) return true
            val payload = buildPayload() ?: return false
            if (payload.toByteArray(Charsets.UTF_8).size > MAX_BATCH_BYTES) return false
            result += VerificationBatch(payload, refs.toList(), batchId, businessDate)
            entries = JSONArray()
            refs = mutableListOf()
            encodedEntryBytes = 0
            batchId = "$checkpointMillis-${UUID.randomUUID()}"
            return true
        }

        for (document in documents) {
            val posting = evidence[document.clientRef] ?: return null
            val entry = JSONObject()
                .put("client_ref", document.clientRef)
                .put("business_date", document.businessDate)
                .put("created_at_millis", document.createdAtMillis)
                .put("device_sequence", document.deviceSequence)
                .put("source_json", document.sourceJson)
                .put("calculation_json", document.calculationJson)
                .put("fifo_allocations", JSONArray().apply {
                    posting.fifoAllocations.forEach { allocation ->
                        put(JSONObject()
                            .put("line_number", allocation.lineNumber)
                            .put("allocation_number", allocation.allocationNumber)
                            .put("lot_id", allocation.lotId)
                            .put("qty_milli", allocation.qtyMilli)
                            .put("cost_paise", allocation.costPaise))
                    }
                })
                .put("voucher_lines", JSONArray().apply {
                    posting.voucherLines.forEach { line ->
                        put(JSONObject()
                            .put("account_code", line.accountCode)
                            .put("debit_paise", line.debitPaise)
                            .put("credit_paise", line.creditPaise))
                    }
                })
            val entryBytes = entry.toString().toByteArray(Charsets.UTF_8).size + if (refs.isEmpty()) 0 else 1
            if (encodedEntryBytes + entryBytes > MAX_BATCH_BYTES) return null
            encodedEntryBytes += entryBytes
            entries.put(entry)
            refs += document.clientRef
        }
        if (documents.isEmpty()) {
            val payload = buildPayload() ?: return null
            result += VerificationBatch(payload, emptyList(), batchId, businessDate)
        } else if (!flush()) return null
        return result
    }

    private fun parseResponse(text: String, batch: VerificationBatch): Map<String, List<String>>? = runCatching {
        val body = JSONObject(text)
        require(body.getString("batch_id") == batch.id)
        require(body.getString("business_date") == batch.businessDate)
        require(body.getInt("verified_count") == batch.refs.size)
        val rows = body.getJSONArray("results")
        require(rows.length() == batch.refs.size)
        buildMap {
            repeat(rows.length()) { index ->
                val row = rows.getJSONObject(index)
                val ref = row.getString("client_ref")
                require(ref in batch.refs && !containsKey(ref))
                val mismatches = row.getJSONArray("mismatches")
                put(ref, List(mismatches.length()) { mismatches.getString(it) })
                require(row.getBoolean("matches") == (mismatches.length() == 0))
            }
            require(keys == batch.refs.toSet())
        }
    }.getOrNull()

    companion object {
        private const val KEY_SCOPE = "scope"
        private const val KEY_BUSINESS_DATE = "business_date"
        private const val KEY_CUTOFF_MILLIS = "cutoff_millis"
        private const val KEY_CHECKPOINT_MILLIS = "checkpoint_millis"
        // Leave room for the signed envelope added by PosApi; the Worker caps the
        // final request at 3,500,000 UTF-8 bytes.
        private const val MAX_BATCH_BYTES = 3_490_000
        fun schedule(context: Context) {
            val scope = PosApi.currentCompanyId?.takeIf(String::isNotBlank) ?: return
            if (!PosApi.signedIn || !PosApi.isAdmin) return
            enqueueUpcoming(context, scope, Instant.now())
        }

        private fun scheduleNext(context: Context, scope: String, after: Instant) {
            if (PosApi.currentCompanyId != scope || !PosApi.signedIn || !PosApi.isAdmin) return
            enqueueUpcoming(context, scope, after)
        }

        private fun enqueueUpcoming(context: Context, scope: String, after: Instant) {
            DailyVerificationSchedulePolicy.nextTwoAfter(after).forEach { checkpoint ->
                enqueue(context, scope, checkpoint)
            }
        }

        private fun enqueue(
            context: Context,
            scope: String,
            checkpoint: DailyVerificationSchedulePolicy.Checkpoint,
        ) {
            val now = Instant.now()
            val delay = Duration.between(now, checkpoint.at).toMillis().coerceAtLeast(0L)
            val data: Data = workDataOf(
                KEY_SCOPE to scope,
                KEY_BUSINESS_DATE to checkpoint.businessDate.toString(),
                KEY_CUTOFF_MILLIS to checkpoint.at.toEpochMilli(),
                KEY_CHECKPOINT_MILLIS to checkpoint.at.toEpochMilli(),
            )
            val request = OneTimeWorkRequestBuilder<LocalSaleVerificationWorker>()
                .setInputData(data)
                .setInitialDelay(delay, TimeUnit.MILLISECONDS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork(
                    DailyVerificationSchedulePolicy.uniqueWorkName(scope, checkpoint),
                    ExistingWorkPolicy.KEEP,
                    request,
                )
        }
    }
}
