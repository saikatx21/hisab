package com.example.pos.ledger

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoucherReferenceDisplayPolicyTest {
    @Test
    fun hidesInternalReferencesAndItemIdsButKeepsHumanReferences() {
        assertTrue(VoucherReferenceDisplayPolicy.reference("opening:item-92847:1760000000000")!!.matches(Regex("TXN-[0-9A-F]{8}")))
        assertTrue(VoucherReferenceDisplayPolicy.reference("66bfb327-469c-449f-9e04-b6d944a5cbd3")!!.matches(Regex("TXN-[0-9A-F]{8}")))
        assertEquals("Opening stock", VoucherReferenceDisplayPolicy.narration("Opening stock item-92847"))
        assertEquals("JV-2026-004", VoucherReferenceDisplayPolicy.reference("JV-2026-004"))
        assertTrue(VoucherReferenceDisplayPolicy.reference("LONG-TRANSACTION-REFERENCE")!!.endsWith("…"))
        assertEquals("Journal entry", VoucherReferenceDisplayPolicy.narration("Journal entry"))
    }
}
