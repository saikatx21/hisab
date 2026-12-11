package com.example.pos

import com.example.pos.ui.shell.BankAccountDisplayPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BankAccountDisplayPolicyTest {
    @Test fun `only the last four account digits are displayed`() {
        assertEquals("•••• 3456", BankAccountDisplayPolicy.maskAccountNumber("12-34 56"))
    }

    @Test fun `short account values are fully masked`() {
        assertEquals("••••", BankAccountDisplayPolicy.maskAccountNumber("1234"))
    }

    @Test fun `missing account number stays absent`() {
        assertNull(BankAccountDisplayPolicy.maskAccountNumber(null))
        assertNull(BankAccountDisplayPolicy.maskAccountNumber("  "))
    }

    @Test fun `account snapshot applies only to its captured company and login`() {
        assertTrue(BankAccountDisplayPolicy.isCurrentScope("company-a", "session-a", "company-a", "session-a"))
        assertFalse(BankAccountDisplayPolicy.isCurrentScope("company-a", "session-a", "company-b", "session-a"))
        assertFalse(BankAccountDisplayPolicy.isCurrentScope("company-a", "session-a", "company-a", "session-b"))
    }

    @Test fun `payment link updates require admin access and the captured company and login`() {
        assertTrue(BankAccountDisplayPolicy.mayUpdatePaymentLinks(true, true, "company-a", "session-a", "company-a", "session-a"))
        assertFalse(BankAccountDisplayPolicy.mayUpdatePaymentLinks(false, true, "company-a", "session-a", "company-a", "session-a"))
        assertFalse(BankAccountDisplayPolicy.mayUpdatePaymentLinks(true, false, "company-a", "session-a", "company-a", "session-a"))
        assertFalse(BankAccountDisplayPolicy.mayUpdatePaymentLinks(true, true, null, "session-a", null, "session-a"))
        assertFalse(BankAccountDisplayPolicy.mayUpdatePaymentLinks(true, true, "company-a", null, "company-a", null))
        assertFalse(BankAccountDisplayPolicy.mayUpdatePaymentLinks(true, true, "company-a", "session-a", "company-b", "session-a"))
        assertFalse(BankAccountDisplayPolicy.mayUpdatePaymentLinks(true, true, "company-a", "session-a", "company-a", "session-b"))
    }
}
