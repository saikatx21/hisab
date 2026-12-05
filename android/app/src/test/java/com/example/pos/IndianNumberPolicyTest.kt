package com.example.pos

import com.example.pos.ui.IndianNumberPolicy
import org.junit.Assert.assertEquals
import org.junit.Test

class IndianNumberPolicyTest {
    @Test
    fun formatsAmountsWithIndianDigitGroupingAndFixedPaise() {
        assertEquals("1.23", IndianNumberPolicy.amountFromPaise(123))
        assertEquals("1,23,456.78", IndianNumberPolicy.amountFromPaise(12_345_678))
        assertEquals("10,00,000.00", IndianNumberPolicy.amountFromPaise(100_000_000))
    }

    @Test
    fun currencyIncludesConsistentRupeeSpacingAndKeepsNegativeSignOutside() {
        assertEquals("₹ 1.23", IndianNumberPolicy.currencyFromPaise(123))
        assertEquals("₹ 1,23,456.78", IndianNumberPolicy.currencyFromPaise(12_345_678))
        assertEquals("-₹ 1,23,456.78", IndianNumberPolicy.currencyFromPaise(-12_345_678))
    }
}
