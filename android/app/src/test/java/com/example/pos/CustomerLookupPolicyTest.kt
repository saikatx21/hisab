package com.example.pos

import com.example.pos.party.CustomerLookupPolicy
import com.example.pos.party.CustomerLookupPolicy.Failure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomerLookupPolicyTest {
    @Test fun statusFailuresDoNotMasqueradeAsEmptyCustomers() {
        assertEquals(Failure.SIGN_IN_REQUIRED, CustomerLookupPolicy.failureForStatus(401))
        assertEquals(Failure.FORBIDDEN, CustomerLookupPolicy.failureForStatus(403))
        assertEquals(Failure.UNAVAILABLE, CustomerLookupPolicy.failureForStatus(404))
        for (status in listOf(400, 429, 500, 503)) {
            assertEquals(Failure.CONNECTION, CustomerLookupPolicy.failureForStatus(status))
        }
        assertNull(CustomerLookupPolicy.failureForStatus(200))
    }

    @Test fun onlyTheSameLiveLoginMayReuseSelectionOrLookupResults() {
        assertTrue(CustomerLookupPolicy.isCurrentSession("login-a", "login-a"))
        assertFalse(CustomerLookupPolicy.isCurrentSession("login-a", "login-b"))
        assertFalse(CustomerLookupPolicy.isCurrentSession("login-a", null))
        assertFalse(CustomerLookupPolicy.isCurrentSession(null, "login-a"))
        assertFalse(CustomerLookupPolicy.isCurrentSession(null, null))
        assertFalse(CustomerLookupPolicy.isCurrentSession("", ""))
    }
}
