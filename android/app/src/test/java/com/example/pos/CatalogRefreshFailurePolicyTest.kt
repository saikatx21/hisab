package com.example.pos

import com.example.pos.sync.catalogRefreshFailure
import java.util.concurrent.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class CatalogRefreshFailurePolicyTest {
    @Test
    fun `cancellation is rethrown instead of converted into an offline state`() {
        val cancelled = CancellationException("activity stopped")

        val thrown = try {
            catalogRefreshFailure(cancelled)
            null
        } catch (error: CancellationException) {
            error
        }

        assertSame(cancelled, thrown)
    }

    @Test
    fun `authentication and connectivity errors retain distinct user states`() {
        assertEquals("API Authentication Failed", catalogRefreshFailure(Exception("HTTP 401")))
        assertEquals("API Access Denied", catalogRefreshFailure(Exception("HTTP 403")))
        assertEquals("Offline Or Server Unavailable", catalogRefreshFailure(Exception("timeout")))
    }
}
