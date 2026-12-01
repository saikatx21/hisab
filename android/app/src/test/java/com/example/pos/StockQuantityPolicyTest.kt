package com.example.pos

import com.example.pos.stock.StockQuantityPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class StockQuantityPolicyTest {
    @Test
    fun parsesAndFormatsThreeDecimalQuantitiesWithoutTruncation() {
        assertEquals(900L, StockQuantityPolicy.parseMilli("0.9"))
        assertEquals(3_250L, StockQuantityPolicy.parseMilli("3.250"))
        assertEquals("0.9", StockQuantityPolicy.decimalText(900))
        assertEquals("3.25", StockQuantityPolicy.decimalText(3_250))
    }

    @Test
    fun rejectsInvalidScaleNegativeAndOverflow() {
        assertThrows(IllegalArgumentException::class.java) { StockQuantityPolicy.parseMilli("1.0001") }
        assertThrows(IllegalArgumentException::class.java) { StockQuantityPolicy.parseMilli("-0.1") }
        assertThrows(ArithmeticException::class.java) { StockQuantityPolicy.parseMilli("999999999999999999999") }
    }

    @Test
    fun wholeUnitCartAvailabilityAndLocalDecrementUseMilliUnits() {
        assertEquals(0, StockQuantityPolicy.wholeUnits(900))
        assertEquals(3, StockQuantityPolicy.wholeUnits(3_999))
        assertEquals(2_250L, StockQuantityPolicy.afterWholeUnitSale(3_250, 1))
        assertEquals(0L, StockQuantityPolicy.afterWholeUnitSale(900, 1))
    }
}
