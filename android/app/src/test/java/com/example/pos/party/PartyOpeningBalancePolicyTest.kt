package com.example.pos.party

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PartyOpeningBalancePolicyTest {
    @Test
    fun acceptsNoneAndDatedDebitOrCreditOpeningBalances() {
        assertTrue(PartyOpeningBalancePolicy.isValid(0L, "none", null))
        assertTrue(PartyOpeningBalancePolicy.isValid(12_345L, "dr", "2026-04-01"))
        assertTrue(PartyOpeningBalancePolicy.isValid(12_345L, "cr", null))
    }

    @Test
    fun rejectsInvalidAmountDirectionCombinationAndDate() {
        assertFalse(PartyOpeningBalancePolicy.isValid(-1L, "dr", null))
        assertFalse(PartyOpeningBalancePolicy.isValid(0L, "dr", null))
        assertFalse(PartyOpeningBalancePolicy.isValid(1L, "none", null))
        assertFalse(PartyOpeningBalancePolicy.isValid(1L, "debit", null))
        assertFalse(PartyOpeningBalancePolicy.isValid(1L, "cr", "2026-02-30"))
    }
}
