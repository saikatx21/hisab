package com.example.pos.net

import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class CancellableRequestAwaiterTest {
    @Test
    fun `callback success resumes the suspended request`() = runBlocking {
        val result = CancellableRequestAwaiter.await<String> { callbacks ->
            callbacks.onSuccess("bill")
            RequestCancellation { }
        }

        assertEquals("bill", result)
    }

    @Test
    fun `callback failure is rethrown to the caller`() = runBlocking {
        val failure = IllegalStateException("network failed")
        val thrown = try {
            CancellableRequestAwaiter.await<String> { callbacks ->
                callbacks.onFailure(failure)
                RequestCancellation { }
            }
            null
        } catch (error: IllegalStateException) {
            error
        }

        assertSame(failure, thrown)
    }

    @Test
    fun `cancelling the coroutine cancels the underlying request`() = runBlocking {
        var cancelCalled = false
        val pending = async {
            CancellableRequestAwaiter.await<String> {
                RequestCancellation { cancelCalled = true }
            }
        }
        yield()

        pending.cancelAndJoin()

        assertTrue(cancelCalled)
    }
}
