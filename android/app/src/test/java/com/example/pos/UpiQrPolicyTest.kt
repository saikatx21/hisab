package com.example.pos

import com.example.pos.payment.UpiQrPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UpiQrPolicyTest {

    @Test fun buildsPathForAPositiveAmount() {
        val r = UpiQrPolicy.build(11800)
        assertTrue(r is UpiQrPolicy.Result.Ok)
        val ok = r as UpiQrPolicy.Result.Ok
        assertEquals("/upi/payment-uri?amount_paise=11800", ok.path)
        assertEquals(11800, ok.request.amountPaise)
    }

    @Test fun rejectsZeroOrNegativeAmount() {
        assertTrue(UpiQrPolicy.build(0) is UpiQrPolicy.Result.Invalid)
        assertTrue(UpiQrPolicy.build(-5) is UpiQrPolicy.Result.Invalid)
    }

    @Test fun encodesNoteAndRef() {
        val ok = UpiQrPolicy.build(5000, note = "Table 3 & 4", ref = "A/26-27/0007") as UpiQrPolicy.Result.Ok
        assertTrue(ok.path.contains("amount_paise=5000"))
        // space/'&'/'/' must be encoded so they cannot corrupt the query
        assertTrue(ok.path.contains("note="))
        assertTrue(!ok.path.contains("Table 3 & 4"))
        assertTrue(ok.path.contains("ref="))
        assertTrue(!ok.path.contains("A/26-27/0007"))
    }

    @Test fun omitsBlankNoteAndRef() {
        val ok = UpiQrPolicy.build(100, note = "   ", ref = "") as UpiQrPolicy.Result.Ok
        assertEquals("/upi/payment-uri?amount_paise=100", ok.path)
        assertEquals(null, ok.request.note)
        assertEquals(null, ok.request.ref)
    }

    @Test fun boundsNoteAndRefLength() {
        val longNote = "x".repeat(500)
        val ok = UpiQrPolicy.build(100, note = longNote) as UpiQrPolicy.Result.Ok
        // the stored request note is capped at 160 chars
        assertEquals(160, ok.request.note!!.length)
    }
}
