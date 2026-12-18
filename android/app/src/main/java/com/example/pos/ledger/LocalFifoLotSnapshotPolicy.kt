package com.example.pos.ledger

import com.example.pos.data.LocalFifoLotEntity

/** Validates cost and quantity provenance before an initial Worker snapshot enters Room. */
object LocalFifoLotSnapshotPolicy {
    fun validate(scope: String, lots: List<LocalFifoLotEntity>): List<LocalFifoLotEntity> {
        require(scope.isNotBlank()) { "Company scope is required" }
        require(lots.all {
            it.scope == scope && it.lotId > 0 && it.productId.isNotBlank() &&
                it.qtyRemainingMilli >= 0 && it.costRemainingPaise >= 0 && it.receivedAt.isNotBlank()
        }) { "FIFO lots must be valid and belong to the requested company" }
        require(lots.map(LocalFifoLotEntity::lotId).distinct().size == lots.size) {
            "FIFO lot ids must be unique in a company snapshot"
        }
        return lots
    }
}
