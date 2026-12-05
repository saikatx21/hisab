package com.example.pos

import com.example.pos.ui.IndianDatePolicy
import org.junit.Assert.assertEquals
import org.junit.Test

class IndianDatePolicyTest {
    @Test
    fun rendersBusinessDatesWithTwoDigitYearAndPreservesInvalidInput() {
        assertEquals("06 Dec, 26", IndianDatePolicy.display("2026-12-06"))
        assertEquals("29 Feb, 24", IndianDatePolicy.display("2024-02-29"))
        assertEquals("2026-02-29", IndianDatePolicy.display("2026-02-29"))
    }
}
