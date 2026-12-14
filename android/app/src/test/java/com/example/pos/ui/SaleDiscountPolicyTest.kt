package com.example.pos.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class SaleDiscountPolicyTest {
    @Test
    fun parsesPaiseWithoutFloatingPointOrFractionalPaisa() {
        assertEquals(12345, SaleDiscountPolicy.parsePaise("123.45"))
        assertEquals(100, SaleDiscountPolicy.parsePaise("1"))
        assertNull(SaleDiscountPolicy.parsePaise("1.001"))
        assertNull(SaleDiscountPolicy.parsePaise("-1"))
    }

    @Test
    fun allocatesByTaxableValueAndPreservesEveryPaisa() {
        assertEquals(listOf(1, 2), SaleDiscountPolicy.allocateInvoiceDiscount(listOf(100, 200), listOf(0, 0), 3))
    }

    @Test
    fun stableRowOrderBreaksEqualRemainderTies() {
        assertEquals(listOf(1, 0), SaleDiscountPolicy.allocateInvoiceDiscount(listOf(1, 1), listOf(0, 0), 1))
    }

    @Test
    fun saturatedLineRedistributesUnusedDiscountWithoutExceedingCapacity() {
        assertEquals(listOf(1, 100), SaleDiscountPolicy.allocateInvoiceDiscount(listOf(100, 200), listOf(99, 0), 101))
    }

    @Test
    fun rejectsDiscountBeyondRemainingTaxableValue() {
        assertThrows(IllegalArgumentException::class.java) {
            SaleDiscountPolicy.allocateInvoiceDiscount(listOf(10), listOf(2), 9)
        }
    }
}
