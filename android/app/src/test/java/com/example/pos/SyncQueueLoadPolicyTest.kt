package com.example.pos

import com.example.pos.sync.SyncQueueLoadPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncQueueLoadPolicyTest {
    @Test
    fun bothQueueReadsMustSucceedBeforeShowingTheQueue() {
        assertFalse(
            SyncQueueLoadPolicy.shouldShowRetry(
                Result.success(emptyList<String>()),
                Result.success(listOf("failed-sale")),
            ),
        )
    }

    @Test
    fun pendingReadFailureShowsRetry() {
        assertTrue(
            SyncQueueLoadPolicy.shouldShowRetry(
                Result.failure<List<String>>(IllegalStateException("pending rows unavailable")),
                Result.success(emptyList<String>()),
            ),
        )
    }

    @Test
    fun failedReadFailureShowsRetry() {
        assertTrue(
            SyncQueueLoadPolicy.shouldShowRetry(
                Result.success(emptyList<String>()),
                Result.failure<List<String>>(IllegalStateException("failed rows unavailable")),
            ),
        )
    }
}
