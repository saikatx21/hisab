package com.example.pos.ledger

import com.example.pos.data.LocalPartyJournalMovementEntity
import org.junit.Assert.assertEquals
import org.junit.Test

class LocalPartyJournalBalancePolicyTest {
    @Test
    fun `customer debit and supplier credit increase their party balances`() {
        assertEquals(25_000L, LocalPartyJournalBalancePolicy.movementDeltaPaise("customer", "1100", 25_000L, 0L))
        assertEquals(25_000L, LocalPartyJournalBalancePolicy.movementDeltaPaise("supplier", "2000", 0L, 25_000L))
        assertEquals(-5_000L, LocalPartyJournalBalancePolicy.movementDeltaPaise("supplier", "2000", 5_000L, 0L))
    }

    @Test
    fun `only linked control account rows affect the scoped party balance`() {
        val movements = listOf(
            LocalPartyJournalMovementEntity(73, "supplier", "jv-1", "JV/26-27/000001", "2026-12-14", "Purchase", "2000", 0L, 25_000L),
            LocalPartyJournalMovementEntity(73, "supplier", "jv-2", "JV/26-27/000002", "2026-12-15", "Settlement", "2000", 5_000L, 0L),
            LocalPartyJournalMovementEntity(73, "supplier", "jv-2", "JV/26-27/000002", "2026-12-15", "Settlement", "5200", 5_000L, 0L),
            LocalPartyJournalMovementEntity(74, "supplier", "jv-3", "JV/26-27/000003", "2026-12-16", "Other supplier", "2000", 0L, 10_000L),
        )
        assertEquals(mapOf(73 to 20_000L, 74 to 10_000L), LocalPartyJournalBalancePolicy.aggregate(movements))
    }
}
