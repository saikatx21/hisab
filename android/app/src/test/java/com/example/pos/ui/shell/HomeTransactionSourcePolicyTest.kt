package com.example.pos.ui.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeTransactionSourcePolicyTest {
    @Test
    fun validFreshSourcesAreSelectedWithoutFailure() {
        val result = HomeTransactionSourcePolicy.resolve(
            listOf(
                HomeTransactionSourcePolicy.Availability(freshValid = true, cachedValid = true),
                HomeTransactionSourcePolicy.Availability(freshValid = true, cachedValid = false),
            ),
        )

        assertEquals(
            listOf(HomeTransactionSourcePolicy.Origin.FRESH, HomeTransactionSourcePolicy.Origin.FRESH),
            result.origins,
        )
        assertFalse(result.refreshFailed)
    }

    @Test
    fun failedFreshSourceUsesItsValidCacheAndReportsPartialFailure() {
        val result = HomeTransactionSourcePolicy.resolve(
            listOf(
                HomeTransactionSourcePolicy.Availability(freshValid = true, cachedValid = true),
                HomeTransactionSourcePolicy.Availability(freshValid = false, cachedValid = true),
            ),
        )

        assertEquals(
            listOf(HomeTransactionSourcePolicy.Origin.FRESH, HomeTransactionSourcePolicy.Origin.CACHE),
            result.origins,
        )
        assertTrue(result.refreshFailed)
    }

    @Test
    fun failedSourceWithoutValidCacheIsUnavailableAndReportsFailure() {
        val result = HomeTransactionSourcePolicy.resolve(
            listOf(HomeTransactionSourcePolicy.Availability(freshValid = false, cachedValid = false)),
        )

        assertEquals(listOf(HomeTransactionSourcePolicy.Origin.UNAVAILABLE), result.origins)
        assertTrue(result.refreshFailed)
    }

    @Test
    fun emptyButValidFreshSourceIsNotARefreshFailure() {
        val result = HomeTransactionSourcePolicy.resolve(
            listOf(HomeTransactionSourcePolicy.Availability(freshValid = true, cachedValid = false)),
        )

        assertEquals(listOf(HomeTransactionSourcePolicy.Origin.FRESH), result.origins)
        assertFalse(result.refreshFailed)
    }
}
