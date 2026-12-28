package com.example.pos.ui.shell

/** Keeps party balances server-calculated while allowing a consistent offline snapshot. */
data class HomePartyBalances(val byPartyId: Map<Int, Long>)

object HomePartyBalanceCachePolicy {
    private data class RecentBalanceSnapshot(
        val companyScope: String,
        val sessionScope: String,
        val byPartyId: Map<Int, Long>,
    )

    @Volatile private var recentBalanceSnapshot: RecentBalanceSnapshot? = null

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

    @Synchronized
    fun rememberRecentlyViewedParty(companyScope: String?, sessionScope: String?, partyId: Int, balancePaise: Long) {
        val company = companyScope?.takeIf(String::isNotBlank) ?: return
        val session = sessionScope?.takeIf(String::isNotBlank) ?: return
        if (partyId <= 0) return
        val previous = recentBalanceSnapshot
            ?.takeIf { it.companyScope == company && it.sessionScope == session }
            ?.byPartyId
            .orEmpty()
        recentBalanceSnapshot = RecentBalanceSnapshot(company, session, previous + (partyId to balancePaise))
    }

    fun recentlyViewedBalances(companyScope: String?, sessionScope: String?): Map<Int, Long> {
        val company = companyScope?.takeIf(String::isNotBlank) ?: return emptyMap()
        val session = sessionScope?.takeIf(String::isNotBlank) ?: return emptyMap()
        return recentBalanceSnapshot
            ?.takeIf { it.companyScope == company && it.sessionScope == session }
            ?.byPartyId
            .orEmpty()
    }

    fun overlayRecentlyViewed(
        companyScope: String?,
        sessionScope: String?,
        balances: Map<Int, Long>,
    ): Map<Int, Long> = balances + recentlyViewedBalances(companyScope, sessionScope)
}
