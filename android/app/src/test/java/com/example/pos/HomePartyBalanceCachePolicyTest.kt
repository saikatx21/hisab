package com.example.pos

import com.example.pos.ui.shell.HomePartyBalanceCachePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class HomePartyBalanceCachePolicyTest {
    @Test fun `fresh server balances replace cached party values`() {
        val selected = HomePartyBalanceCachePolicy.select(
            freshCustomers = mapOf(1 to 250L),
            freshSuppliers = mapOf(2 to 400L),
            cachedCustomers = mapOf(1 to 100L),
            cachedSuppliers = mapOf(2 to 200L),
        )

        assertEquals(mapOf(1 to 250L, 2 to 400L), selected?.byPartyId)
    }

    @Test fun `missing fresh side falls back to the saved company snapshot`() {
        val selected = HomePartyBalanceCachePolicy.select(
            freshCustomers = mapOf(1 to 250L),
            freshSuppliers = null,
            cachedCustomers = mapOf(1 to 100L),
            cachedSuppliers = mapOf(2 to 200L),
        )

        assertEquals(mapOf(1 to 100L, 2 to 200L), selected?.byPartyId)
    }

    @Test fun `empty server result is a valid balance snapshot`() {
        val selected = HomePartyBalanceCachePolicy.select(
            freshCustomers = emptyMap(),
            freshSuppliers = emptyMap(),
            cachedCustomers = mapOf(1 to 100L),
            cachedSuppliers = mapOf(2 to 200L),
            knownPartyIds = setOf(1, 2, 3),
        )

        assertNotNull(selected)
        assertEquals(mapOf(1 to 0L, 2 to 0L, 3 to 0L), selected?.byPartyId)
    }

    @Test fun `no server or cached result stays unavailable`() {
        assertNull(HomePartyBalanceCachePolicy.select(null, null, null, null, knownPartyIds = setOf(7)))
    }

    @Test fun `reported balances are kept and unlisted known parties are settled`() {
        val selected = HomePartyBalanceCachePolicy.select(
            freshCustomers = mapOf(1 to 250L),
            freshSuppliers = mapOf(2 to -400L),
            cachedCustomers = null,
            cachedSuppliers = null,
            knownPartyIds = setOf(1, 2, 3),
        )

        assertEquals(mapOf(1 to 250L, 2 to -400L, 3 to 0L), selected?.byPartyId)
    }

    @Test fun `local journal deltas are added to fresh and cached party balances`() {
        val selected = HomePartyBalanceCachePolicy.select(
            freshCustomers = mapOf(7 to 1_500L),
            freshSuppliers = emptyMap(),
            cachedCustomers = mapOf(7 to 1_000L),
            cachedSuppliers = emptyMap(),
            knownPartyIds = setOf(7, 8),
            localJournalDeltas = mapOf(7 to 500L, 8 to -200L),
        )

        assertEquals(mapOf(7 to 2_000L, 8 to -200L), selected?.byPartyId)
    }

    @Test fun `overflowing local journal delta leaves balance unavailable`() {
        assertNull(
            HomePartyBalanceCachePolicy.select(
                freshCustomers = mapOf(7 to Long.MAX_VALUE),
                freshSuppliers = emptyMap(),
                cachedCustomers = null,
                cachedSuppliers = null,
                knownPartyIds = setOf(7),
                localJournalDeltas = mapOf(7 to 1L),
            ),
        )
    }

    @Test fun `recently viewed party balance is scoped to the signed in company and session`() {
        val company = "party-balance-company-a"
        val session = "party-balance-session-a"
        HomePartyBalanceCachePolicy.rememberRecentlyViewedParty(company, session, 7, -125L)

        assertEquals(mapOf(7 to -125L), HomePartyBalanceCachePolicy.recentlyViewedBalances(company, session))
        assertEquals(
            mapOf(7 to -125L, 8 to 300L),
            HomePartyBalanceCachePolicy.overlayRecentlyViewed(company, session, mapOf(8 to 300L)),
        )
        assertEquals(emptyMap<Int, Long>(), HomePartyBalanceCachePolicy.recentlyViewedBalances("company-b", session))
        assertEquals(emptyMap<Int, Long>(), HomePartyBalanceCachePolicy.recentlyViewedBalances(company, "session-b"))
    }
}
