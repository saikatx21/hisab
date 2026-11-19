package com.example.pos

import com.example.pos.sync.QueueRecoveryAction
import com.example.pos.sync.failedSalesAction
import org.junit.Assert.assertEquals
import org.junit.Test

class QueueRecoveryPolicyTest {
    @Test fun `empty rejected queue offers no recovery action`() {
        assertEquals(QueueRecoveryAction.NONE, failedSalesAction(0, apiConfigured = true))
        assertEquals(QueueRecoveryAction.NONE, failedSalesAction(-1, apiConfigured = false))
    }

    @Test fun `configured till may retry retained rejected sales`() {
        assertEquals(QueueRecoveryAction.RETRY, failedSalesAction(2, apiConfigured = true))
    }

    @Test fun `unconfigured till remains review only`() {
        assertEquals(QueueRecoveryAction.CONFIGURE, failedSalesAction(2, apiConfigured = false))
    }
}
