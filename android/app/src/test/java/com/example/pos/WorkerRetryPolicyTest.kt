package com.example.pos

import com.example.pos.sync.WorkerRetryPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class WorkerRetryPolicyTest {
    @Test
    fun successfulWorkKeepsItsResult() = runBlocking {
        assertEquals(
            WorkerRetryPolicy.Outcome.Success("refreshed"),
            WorkerRetryPolicy.capture { "refreshed" },
        )
    }

    @Test
    fun ordinaryWorkFailureRequestsRetry() = runBlocking {
        assertEquals(
            WorkerRetryPolicy.Outcome.Retry,
            WorkerRetryPolicy.capture<String> { throw IllegalStateException("cache unavailable") },
        )
    }

    @Test
    fun cancellationPropagatesWithoutBecomingRetry() = runBlocking {
        val cancellation = CancellationException("worker stopped")
        val thrown = try {
            WorkerRetryPolicy.capture<String> { throw cancellation }
            null
        } catch (error: CancellationException) {
            error
        }

        assertSame(cancellation, thrown)
    }
}
