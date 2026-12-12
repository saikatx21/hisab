package com.example.pos

import com.example.pos.stock.StockAdjustPolicy
import com.example.pos.stock.StockAdjustmentRetryPolicy
import org.junit.Assert.assertEquals
import org.junit.Test

class StockAdjustmentRetryPolicyTest {
    private val direction = StockAdjustPolicy.Direction.IN

    @Test
    fun retryUsesTheOriginalIdempotencyKeyWhenDetailsAreUnchanged() {
        val original = StockAdjustmentRetryPolicy.Request(
            "adjustment-ref-1", "item-a", direction, 3, "found", 4500,
        )

        val decision = StockAdjustmentRetryPolicy.resolve(
            original, "item-a", direction, 3, "found", 4500, "new-ref-must-not-be-used",
        )

        assertEquals(StockAdjustmentRetryPolicy.Decision.Ready(original), decision)
    }

    @Test
    fun changedDetailsCannotReuseAnUnresolvedPostingKey() {
        val original = StockAdjustmentRetryPolicy.Request(
            "adjustment-ref-1", "item-a", direction, 3, "found", 4500,
        )

        val decision = StockAdjustmentRetryPolicy.resolve(
            original, "item-a", direction, 4, "found", 6000, "new-ref-2",
        )

        assertEquals(StockAdjustmentRetryPolicy.Decision.UnresolvedRequestChanged, decision)
    }

    @Test
    fun firstAttemptUsesANewIdempotencyKey() {
        val decision = StockAdjustmentRetryPolicy.resolve(
            null, "item-a", direction, 3, "found", 4500, "adjustment-ref-1",
        )

        assertEquals(
            StockAdjustmentRetryPolicy.Decision.Ready(
                StockAdjustmentRetryPolicy.Request("adjustment-ref-1", "item-a", direction, 3, "found", 4500),
            ),
            decision,
        )
    }
}
