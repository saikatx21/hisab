package com.example.pos.ledger

import com.example.pos.data.LocalSaleFifoAllocationEntity

/** Rewrites only locally-created GRN lots to their verified Worker identities for replay. */
object LocalGrnRemoteLotMappingPolicy {
    fun mapSaleAllocations(
        allocations: List<LocalSaleFifoAllocationEntity>,
        localGrnLotIds: Set<Long>,
        remoteLotIds: Map<Long, Long>,
    ): List<LocalSaleFifoAllocationEntity>? {
        val mapped = ArrayList<LocalSaleFifoAllocationEntity>(allocations.size)
        for (allocation in allocations) {
            if (allocation.lotId !in localGrnLotIds) {
                mapped += allocation
                continue
            }
            val remoteLotId = remoteLotIds[allocation.lotId] ?: return null
            if (remoteLotId <= 0L) return null
            mapped += allocation.copy(lotId = remoteLotId)
        }
        return mapped
    }
}
