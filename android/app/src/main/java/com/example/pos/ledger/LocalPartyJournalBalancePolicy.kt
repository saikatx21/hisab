package com.example.pos.ledger

import com.example.pos.data.LocalPartyJournalMovementEntity

/** Signed party-control movements from locally posted, immutable manual journals. */
object LocalPartyJournalBalancePolicy {
    fun movementDeltaPaise(partyType: String, accountCode: String, debitPaise: Long, creditPaise: Long): Long = when {
        partyType == "customer" && accountCode == "1100" -> Math.subtractExact(debitPaise, creditPaise)
        partyType == "supplier" && accountCode == "2000" -> Math.subtractExact(creditPaise, debitPaise)
        else -> 0L
    }

    fun aggregate(movements: List<LocalPartyJournalMovementEntity>): Map<Int, Long> =
        movements.groupBy(LocalPartyJournalMovementEntity::partyId).mapValues { (_, rows) ->
            rows.fold(0L) { total, row ->
                Math.addExact(
                    total,
                    movementDeltaPaise(row.partyType, row.accountCode, row.debitPaise, row.creditPaise),
                )
            }
        }
}
