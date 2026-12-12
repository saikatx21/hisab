package com.example.pos

import com.example.pos.item.ItemPhotoCachePolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ItemPhotoCachePolicyTest {
    @Test
    fun `cache write success is reported`() = runBlocking {
        assertEquals(true, ItemPhotoCachePolicy.cache { Unit })
    }

    @Test
    fun `ordinary cache write failure offers retry`() = runBlocking {
        assertEquals(
            false,
            ItemPhotoCachePolicy.cache { throw IllegalStateException("Room unavailable") },
        )
    }

    @Test
    fun `cache write cancellation propagates`() = runBlocking {
        val cancellation = CancellationException("screen stopped")
        val thrown = try {
            ItemPhotoCachePolicy.cache { throw cancellation }
            null
        } catch (error: CancellationException) {
            error
        }

        assertTrue(thrown === cancellation)
    }
}
