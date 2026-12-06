package com.example.pos

import com.example.pos.ui.shell.BankAccountDisplayPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
}
