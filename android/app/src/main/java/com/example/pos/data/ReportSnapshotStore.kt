package com.example.pos.data

import android.content.Context

/** Small, bounded Room store for read-only report responses. */
object ReportSnapshotStore {
    private const val MAX_PAYLOAD_CHARS = 1_000_000

    suspend fun read(context: Context, scope: String, key: String): ReportSnapshotEntity? {
        if (scope.isBlank() || key.isBlank()) return null
        return PosDb.get(context.applicationContext).dao().reportSnapshot(scope, key)
    }

    suspend fun write(context: Context, scope: String, key: String, payload: String) {
        if (scope.isBlank() || key.isBlank() || payload.length > MAX_PAYLOAD_CHARS) return
        val dao = PosDb.get(context.applicationContext).dao()
        dao.upsertReportSnapshot(
            ReportSnapshotEntity(scope, key, payload, System.currentTimeMillis()),
        )
        dao.trimReportSnapshots(scope)
    }
}
