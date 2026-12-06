package com.example.pos.ui.shell

/** Keeps party balances server-calculated while allowing a consistent offline snapshot. */
data class HomePartyBalances(val byPartyId: Map<Int, Long>)

object HomePartyBalanceCachePolicy {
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
}
