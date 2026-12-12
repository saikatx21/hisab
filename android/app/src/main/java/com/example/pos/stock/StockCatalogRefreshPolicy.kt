package com.example.pos.stock

/** Controls whether the optional godown snapshot may lag the main item refresh. */
object StockCatalogRefreshPolicy {
    enum class LocationSnapshotTiming { SKIP, BACKGROUND, WAIT }
    enum class PendingQueueState { CLEAR, HAS_PENDING_SALES, UNAVAILABLE }

    fun pendingQueueState(pendingSalesCount: Int?): PendingQueueState = when {
        pendingSalesCount == null || pendingSalesCount < 0 -> PendingQueueState.UNAVAILABLE
        pendingSalesCount > 0 -> PendingQueueState.HAS_PENDING_SALES
        else -> PendingQueueState.CLEAR
    }

    fun locationSnapshotTiming(selectedLocationId: String?, includeInactive: Boolean): LocationSnapshotTiming = when {
        includeInactive -> LocationSnapshotTiming.SKIP
        selectedLocationId != null -> LocationSnapshotTiming.WAIT
        else -> LocationSnapshotTiming.BACKGROUND
    }
}
