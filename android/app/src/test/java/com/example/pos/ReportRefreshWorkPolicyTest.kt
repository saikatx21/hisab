package com.example.pos

import com.example.pos.sync.ReportRefreshWorkPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class ReportRefreshWorkPolicyTest {
    @Test
    fun successfulRefreshKeepsItsWorkResult() = runBlocking {
        assertEquals(
            ReportRefreshWorkPolicy.Outcome.Success("refreshed"),
            ReportRefreshWorkPolicy.capture { "refreshed" },
        )
    }

    @Test
    fun ordinaryRefreshFailureRequestsRetry() = runBlocking {
        assertEquals(
            ReportRefreshWorkPolicy.Outcome.Retry,
            ReportRefreshWorkPolicy.capture<String> { throw IllegalStateException("cache unavailable") },
        )
    }

    @Test
    fun cancellationPropagatesWithoutBecomingRetry() = runBlocking {
        val cancellation = CancellationException("worker stopped")
        val thrown = try {
            ReportRefreshWorkPolicy.capture<String> { throw cancellation }
            null
        } catch (error: CancellationException) {
            error
        }

        assertSame(cancellation, thrown)
    }
}
