package com.example.pos

import com.example.pos.sync.QueueSaveFailurePolicy
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class QueueSaveFailurePolicyTest {
    @Test
    fun `cancellation propagates without becoming a sale rejection`() {
        val cancellation = CancellationException("sale screen closed")
        val thrown = try {
            QueueSaveFailurePolicy.userMessage(cancellation, "Sale was not saved")
            null
        } catch (error: CancellationException) {
            error
        }

        assertSame(cancellation, thrown)
    }

    @Test
    fun `ordinary save errors keep their message or fallback`() {
        assertEquals(
            "database unavailable",
            QueueSaveFailurePolicy.userMessage(IllegalStateException("database unavailable"), "Sale was not saved"),
        )
        assertEquals(
            "Sale was not saved",
            QueueSaveFailurePolicy.userMessage(IllegalStateException(), "Sale was not saved"),
        )
    }
}
