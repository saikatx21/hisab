package com.example.pos

import com.example.pos.ui.shell.HomeSyncStatusPolicy
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeSyncStatusPolicyTest {
    @Test
    fun unavailableQueueIsNotPresentedAsClear() {
        assertEquals(
            HomeSyncStatusPolicy.Summary(HomeSyncStatusPolicy.State.UNAVAILABLE, 0),
            HomeSyncStatusPolicy.fromCounts(pending = null, failed = null),
        )
    }

    @Test
    fun invalidQueueCountsAreUnavailable() {
        assertEquals(
            HomeSyncStatusPolicy.Summary(HomeSyncStatusPolicy.State.UNAVAILABLE, 0),
            HomeSyncStatusPolicy.fromCounts(pending = -1, failed = 0),
        )
    }

    @Test
    fun failedSalesTakePrecedenceOverPendingSales() {
        assertEquals(
            HomeSyncStatusPolicy.Summary(HomeSyncStatusPolicy.State.FAILED, 2),
            HomeSyncStatusPolicy.fromCounts(pending = 5, failed = 2),
        )
    }

    @Test
    fun pendingAndClearStatesCarryTheirCounts() {
        assertEquals(
            HomeSyncStatusPolicy.Summary(HomeSyncStatusPolicy.State.PENDING, 3),
            HomeSyncStatusPolicy.fromCounts(pending = 3, failed = 0),
        )
        assertEquals(
            HomeSyncStatusPolicy.Summary(HomeSyncStatusPolicy.State.CLEAR, 0),
            HomeSyncStatusPolicy.fromCounts(pending = 0, failed = 0),
        )
    }
}
