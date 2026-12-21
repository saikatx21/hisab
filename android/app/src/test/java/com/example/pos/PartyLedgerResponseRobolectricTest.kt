package com.example.pos

import com.example.pos.net.PosApi
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PartyLedgerResponseRobolectricTest {
    @Test fun `party ledger parser preserves Worker paise beyond Int range`() {
        val largePaise = 2_147_483_648L
        val payload = JSONObject()
            .put("party", JSONObject().put("id", 51).put("code", "CUST-51").put("name", "Customer A").put("party_type", "customer"))
            .put("outstanding_paise", largePaise)
            .put("aging", JSONObject().put("0_30", largePaise).put("31_60", 0).put("61_90", 0).put("90_plus", 0))
            .put("entries", JSONArray().put(
                JSONObject()
                    .put("type", "receipt")
                    .put("date", "2026-12-20")
                    .put("amount_paise", largePaise)
                    .put("balance_paise", largePaise)
                    .put("cash_amount_paise", largePaise)
                    .put("discount_paise", 0)
            ))
            .put("as_of", "2026-12-20")

        val ledger = PosApi.parsePartyLedgerResponse(payload)

        assertEquals(largePaise, ledger.outstandingPaise)
        assertEquals(largePaise, ledger.aging["0_30"])
        assertEquals(largePaise, ledger.entries.single().amountPaise)
        assertEquals(largePaise, ledger.entries.single().balancePaise)
        assertEquals(largePaise, ledger.entries.single().cashAmountPaise)
    }
}
