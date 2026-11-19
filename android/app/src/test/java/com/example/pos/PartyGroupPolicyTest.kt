package com.example.pos

import com.example.pos.party.PartyGroupPolicy
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PartyGroupPolicyTest {
    @Test fun validGroupPassesAndBodyEscapesFields() {
        assertNull(PartyGroupPolicy.validate("South Zone", "region", "Retail customers"))
        val body = PartyGroupPolicy.requestBody("South Zone", "region", "Retail \"customers\"")
        assertTrue(body.contains("\"name\":\"South Zone\""))
        assertTrue(body.contains("Retail \\\"customers\\\""))
    }

    @Test fun invalidGroupFieldsAreRejected() {
        assertTrue(PartyGroupPolicy.validate("", "", "") != null)
        assertTrue(PartyGroupPolicy.validate("x".repeat(101), "", "") != null)
        assertTrue(PartyGroupPolicy.validate("x", "x".repeat(65), "") != null)
        assertTrue(PartyGroupPolicy.validate("x", "", "x".repeat(501)) != null)
    }
}
