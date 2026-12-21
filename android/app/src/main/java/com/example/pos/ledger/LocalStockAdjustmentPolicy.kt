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
)

data class LocalStockAdjustmentPlan(
    val costPaise: Long,
    val remainingLots: List<LocalFifoLotEntity>,
    val lines: List<LocalJournalLine>,
)

/** Existing supported stock-out adjustments posted at cached FIFO cost. */
object LocalStockAdjustmentPolicy {
    private const val MAX_SAFE_INTEGER = 9_007_199_254_740_991L
    private const val MAX_ADJUSTMENT_QTY_MILLI = 100_000_000L
    private const val STOCK_ACCOUNT = "1200"
    private const val GOODS_WRITTEN_OFF_ACCOUNT = "5100"

    fun localReasonsFor(direction: StockAdjustPolicy.Direction): List<String> =
        if (direction == StockAdjustPolicy.Direction.OUT) StockAdjustPolicy.OUT_REASONS else emptyList()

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
        if (direction == StockAdjustPolicy.Direction.IN) {
            return "inbound stock adjustment cost policy is not configured"
        }
        if (quantityMilli !in 1..MAX_ADJUSTMENT_QTY_MILLI) {
            return "quantity must be positive and within supported range"
        }
        if (reason !in localReasonsFor(direction)) return "reason is not enabled for local posting"
        if (costPaise != null) return "outbound adjustment cost is derived from FIFO"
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
            direction = StockAdjustPolicy.Direction.OUT,
            quantityMilli = draft.quantityMilli,
            reason = draft.reason,
            costPaise = null,
        )?.let { throw IllegalArgumentException(it) }
        require(runCatching { LocalDate.parse(draft.date) }.isSuccess) { "Adjustment date must be a valid ISO date" }
        require(draft.narration.length <= 500) { "Adjustment narration cannot exceed 500 characters" }
        require(draft.actorUserId > 0) { "A signed-in actor is required for local posting" }
        require(draft.postedAtMillis > 0) { "Posting time is required" }
        require(availableAccounts.containsAll(setOf(STOCK_ACCOUNT, GOODS_WRITTEN_OFF_ACCOUNT))) {
            "The company chart is missing a stock adjustment account"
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
