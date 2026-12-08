package com.example.pos

import com.example.pos.ui.shell.ShellCompanyHeaderPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShellCompanyHeaderPolicyTest {
    @Test
    fun preservesSavedBusinessNameSpellingAndFallsBackWhenMissing() {
        assertEquals("myShop pvt ltd", ShellCompanyHeaderPolicy.displayName("  myShop pvt ltd  "))
        assertEquals("Hisab", ShellCompanyHeaderPolicy.displayName("  "))
        assertEquals("M", ShellCompanyHeaderPolicy.mark("myShop pvt ltd"))
        assertEquals("H", ShellCompanyHeaderPolicy.mark(""))
    }

    @Test
    fun companyNameResponseIsDiscardedAfterCompanyOrSessionChanges() {
        assertTrue(ShellCompanyHeaderPolicy.isSameScope("company-a", "session-a", "company-a", "session-a"))
        assertFalse(ShellCompanyHeaderPolicy.isSameScope("company-a", "session-a", "company-b", "session-a"))
        assertFalse(ShellCompanyHeaderPolicy.isSameScope("company-a", "session-a", "company-a", "session-b"))
        assertFalse(ShellCompanyHeaderPolicy.isSameScope(null, "session-a", null, "session-a"))
    }
}
