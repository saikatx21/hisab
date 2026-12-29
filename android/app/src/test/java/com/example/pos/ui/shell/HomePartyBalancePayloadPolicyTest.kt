package com.example.pos.ui.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HomePartyBalancePayloadPolicyTest {
    @Test
    fun openingBalanceBaselineUsesPartyNaturalDirection() {
        val result = HomePartyBalanceCachePolicy.openingBalanceBaseline(
            listOf(
                HomePartyBalanceCachePolicy.OpeningBalance(7, "customer", 10_000L, "dr", "2026-01-01", "2026-01-01"),
                HomePartyBalanceCachePolicy.OpeningBalance(8, "customer", 2_500L, "cr", "2026-01-01", "2026-01-01"),
                HomePartyBalanceCachePolicy.OpeningBalance(9, "supplier", 8_000L, "cr", "2026-01-01", "2026-01-01"),
                HomePartyBalanceCachePolicy.OpeningBalance(10, "supplier", 1_000L, "dr", "2026-01-01", "2026-01-01"),
                HomePartyBalanceCachePolicy.OpeningBalance(11, "customer", 0L, "none", null, null),
            ),
        )

        assertEquals(mapOf(7 to 10_000L, 8 to -2_500L, 9 to 8_000L, 10 to -1_000L, 11 to 0L), result?.byPartyId)
    }

    @Test
    fun openingBalanceBaselineRejectsInvalidOrDuplicateRows() {
        assertNull(HomePartyBalanceCachePolicy.openingBalanceBaseline(
            listOf(HomePartyBalanceCachePolicy.OpeningBalance(7, "customer", 1_000L, "none", "2026-01-01", "2026-01-01")),
        ))
        assertNull(HomePartyBalanceCachePolicy.openingBalanceBaseline(
            listOf(
                HomePartyBalanceCachePolicy.OpeningBalance(7, "customer", 1_000L, "dr", "2026-01-01", "2026-01-01"),
                HomePartyBalanceCachePolicy.OpeningBalance(7, "supplier", 1_000L, "cr", "2026-01-01", "2026-01-01"),
            ),
        ))
        assertNull(HomePartyBalanceCachePolicy.openingBalanceBaseline(
            listOf(HomePartyBalanceCachePolicy.OpeningBalance(9, "customer", 1_000L, "dr", "2026-01-01", "2026-02-01")),
        ))
    }

    @Test
    fun cachedCustomerBalancesIncludeOnlyLocalMovementsNewerThanSnapshot() {
        val result = HomePartyBalanceCachePolicy.overlayLocalCustomerMovements(
            cachedCustomers = mapOf(7 to 10_000L),
            cachedAtMillis = 100L,
            movements = listOf(
                HomePartyBalanceCachePolicy.LocalMovement(7, 101L, 2_500L, 1),
                HomePartyBalanceCachePolicy.LocalMovement(7, 102L, 500L, -1),
                HomePartyBalanceCachePolicy.LocalMovement(7, 100L, 900L, 1),
                HomePartyBalanceCachePolicy.LocalMovement(8, 103L, 700L, 1),
            ),
        )

        assertEquals(mapOf(7 to 12_000L, 8 to 700L), result)
    }

    @Test
    fun localBalanceOverlayFailsClosedForInvalidValuesAndOverflow() {
        assertNull(HomePartyBalanceCachePolicy.overlayLocalCustomerMovements(
            mapOf(7 to 0L), 100L,
            listOf(HomePartyBalanceCachePolicy.LocalMovement(7, 101L, 1L, 0)),
        ))
        assertNull(HomePartyBalanceCachePolicy.overlayLocalCustomerMovements(
            mapOf(7 to Long.MAX_VALUE), 100L,
            listOf(HomePartyBalanceCachePolicy.LocalMovement(7, 101L, 1L, 1)),
        ))
    }

    @Test
    fun rejectsPayloadWhenAnyBalanceRowIsIncomplete() {
        val result = HomePartyBalancePayloadPolicy.toBalances(
            listOf(
                HomePartyBalancePayloadPolicy.Row(partyId = 7, outstandingPaise = 2500),
                HomePartyBalancePayloadPolicy.Row(partyId = 8, outstandingPaise = null),
            ),
        )

        assertNull(result)
    }

    @Test
    fun rejectsInvalidOrDuplicatePartyIds() {
        assertNull(HomePartyBalancePayloadPolicy.toBalances(
            listOf(HomePartyBalancePayloadPolicy.Row(partyId = 0, outstandingPaise = 0)),
        ))
        assertNull(HomePartyBalancePayloadPolicy.toBalances(
            listOf(
                HomePartyBalancePayloadPolicy.Row(partyId = 7, outstandingPaise = 100),
                HomePartyBalancePayloadPolicy.Row(partyId = 7, outstandingPaise = 200),
            ),
        ))
    }

    @Test
    fun acceptsEmptyRowsAndNegativeBalances() {
        assertEquals(emptyMap<Int, Long>(), HomePartyBalancePayloadPolicy.toBalances(emptyList()))
        assertEquals(
            mapOf(7 to -2500L),
            HomePartyBalancePayloadPolicy.toBalances(
                listOf(HomePartyBalancePayloadPolicy.Row(partyId = 7, outstandingPaise = -2500)),
            ),
        )
    }

    @Test
    fun acceptsOnlyExactSafeJsonIntegers() {
        assertEquals(125L, HomePartyBalancePayloadPolicy.exactInteger(125L))
        assertEquals(125L, HomePartyBalancePayloadPolicy.exactInteger(125.0))
        assertNull(HomePartyBalancePayloadPolicy.exactInteger(125.5))
        assertNull(HomePartyBalancePayloadPolicy.exactInteger("125"))
        assertNull(HomePartyBalancePayloadPolicy.exactInteger(9_007_199_254_740_992L))
    }
}
