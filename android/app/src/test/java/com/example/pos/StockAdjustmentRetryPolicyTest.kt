package com.example.pos

import com.example.pos.stock.StockAdjustPolicy
import com.example.pos.stock.StockAdjustmentRetryPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class StockAdjustmentRetryPolicyTest {
    private val direction = StockAdjustPolicy.Direction.IN

    @Test
    fun retryUsesTheOriginalIdempotencyKeyWhenDetailsAreUnchanged() {
        val original = StockAdjustmentRetryPolicy.Request(
            "adjustment-ref-1", "item-a", direction, 1_500L, "found", 4500L,
        )

        val decision = StockAdjustmentRetryPolicy.resolve(
            original, "item-a", direction, 1_500L, "found", 4500L, "new-ref-must-not-be-used",
        )

        assertEquals(StockAdjustmentRetryPolicy.Decision.Ready(original), decision)
    }

    @Test
    fun changedDetailsCannotReuseAnUnresolvedPostingKey() {
        val original = StockAdjustmentRetryPolicy.Request(
            "adjustment-ref-1", "item-a", direction, 1_500L, "found", 4500L,
        )

        val decision = StockAdjustmentRetryPolicy.resolve(
            original, "item-a", direction, 1_501L, "found", 6000L, "new-ref-2",
        )

        assertEquals(StockAdjustmentRetryPolicy.Decision.UnresolvedRequestChanged, decision)
    }

    @Test
    fun firstAttemptUsesANewIdempotencyKey() {
        val decision = StockAdjustmentRetryPolicy.resolve(
            null, "item-a", direction, 1_500L, "found", 4500L, "adjustment-ref-1",
        )

        assertEquals(
            StockAdjustmentRetryPolicy.Decision.Ready(
                StockAdjustmentRetryPolicy.Request("adjustment-ref-1", "item-a", direction, 1_500L, "found", 4500L),
            ),
            decision,
        )
    }

    @Test
    fun ordinaryPostingExceptionIsRetainedAsAnUncertainFailure() = runBlocking {
        val failure = IllegalStateException("connection closed after request")

        val result = StockAdjustmentRetryPolicy.capturePosting<String> { throw failure }

        assertSame(failure, result.exceptionOrNull())
    }

    @Test
    fun postingCancellationPropagates() = runBlocking {
        val cancellation = CancellationException("screen stopped")
        val thrown = try {
            StockAdjustmentRetryPolicy.capturePosting<String> { throw cancellation }
            null
        } catch (error: CancellationException) {
            error
        }

        assertTrue(thrown === cancellation)
    }
}
