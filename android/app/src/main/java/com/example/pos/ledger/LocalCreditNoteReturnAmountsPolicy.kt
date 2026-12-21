package com.example.pos.ledger

import java.math.BigInteger

data class LocalCreditNoteRoundedTotal(val totalPaise: Long, val roundOffPaise: Long)

/** Worker `safePortion` and cumulative credit-note total rounding parity. */
object LocalCreditNoteReturnAmountsPolicy {
    private const val MAX_SAFE_INTEGER = 9_007_199_254_740_991L

    fun portion(valuePaise: Long, part: Long, whole: Long): Long {
        require(valuePaise in 0..MAX_SAFE_INTEGER && whole in 1..MAX_SAFE_INTEGER && part in 0..whole) {
            "Return amount portion is outside the supported integer range"
        }
        if (part == 0L || valuePaise == 0L) return 0L
        if (part == whole) return valuePaise
        val product = BigInteger.valueOf(valuePaise).multiply(BigInteger.valueOf(part))
        val denominator = BigInteger.valueOf(whole)
        val half = denominator.divide(BigInteger.valueOf(2L))
        val maxSafe = BigInteger.valueOf(MAX_SAFE_INTEGER)
        require(product <= maxSafe && product <= maxSafe.subtract(half)) {
            "Credit-note portion exceeds the Worker's safe integer range"
        }
        return product.add(half).divide(denominator).longValueExact()
    }

    fun total(
        originalTotalPaise: Long,
        originalRoundOffPaise: Long,
        previouslyCreditedPaise: Long,
        previouslyReturnedGrossPaise: Long,
        currentGrossPaise: Long,
        finalReturn: Boolean,
    ): LocalCreditNoteRoundedTotal {
        require(originalTotalPaise in 0..MAX_SAFE_INTEGER &&
            originalRoundOffPaise in -MAX_SAFE_INTEGER..MAX_SAFE_INTEGER &&
            previouslyCreditedPaise in 0..originalTotalPaise &&
            previouslyReturnedGrossPaise in 0..MAX_SAFE_INTEGER &&
            currentGrossPaise in 0..MAX_SAFE_INTEGER) {
            "Credit-note total is outside the supported integer range"
        }
        val totalPaise = if (finalReturn) {
            originalTotalPaise - previouslyCreditedPaise
        } else {
            val originalGrossPaise = Math.subtractExact(originalTotalPaise, originalRoundOffPaise)
            require(originalGrossPaise in 0..MAX_SAFE_INTEGER) { "Original sale gross is invalid" }
            val roundOffEnabled = roundToHundred(originalGrossPaise) == originalTotalPaise
            val cumulativeGross = Math.addExact(previouslyReturnedGrossPaise, currentGrossPaise)
            require(cumulativeGross <= MAX_SAFE_INTEGER) { "Returned gross exceeds safe integer range" }
            minOf(originalTotalPaise, if (roundOffEnabled) roundToHundred(cumulativeGross) else cumulativeGross) -
                previouslyCreditedPaise
        }
        require(totalPaise in 0..MAX_SAFE_INTEGER) { "Credit-note total exceeds remaining sale value" }
        return LocalCreditNoteRoundedTotal(totalPaise, Math.subtractExact(totalPaise, currentGrossPaise))
    }

    private fun roundToHundred(totalPaise: Long): Long {
        val rounded = BigInteger.valueOf(totalPaise).add(BigInteger.valueOf(50L))
            .divide(BigInteger.valueOf(100L)).multiply(BigInteger.valueOf(100L))
        require(rounded <= BigInteger.valueOf(MAX_SAFE_INTEGER)) { "Round-off exceeds safe integer range" }
        return rounded.longValueExact()
    }
}
