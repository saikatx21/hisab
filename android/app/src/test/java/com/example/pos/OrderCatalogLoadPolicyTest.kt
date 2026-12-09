package com.example.pos

import com.example.pos.ui.shell.OrderCatalogLoadPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class OrderCatalogLoadPolicyTest {
    @Test
    fun `ordinary catalogue read errors keep the existing unavailable fallback`() = runBlocking {
        assertNull(OrderCatalogLoadPolicy.load<List<String>> {
            throw IllegalStateException("catalogue unavailable")
        })
    }

    @Test
    fun `lifecycle cancellation propagates instead of becoming an unavailable catalogue`() = runBlocking {
        val cancellation = CancellationException("order form closed")
        val thrown = try {
            OrderCatalogLoadPolicy.load<List<String>> { throw cancellation }
            null
        } catch (error: CancellationException) {
            error
        }

        assertSame(cancellation, thrown)
    }
}
