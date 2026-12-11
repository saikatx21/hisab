package com.example.pos

import com.example.pos.sync.CatalogLoadFailurePolicy
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogLoadFailurePolicyTest {
    @Test
    fun ordinaryLocalReadFailureUsesRetryFeedback() {
        assertTrue(
            CatalogLoadFailurePolicy.shouldShowRetry(IllegalStateException("database unavailable")),
        )
    }

    @Test
    fun cancellationPropagatesInsteadOfShowingRetry() {
        val cancellation = CancellationException("screen stopped")
        val thrown = try {
            CatalogLoadFailurePolicy.shouldShowRetry(cancellation)
            null
        } catch (error: CancellationException) {
            error
        }

        assertSame(cancellation, thrown)
    }

    @Test
    fun serverRefreshCancellationPropagatesInsteadOfShowingOfflineStatus() {
        val cancellation = CancellationException("screen stopped")
        val thrown = try {
            CatalogLoadFailurePolicy.rethrowCancellation(cancellation)
            null
        } catch (error: CancellationException) {
            error
        }

        assertSame(cancellation, thrown)
    }
}
