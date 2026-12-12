package com.example.pos

import com.example.pos.stock.BulkItemMutationPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BulkItemMutationPolicyTest {
    @Test
    fun `one thrown item mutation does not discard other outcomes`() = runBlocking {
        val outcomes = BulkItemMutationPolicy.captureEach(listOf("item-a", "item-b", "item-c")) { id ->
            if (id == "item-b") throw IllegalStateException("temporary failure")
            "updated:$id"
        }

        assertEquals("updated:item-a", outcomes[0].second.getOrNull())
        assertEquals("temporary failure", outcomes[1].second.exceptionOrNull()?.message)
        assertEquals("updated:item-c", outcomes[2].second.getOrNull())
    }

    @Test
    fun `cancellation still propagates from an item mutation`() = runBlocking {
        val cancellation = CancellationException("screen stopped")
        val thrown = try {
            BulkItemMutationPolicy.captureEach(listOf("item-a", "item-b")) { id ->
                if (id == "item-b") throw cancellation
                id
            }
            null
        } catch (error: CancellationException) {
            error
        }

        assertTrue(thrown is CancellationException)
        assertEquals("screen stopped", thrown?.message)
    }
}
