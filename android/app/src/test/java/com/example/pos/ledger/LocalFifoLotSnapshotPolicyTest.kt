package com.example.pos.ledger

import com.example.pos.data.LocalFifoLotEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class LocalFifoLotSnapshotPolicyTest {
    private fun lot(
        scope: String = "company-a",
        id: Long = 12,
        qtyMilli: Long = 1_250,
        costPaise: Long = 2_501,
    ) = LocalFifoLotEntity(scope, id, "item-1", "main", qtyMilli, costPaise, "2026-12-15T10:00:00Z")

    @Test
    fun acceptsZeroRemainingLotsForReturnProvenance() {
        val rows = listOf(lot(qtyMilli = 0, costPaise = 0))

        assertEquals(rows, LocalFifoLotSnapshotPolicy.validate("company-a", rows))
    }

    @Test
    fun rejectsCrossCompanyLotRows() {
        assertThrows(IllegalArgumentException::class.java) {
            LocalFifoLotSnapshotPolicy.validate("company-a", listOf(lot(scope = "company-b")))
        }
    }

    @Test
    fun rejectsInvalidCostOrQuantity() {
        assertThrows(IllegalArgumentException::class.java) {
            LocalFifoLotSnapshotPolicy.validate("company-a", listOf(lot(qtyMilli = -1)))
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalFifoLotSnapshotPolicy.validate("company-a", listOf(lot(costPaise = -1)))
        }
    }

    @Test
    fun rejectsDuplicateLotIds() {
        assertThrows(IllegalArgumentException::class.java) {
            LocalFifoLotSnapshotPolicy.validate("company-a", listOf(lot(), lot()))
        }
    }
}
