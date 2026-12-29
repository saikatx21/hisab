package com.example.pos.ui.shell

import com.example.pos.party.PartyOpeningBalancePolicy
import java.time.LocalDate

/** Keeps party balances server-calculated while allowing a consistent offline snapshot. */
data class HomePartyBalances(val byPartyId: Map<Int, Long>)

object HomePartyBalanceCachePolicy {
    data class OpeningBalance(
        val partyId: Int,
        val partyType: String,
        val amountPaise: Long,
        val direction: String,
        val openingBalanceAsOn: String?,
        val lastTransactionDate: String?,
    )

    data class LocalMovement(
        val partyId: Int,
        val occurredAtMillis: Long,
        val amountPaise: Long,
        /** +1 increases receivables; -1 reduces them. */
        val direction: Int,
    )

    fun select(
        freshCustomers: Map<Int, Long>?,
        freshSuppliers: Map<Int, Long>?,
        cachedCustomers: Map<Int, Long>?,
        cachedSuppliers: Map<Int, Long>?,
    ): HomePartyBalances? {
        val (selectedCustomers, selectedSuppliers) = if (freshCustomers != null && freshSuppliers != null) {
            freshCustomers to freshSuppliers
        } else {
            cachedCustomers to cachedSuppliers
        }
        if (selectedCustomers == null || selectedSuppliers == null) return null
        return HomePartyBalances(selectedCustomers + selectedSuppliers)
    }

    fun openingBalanceBaseline(openings: List<OpeningBalance>): HomePartyBalances? = runCatching {
        val seen = HashSet<Int>()
        val balances = openings.associate { opening ->
            require(opening.partyId > 0 && seen.add(opening.partyId))
            require(opening.partyType == "customer" || opening.partyType == "supplier")
            require(PartyOpeningBalancePolicy.isValid(
                opening.amountPaise, opening.direction, opening.openingBalanceAsOn,
            ))
            require(opening.lastTransactionDate == null ||
                runCatching { LocalDate.parse(opening.lastTransactionDate) }.isSuccess)
            require(opening.lastTransactionDate == null ||
                (opening.openingBalanceAsOn != null && opening.lastTransactionDate <= opening.openingBalanceAsOn))
            val isPositive = (opening.partyType == "customer" && opening.direction == "dr") ||
                (opening.partyType == "supplier" && opening.direction == "cr")
            opening.partyId to if (opening.direction == "none") 0L else if (isPositive) opening.amountPaise else -opening.amountPaise
        }
        HomePartyBalances(balances)
    }.getOrNull()

    fun overlayLocalCustomerMovements(
        cachedCustomers: Map<Int, Long>,
        cachedAtMillis: Long?,
        movements: List<LocalMovement>,
    ): Map<Int, Long>? = runCatching {
        require(cachedAtMillis == null || cachedAtMillis >= 0L)
        val result = cachedCustomers.toMutableMap()
        movements.asSequence()
            .filter { cachedAtMillis == null || it.occurredAtMillis > cachedAtMillis }
            .forEach { movement ->
                require(movement.partyId > 0 && movement.amountPaise >= 0L)
                require(movement.direction == 1 || movement.direction == -1)
                val delta = Math.multiplyExact(movement.amountPaise, movement.direction.toLong())
                result[movement.partyId] = Math.addExact(result[movement.partyId] ?: 0L, delta)
            }
        result
    }.getOrNull()
}
