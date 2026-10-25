package com.example.pos

import com.example.pos.party.PartyPolicy
import com.example.pos.party.PartyPolicy.PartyType
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PartyPolicyTest {

    @Test fun validPartyPasses() {
        assertNull(PartyPolicy.validate("CUST-1", "Acme Traders", ""))
        assertNull(PartyPolicy.validate("c1", "A", "27AAPFU0939F1ZV"))
    }

    @Test fun rejectsBadInputs() {
        assertTrue(PartyPolicy.validate("", "Acme", "") != null)          // empty code
        assertTrue(PartyPolicy.validate("-bad", "Acme", "") != null)      // code can't start with -
        assertTrue(PartyPolicy.validate("c1", "", "") != null)            // empty name
        assertTrue(PartyPolicy.validate("c1", "Acme", "NOTAGSTIN") != null) // malformed GSTIN
    }

    @Test fun bodyCarriesRequiredFields() {
        val body = PartyPolicy.requestBody("CUST-1", "Acme Traders", PartyType.CUSTOMER)
        assertTrue(body.contains("\"code\":\"CUST-1\""))
        assertTrue(body.contains("\"name\":\"Acme Traders\""))
        assertTrue(body.contains("\"party_type\":\"customer\""))
        assertTrue(!body.contains("gstin"))
    }

    @Test fun bodyIncludesOptionalsWhenPresentAndUppercasesGstin() {
        val body = PartyPolicy.requestBody(
            "S1", "Supplier Co", PartyType.SUPPLIER,
            gstin = "27aapfu0939f1zv", phone = "9999999999", email = "a@b.com",
        )
        assertTrue(body.contains("\"party_type\":\"supplier\""))
        assertTrue(body.contains("\"gstin\":\"27AAPFU0939F1ZV\"")) // uppercased
        assertTrue(body.contains("\"phone\":\"9999999999\""))
        assertTrue(body.contains("\"email\":\"a@b.com\""))
    }

    @Test fun patchBodyIncludesEmptyOptionalFieldsSoTheServerCanClearThem() {
        val body = PartyPolicy.patchRequestBody("C1", "Acme Updated", PartyType.CUSTOMER, "", "")
        assertTrue(body.contains("\"code\":\"C1\""))
        assertTrue(body.contains("\"name\":\"Acme Updated\""))
        assertTrue(body.contains("\"party_type\":\"customer\""))
        assertTrue(body.contains("\"gstin\":\"\""))
        assertTrue(body.contains("\"phone\":\"\""))
    }

    @Test fun patchBodyCarriesGroupAssignmentOrExplicitClear() {
        val assigned = PartyPolicy.patchRequestBody("C1", "Acme", PartyType.CUSTOMER, "", "", 7)
        val cleared = PartyPolicy.patchRequestBody("C1", "Acme", PartyType.CUSTOMER, "", "", null)
        assertTrue(assigned.contains("\"group_id\":7"))
        assertTrue(cleared.contains("\"group_id\":null"))
    }
}
