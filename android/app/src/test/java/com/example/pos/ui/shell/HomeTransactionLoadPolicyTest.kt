package com.example.pos.ui.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeTransactionLoadPolicyTest {
    @Test
    fun invalidPayloadKeepsPreviousRowsAndShowsFailure() {
        val previous = listOf("saved sale")

        val result = HomeTransactionLoadPolicy.resolve<String>(
            parsedTransactions = null,
            previousTransactions = previous,
            showFailureOnInvalidPayload = true,
        )

        assertEquals(previous, result.transactions)
        assertTrue(result.failed)
    }

    @Test
    fun validEmptyPayloadReplacesRowsWithoutFailure() {
        val result = HomeTransactionLoadPolicy.resolve<String>(
            parsedTransactions = emptyList(),
            previousTransactions = listOf("old sale"),
            showFailureOnInvalidPayload = true,
        )

        assertTrue(result.transactions.isEmpty())
        assertFalse(result.failed)
    }

    @Test
    fun unexpectedRefreshFailureKeepsInvalidCachedPayloadVisible() {
        assertTrue(
            HomeTransactionLoadPolicy.preserveFailureOnReadException(
                previousFailed = true,
                hasCachedSales = true,
            ),
        )
    }

    @Test
    fun unexpectedRefreshFailureWithNoCacheShowsFailure() {
        assertTrue(
            HomeTransactionLoadPolicy.preserveFailureOnReadException(
                previousFailed = false,
                hasCachedSales = false,
            ),
        )
    }

    @Test
    fun unexpectedRefreshFailureWithUsableCacheKeepsExistingFallback() {
        assertFalse(
            HomeTransactionLoadPolicy.preserveFailureOnReadException(
                previousFailed = false,
                hasCachedSales = true,
            ),
        )
    }

    @Test
    fun absentInitialCacheDoesNotShowFailureBeforeNetworkRead() {
        val result = HomeTransactionLoadPolicy.resolve<String>(
            parsedTransactions = null,
            previousTransactions = emptyList(),
            showFailureOnInvalidPayload = false,
        )

        assertTrue(result.transactions.isEmpty())
        assertFalse(result.failed)
    }
}
