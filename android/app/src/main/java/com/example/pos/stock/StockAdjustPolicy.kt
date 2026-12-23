package com.example.pos.stock

/**
 * Pure logic for a stock add/adjust request. No Android, no network, no
 * org.json (the Android unit-test stub throws), so this is unit-testable on the
 * plain JVM. The real HTTP call lives in PosApi.
 *
 * Mirrors the server contract in worker/src/index.js recordStockAdjustment:
 *   direction 'in'  reasons: found, recount_up, production_in  (needs cost_paise)
 *   direction 'out' reasons: recount_down, shrinkage           (cost derived FIFO)
 * ITC-reversal reasons (damage/theft/free_sample/expiry) are deliberately NOT
 * offered: the server refuses them (409) because they need the separate
 * Section 17(5)(h) ITC-reversal workflow.
 */
object StockAdjustPolicy {

    enum class Direction(val wire: String) { IN("in"), OUT("out") }

    /** Reasons the server accepts, per direction. Order is display order. */
    val IN_REASONS = listOf("found", "recount_up", "production_in")
    val OUT_REASONS = listOf("recount_down", "shrinkage")

    fun reasonsFor(direction: Direction): List<String> =
        if (direction == Direction.IN) IN_REASONS else OUT_REASONS

    /** JSON-escape a string value (quotes, backslash, control chars). */
    private fun esc(s: String): String {
        val sb = StringBuilder()
        for (c in s) {
            when (c) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (c < ' ') sb.append("\\u%04x".format(c.code)) else sb.append(c)
            }
        }
        return sb.toString()
    }

    /**
     * Validate inputs before a network call. Returns an error message, or null
     * when the request is well-formed.
     *
     * @param costPaise required positive safe-integer paise only for a stock-IN (total cost, not
     *   per unit). For a stock-OUT it is ignored (server derives FIFO cost).
     */
    fun validate(
        productId: String,
        direction: Direction,
        qty: Int,
        reason: String,
        costPaise: Long?,
    ): String? = validateMilli(productId, direction, qty.toLong() * 1_000L, reason, costPaise)

    fun validateMilli(
        productId: String,
        direction: Direction,
        quantityMilli: Long,
        reason: String,
        costPaise: Long?,
    ): String? {
        if (productId.isBlank()) return "pick an item"
        if (quantityMilli !in 1..100_000_000L) return "quantity must be positive with at most three decimal places"
        if (reason !in reasonsFor(direction)) return "pick a reason"
        if (direction == Direction.IN) {
            if (costPaise == null || costPaise !in 1..9_007_199_254_740_991L) {
                return "enter a positive total cost within the safe paise range"
            }
        }
        return null
    }

    /**
     * Build the JSON body for POST /stock-adjustments. Assumes validate() passed.
     * cost_paise is included only for a stock-in.
     */
    fun requestBody(
        productId: String,
        direction: Direction,
        qty: Int,
        reason: String,
        costPaise: Long?,
        clientRef: String,
        narration: String = "",
        txnDate: String? = null,
    ): String = requestBodyMilli(productId, direction, qty.toLong() * 1_000L, reason, costPaise, clientRef, narration, txnDate)

    fun requestBodyMilli(
        productId: String,
        direction: Direction,
        quantityMilli: Long,
        reason: String,
        costPaise: Long?,
        clientRef: String,
        narration: String = "",
        txnDate: String? = null,
    ): String {
        val sb = StringBuilder()
        sb.append('{')
        sb.append("\"product_id\":\"").append(esc(productId)).append("\",")
        sb.append("\"direction\":\"").append(direction.wire).append("\",")
        sb.append("\"qty\":").append(java.math.BigDecimal.valueOf(quantityMilli, 3).stripTrailingZeros().toPlainString()).append(',')
        sb.append("\"reason\":\"").append(esc(reason)).append("\",")
        sb.append("\"client_ref\":\"").append(esc(clientRef)).append('"')
        if (direction == Direction.IN && costPaise != null) {
            sb.append(",\"cost_paise\":").append(costPaise)
        }
        if (narration.isNotBlank()) sb.append(",\"narration\":\"").append(esc(narration)).append('"')
        if (txnDate != null && txnDate.isNotBlank()) sb.append(",\"txn_date\":\"").append(esc(txnDate)).append('"')
        sb.append('}')
        return sb.toString()
    }
}
