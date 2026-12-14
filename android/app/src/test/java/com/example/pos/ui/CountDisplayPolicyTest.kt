package com.example.pos.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CountDisplayPolicyTest {
    @Test
    fun labelIsTrimmedAndBounded() {
        assertEquals("Box", CountDisplayPolicy.normalizeLabel("  Box  "))
        assertNull(CountDisplayPolicy.normalizeLabel("   "))
        assertNull(CountDisplayPolicy.normalizeLabel("x".repeat(31)))
    }

    @Test
    fun displayCountStaysDecimalTextAndRejectsInvalidValues() {
        assertEquals("2.375", CountDisplayPolicy.normalizeValue(" 2.375 "))
        assertNull(CountDisplayPolicy.normalizeValue("-1"))
        assertNull(CountDisplayPolicy.normalizeValue("1.2345"))
        assertNull(CountDisplayPolicy.normalizeValue("2 boxes"))
    }
}
