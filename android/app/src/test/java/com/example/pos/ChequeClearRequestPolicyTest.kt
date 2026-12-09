package com.example.pos

import com.example.pos.net.PosApi
import com.example.pos.ui.shell.ChequeClearRequestPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import java.io.IOException

class ChequeClearRequestPolicyTest {
    @Test
    fun `ordinary failures become a network error without retrying the write`() = runBlocking {
        var calls = 0
        val result = ChequeClearRequestPolicy.execute {
            calls++
            throw IOException("connection lost")
        }

        assertSame(PosApi.WriteResult.NetworkError, result)
        assertEquals(1, calls)
    }

    @Test
    fun `lifecycle cancellation propagates`() = runBlocking {
        val cancellation = CancellationException("screen stopped")
        val thrown = try {
            ChequeClearRequestPolicy.execute { throw cancellation }
            null
        } catch (error: CancellationException) {
            error
        }

        assertSame(cancellation, thrown)
    }
}
