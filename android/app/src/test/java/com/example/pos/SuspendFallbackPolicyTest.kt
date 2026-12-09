package com.example.pos

import com.example.pos.ui.shell.SuspendFallbackPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class SuspendFallbackPolicyTest {
    @Test
    fun `successful suspend reads keep their value`() = runBlocking {
        assertEquals("cached", SuspendFallbackPolicy.capture { "cached" }.getOrNull())
    }

    @Test
    fun `ordinary suspend failures remain available as a fallback result`() = runBlocking {
        val failure = IllegalStateException("cache unavailable")
        val result = SuspendFallbackPolicy.capture<String> { throw failure }

        assertSame(failure, result.exceptionOrNull())
        assertNull(result.getOrNull())
    }

    @Test
    fun `a failed parallel read does not discard successful sibling reads`() = runBlocking {
        coroutineScope {
            val failed = async {
                SuspendFallbackPolicy.capture<String> {
                    throw IllegalStateException("party list unavailable")
                }.getOrNull()
            }
            val succeeded = async {
                SuspendFallbackPolicy.capture { "customer balances" }.getOrNull()
            }

            assertNull(failed.await())
            assertEquals("customer balances", succeeded.await())
        }
    }

    @Test
    fun `cancellation propagates instead of becoming a fallback result`() = runBlocking {
        val cancellation = CancellationException("screen stopped")
        val thrown = try {
            SuspendFallbackPolicy.capture<String> { throw cancellation }
            null
        } catch (error: CancellationException) {
            error
        }

        assertSame(cancellation, thrown)
    }
}
