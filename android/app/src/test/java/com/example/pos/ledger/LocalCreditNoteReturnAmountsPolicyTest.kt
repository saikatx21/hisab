package com.example.pos.ledger

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class LocalCreditNoteReturnAmountsPolicyTest {
    @Test
    fun repeatedPartialReturnUsesRemainingAmountAndFinalReturnConsumesExactRemainder() {
        val first = LocalCreditNoteReturnAmountsPolicy.portion(1_000L, 1L, 3L)
        val second = LocalCreditNoteReturnAmountsPolicy.portion(1_000L - first, 1L, 2L)
        val final = LocalCreditNoteReturnAmountsPolicy.portion(1_000L - first - second, 1L, 1L)

        assertEquals(listOf(333L, 334L, 333L), listOf(first, second, final))
        assertEquals(1_000L, first + second + final)
    }

    @Test
    fun cumulativeAndFinalTotalsConserveOriginalSaleTotalAndRoundOff() {
        val first = LocalCreditNoteReturnAmountsPolicy.total(
            originalTotalPaise = 200L,
            originalRoundOffPaise = -45L,
            previouslyCreditedPaise = 0L,
            previouslyReturnedGrossPaise = 0L,
            currentGrossPaise = 120L,
            finalReturn = false,
        )
        val final = LocalCreditNoteReturnAmountsPolicy.total(
            originalTotalPaise = 200L,
            originalRoundOffPaise = -45L,
            previouslyCreditedPaise = first.totalPaise,
            previouslyReturnedGrossPaise = 120L,
            currentGrossPaise = 125L,
            finalReturn = true,
        )

        assertEquals(LocalCreditNoteRoundedTotal(100L, -20L), first)
        assertEquals(200L, first.totalPaise + final.totalPaise)
        assertEquals(-25L, final.roundOffPaise)
    }

    @Test
    fun portionCoversZeroFullOddEvenRoundingAndUnsafeOperands() {
        assertEquals(0L, LocalCreditNoteReturnAmountsPolicy.portion(101L, 0L, 3L))
        assertEquals(101L, LocalCreditNoteReturnAmountsPolicy.portion(101L, 3L, 3L))
        assertEquals(3L, LocalCreditNoteReturnAmountsPolicy.portion(5L, 1L, 2L))
        assertEquals(2L, LocalCreditNoteReturnAmountsPolicy.portion(5L, 1L, 3L))

        val maxSafe = 9_007_199_254_740_991L
        assertThrows(IllegalArgumentException::class.java) {
            LocalCreditNoteReturnAmountsPolicy.portion(-1L, 1L, 2L)
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalCreditNoteReturnAmountsPolicy.portion(maxSafe, 2L, 3L)
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalCreditNoteReturnAmountsPolicy.portion(1L, 1L, maxSafe + 1L)
        }
    }

    @Test
    fun cumulativeAndFinalTotalsWorkWithRoundOffEnabledAndDisabled() {
        val enabledFirst = LocalCreditNoteReturnAmountsPolicy.total(
            originalTotalPaise = 200L,
            originalRoundOffPaise = -40L,
            previouslyCreditedPaise = 0L,
            previouslyReturnedGrossPaise = 0L,
            currentGrossPaise = 60L,
            finalReturn = false,
        )
        val enabledSecond = LocalCreditNoteReturnAmountsPolicy.total(
            originalTotalPaise = 200L,
            originalRoundOffPaise = -40L,
            previouslyCreditedPaise = enabledFirst.totalPaise,
            previouslyReturnedGrossPaise = 60L,
            currentGrossPaise = 60L,
            finalReturn = false,
        )
        val enabledFinal = LocalCreditNoteReturnAmountsPolicy.total(
            originalTotalPaise = 200L,
            originalRoundOffPaise = -40L,
            previouslyCreditedPaise = enabledFirst.totalPaise + enabledSecond.totalPaise,
            previouslyReturnedGrossPaise = 120L,
            currentGrossPaise = 120L,
            finalReturn = true,
        )

        assertEquals(LocalCreditNoteRoundedTotal(100L, 40L), enabledFirst)
        assertEquals(LocalCreditNoteRoundedTotal(0L, -60L), enabledSecond)
        assertEquals(LocalCreditNoteRoundedTotal(100L, -20L), enabledFinal)
        assertEquals(200L, enabledFirst.totalPaise + enabledSecond.totalPaise + enabledFinal.totalPaise)

        val disabledFirst = LocalCreditNoteReturnAmountsPolicy.total(
            originalTotalPaise = 175L,
            originalRoundOffPaise = 0L,
            previouslyCreditedPaise = 0L,
            previouslyReturnedGrossPaise = 0L,
            currentGrossPaise = 60L,
            finalReturn = false,
        )
        val disabledFinal = LocalCreditNoteReturnAmountsPolicy.total(
            originalTotalPaise = 175L,
            originalRoundOffPaise = 0L,
            previouslyCreditedPaise = disabledFirst.totalPaise,
            previouslyReturnedGrossPaise = 60L,
            currentGrossPaise = 115L,
            finalReturn = true,
        )

        assertEquals(LocalCreditNoteRoundedTotal(60L, 0L), disabledFirst)
        assertEquals(LocalCreditNoteRoundedTotal(115L, 0L), disabledFinal)
        assertEquals(175L, disabledFirst.totalPaise + disabledFinal.totalPaise)
    }
}
