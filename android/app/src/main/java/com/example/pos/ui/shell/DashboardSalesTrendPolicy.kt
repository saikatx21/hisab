package com.example.pos.ui.shell

import java.math.BigDecimal
import java.math.RoundingMode

data class SalesTrendChange(val percentage: BigDecimal, val direction: Direction) {
    enum class Direction { UP, DOWN, FLAT }
}

object DashboardSalesTrendPolicy {
    fun change(currentPaise: Long?, previousPaise: Long?): SalesTrendChange? {
        val current = currentPaise ?: return null
        val previous = previousPaise ?: return null
        if (previous <= 0L) return null
        val percentage = BigDecimal.valueOf(current).subtract(BigDecimal.valueOf(previous))
            .multiply(BigDecimal.valueOf(100))
            .divide(BigDecimal.valueOf(previous), 1, RoundingMode.HALF_UP)
        return SalesTrendChange(
            percentage = percentage,
            direction = when (percentage.signum()) {
                1 -> SalesTrendChange.Direction.UP
                -1 -> SalesTrendChange.Direction.DOWN
                else -> SalesTrendChange.Direction.FLAT
            },
        )
    }
}
