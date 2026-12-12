package com.example.pos

import com.example.pos.stock.StockCatalogRefreshPolicy
import org.junit.Assert.assertEquals
import org.junit.Test

class StockCatalogRefreshPolicyTest {
    @Test
    fun allGodownsCanRenderBeforeOptionalLocationSnapshot() {
        assertEquals(
            StockCatalogRefreshPolicy.LocationSnapshotTiming.BACKGROUND,
            StockCatalogRefreshPolicy.locationSnapshotTiming(selectedLocationId = null, includeInactive = false),
        )
    }

    @Test
    fun selectedGodownWaitsForFreshLocationQuantities() {
        assertEquals(
            StockCatalogRefreshPolicy.LocationSnapshotTiming.WAIT,
            StockCatalogRefreshPolicy.locationSnapshotTiming(selectedLocationId = "location-12", includeInactive = false),
        )
    }

    @Test
    fun inactiveCatalogueDoesNotFetchLocationSnapshot() {
        assertEquals(
            StockCatalogRefreshPolicy.LocationSnapshotTiming.SKIP,
            StockCatalogRefreshPolicy.locationSnapshotTiming(selectedLocationId = null, includeInactive = true),
        )
    }

    @Test
    fun locationPickerRequiresAReadableEmptySalesQueue() {
        assertEquals(StockCatalogRefreshPolicy.PendingQueueState.CLEAR, StockCatalogRefreshPolicy.pendingQueueState(0))
        assertEquals(StockCatalogRefreshPolicy.PendingQueueState.HAS_PENDING_SALES, StockCatalogRefreshPolicy.pendingQueueState(1))
        assertEquals(StockCatalogRefreshPolicy.PendingQueueState.UNAVAILABLE, StockCatalogRefreshPolicy.pendingQueueState(null))
        assertEquals(StockCatalogRefreshPolicy.PendingQueueState.UNAVAILABLE, StockCatalogRefreshPolicy.pendingQueueState(-1))
    }
}
