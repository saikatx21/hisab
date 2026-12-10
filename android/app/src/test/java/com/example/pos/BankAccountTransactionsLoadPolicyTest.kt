package com.example.pos

import com.example.pos.ui.shell.BankAccountTransactionsLoadPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import java.io.IOException

class BankAccountTransactionsLoadPolicyTest {
    @Test
    fun successfulTransactionReadsRetainRows() = runBlocking {
        assertEquals(listOf("row-1"), BankAccountTransactionsLoadPolicy.load { listOf("row-1") })
    }

    @Test
    fun emptyTransactionResponseRemainsEmpty() = runBlocking {
        assertEquals(emptyList<String>(), BankAccountTransactionsLoadPolicy.load { emptyList<String>() })
    }

    @Test
    fun thrownTransactionReadBecomesRetryableUnavailableState() = runBlocking {
        assertNull(BankAccountTransactionsLoadPolicy.load<List<String>> { throw IOException("offline") })
    }

    @Test
    fun lifecycleCancellationPropagates() = runBlocking {
        val cancellation = CancellationException("screen stopped")
        val thrown = try {
            BankAccountTransactionsLoadPolicy.load<List<String>> { throw cancellation }
            null
        } catch (error: CancellationException) {
            error
        }

        assertSame(cancellation, thrown)
    }
}
