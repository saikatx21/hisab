package com.example.pos

import com.example.pos.loan.LoanPaymentEntryPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LoanPaymentEntryPolicyTest {
    @Test
    fun acceptsOnlyPositiveSafeAmountsValidDatesAndSupportedModes() {
        assertNull(LoanPaymentEntryPolicy.validate(100L, "2026-04-01", "bank", false))
        assertNull(LoanPaymentEntryPolicy.validate(100L, "2026-04-01", "cash", false))
        assertNull(LoanPaymentEntryPolicy.validate(100L, "2026-04-01", "cheque", true))
        assertEquals(LoanPaymentEntryPolicy.Error.AMOUNT, LoanPaymentEntryPolicy.validate(0L, "2026-04-01", "cash", false))
        assertEquals(LoanPaymentEntryPolicy.Error.AMOUNT, LoanPaymentEntryPolicy.validate(null, "2026-04-01", "cash", false))
        assertEquals(LoanPaymentEntryPolicy.Error.DATE, LoanPaymentEntryPolicy.validate(100L, "2026-02-30", "cash", false))
        assertEquals(LoanPaymentEntryPolicy.Error.MODE, LoanPaymentEntryPolicy.validate(100L, "2026-04-01", "upi", false))
    }

    @Test
    fun requestFingerprintIsStableForRetriesAndChangesWithRequestValues() {
        val first = LoanPaymentEntryPolicy.requestFingerprint(100L, "2026-04-01", "cash", null, null, null)
        val retry = LoanPaymentEntryPolicy.requestFingerprint(100L, "2026-04-01", "cash", null, null, null)
        val changed = LoanPaymentEntryPolicy.requestFingerprint(200L, "2026-04-01", "cash", null, null, null)
        assertEquals(first, retry)
        assertEquals(false, first == changed)
    }

    @Test
    fun chequeDetailsMustMatchSettlementMode() {
        assertEquals(LoanPaymentEntryPolicy.Error.CHEQUE_REQUIRED, LoanPaymentEntryPolicy.validate(100L, "2026-04-01", "cheque", false))
        assertEquals(LoanPaymentEntryPolicy.Error.CHEQUE_NOT_ALLOWED, LoanPaymentEntryPolicy.validate(100L, "2026-04-01", "cash", true))
    }
}
