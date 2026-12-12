package com.example.pos.ui.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HomePartyBalancePayloadPolicyTest {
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
