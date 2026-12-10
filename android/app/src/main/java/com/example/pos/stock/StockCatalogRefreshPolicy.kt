package com.example.pos.stock

/** Controls whether the optional godown snapshot may lag the main item refresh. */
object StockCatalogRefreshPolicy {
    enum class LocationSnapshotTiming { SKIP, BACKGROUND, WAIT }

    fun locationSnapshotTiming(selectedLocationId: String?, includeInactive: Boolean): LocationSnapshotTiming = when {
        includeInactive -> LocationSnapshotTiming.SKIP
        selectedLocationId != null -> LocationSnapshotTiming.WAIT
        else -> LocationSnapshotTiming.BACKGROUND
    }
}
