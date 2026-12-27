package com.example.pos.ledger

import com.example.pos.data.LocalSaleFifoAllocationEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LocalGrnRemoteLotMappingPolicyTest {
    @Test fun rewritesOnlyReceiptLotsAndPreservesAllocationEvidence() {
        val local = listOf(allocation(10, 1_000, 500), allocation(90, 500, 0))
        val mapped = LocalGrnRemoteLotMappingPolicy.mapSaleAllocations(
            local,
            localGrnLotIds = setOf(10),
            remoteLotIds = mapOf(10L to 7_100L),
        )

        assertEquals(listOf(allocation(7_100, 1_000, 500), allocation(90, 500, 0)), mapped)
    }

    @Test fun missingOrInvalidReceiptMappingFailsClosed() {
        val local = listOf(allocation(10, 1_000, 500))
        assertNull(LocalGrnRemoteLotMappingPolicy.mapSaleAllocations(local, setOf(10), emptyMap()))
        assertNull(LocalGrnRemoteLotMappingPolicy.mapSaleAllocations(local, setOf(10), mapOf(10L to 0L)))
    }

    private fun allocation(lotId: Long, quantityMilli: Long, costPaise: Long) =
        LocalSaleFifoAllocationEntity("company-a", "sale-1", 0, 0, lotId, quantityMilli, costPaise)
}
