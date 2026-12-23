package com.example.pos.ledger

import com.example.pos.data.LocalFifoLotEntity
import com.example.pos.stock.StockAdjustPolicy
import java.time.LocalDate

data class LocalStockAdjustmentDraft(
    val scope: String,
    val clientRef: String,
    val productId: String,
    val quantityMilli: Long,
    val reason: String,
    val date: String,
    val narration: String,
    val actorUserId: Int,
    val postedAtMillis: Long,
    val direction: StockAdjustPolicy.Direction = StockAdjustPolicy.Direction.OUT,
    val inputCostPaise: Long? = null,
)

data class LocalStockAdjustmentPlan(
    val costPaise: Long,
    val remainingLots: List<LocalFifoLotEntity>,
    val lines: List<LocalJournalLine>,
    val inboundLot: LocalFifoLotEntity? = null,
)

/** Supported local stock adjustments posted at submitted or cached FIFO cost. */
object LocalStockAdjustmentPolicy {
    private const val MAX_SAFE_INTEGER = 9_007_199_254_740_991L
    private const val MAX_ADJUSTMENT_QTY_MILLI = 100_000_000L
    private const val STOCK_ACCOUNT = "1200"
    private const val GOODS_WRITTEN_OFF_ACCOUNT = "5100"
    private const val OPENING_STOCK_ADJUSTMENT_ACCOUNT = "3100"

    fun localReasonsFor(direction: StockAdjustPolicy.Direction): List<String> =
        if (direction == StockAdjustPolicy.Direction.OUT) StockAdjustPolicy.OUT_REASONS else StockAdjustPolicy.IN_REASONS

    fun validateLocal(
        scope: String,
        clientRef: String,
        productId: String,
        direction: StockAdjustPolicy.Direction,
        quantityMilli: Long,
        reason: String,
        costPaise: Long?,
    ): String? {
        if (scope.isBlank()) return "company scope is required"
        if (clientRef.length !in 1..128 || clientRef.trim() != clientRef) return "adjustment reference is invalid"
        if (productId.isBlank() || productId.length > 128 || productId.trim() != productId) return "pick an item"
        if (quantityMilli !in 1..MAX_ADJUSTMENT_QTY_MILLI) {
            return "quantity must be positive and within supported range"
        }
        if (reason !in localReasonsFor(direction)) return "reason is not enabled for local posting"
        if (direction == StockAdjustPolicy.Direction.IN) {
            if (costPaise == null || costPaise !in 1..MAX_SAFE_INTEGER) return "inbound adjustment requires a positive safe-integer total cost in paise"
        } else if (costPaise != null) return "outbound adjustment cost is derived from FIFO"
        return null
    }

    fun plan(
        draft: LocalStockAdjustmentDraft,
        lots: List<LocalFifoLotEntity>,
        availableAccounts: Set<String>,
    ): LocalStockAdjustmentPlan {
        validateLocal(
            scope = draft.scope,
            clientRef = draft.clientRef,
            productId = draft.productId,
            direction = draft.direction,
            quantityMilli = draft.quantityMilli,
            reason = draft.reason,
            costPaise = draft.inputCostPaise,
        )?.let { throw IllegalArgumentException(it) }
        require(runCatching { LocalDate.parse(draft.date) }.isSuccess) { "Adjustment date must be a valid ISO date" }
        require(draft.narration.length <= 500) { "Adjustment narration cannot exceed 500 characters" }
        require(draft.actorUserId > 0) { "A signed-in actor is required for local posting" }
        require(draft.postedAtMillis > 0) { "Posting time is required" }
        val contraAccount = if (draft.direction == StockAdjustPolicy.Direction.IN) OPENING_STOCK_ADJUSTMENT_ACCOUNT else GOODS_WRITTEN_OFF_ACCOUNT
        require(availableAccounts.containsAll(setOf(STOCK_ACCOUNT, contraAccount))) {
            "The company chart is missing a stock adjustment account"
        }

        if (draft.direction == StockAdjustPolicy.Direction.IN) {
            val cost = requireNotNull(draft.inputCostPaise)
            val nextLotId = Math.addExact(lots.asSequence().filter { it.scope == draft.scope }.maxOfOrNull { it.lotId } ?: 0L, 1L)
            val lines = LocalLedgerPostingPolicy.validate(
                listOf(
                    LocalJournalLine(STOCK_ACCOUNT, cost, 0L),
                    LocalJournalLine(OPENING_STOCK_ADJUSTMENT_ACCOUNT, 0L, cost),
                ),
            ).lines
            return LocalStockAdjustmentPlan(
                costPaise = cost,
                remainingLots = lots,
                lines = lines,
                inboundLot = LocalFifoLotEntity(
                    scope = draft.scope,
                    lotId = nextLotId,
                    productId = draft.productId,
                    locationId = null,
                    qtyRemainingMilli = draft.quantityMilli,
                    costRemainingPaise = cost,
                    receivedAt = draft.date,
                ),
            )
        }

        val fifo = LocalFifoConsumePolicy.plan(
            scope = draft.scope,
            productId = draft.productId,
            kind = "good",
            requestedMilli = draft.quantityMilli,
            lots = lots,
        )
        require(fifo.cogsPaise in 1..MAX_SAFE_INTEGER) { "FIFO stock adjustment cost must be positive safe integer paise" }
        val lines = LocalLedgerPostingPolicy.validate(
            listOf(
                LocalJournalLine(GOODS_WRITTEN_OFF_ACCOUNT, fifo.cogsPaise, 0L),
                LocalJournalLine(STOCK_ACCOUNT, 0L, fifo.cogsPaise),
            ),
        ).lines
        return LocalStockAdjustmentPlan(fifo.cogsPaise, fifo.remainingLots, lines)
    }
}
