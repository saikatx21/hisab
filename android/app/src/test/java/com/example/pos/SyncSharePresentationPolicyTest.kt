package com.example.pos

import com.example.pos.ui.shell.SyncSharePresentationPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncSharePresentationPolicyTest {
    @Test
    fun syncIsOnOnlyForAConfiguredSignedInSession() {
        assertTrue(SyncSharePresentationPolicy.isEnabled(signedIn = true, apiConfigured = true))
        assertFalse(SyncSharePresentationPolicy.isEnabled(signedIn = false, apiConfigured = true))
        assertFalse(SyncSharePresentationPolicy.isEnabled(signedIn = true, apiConfigured = false))
    }

    @Test
    fun phoneSubtitleUsesOnlySavedBusinessPhoneAndHasExplicitFallback() {
        assertEquals("+91 98765 43210", SyncSharePresentationPolicy.phoneSubtitle(" +91 98765 43210 ", "Not Set"))
        assertEquals("Not Set", SyncSharePresentationPolicy.phoneSubtitle(null, "Not Set"))
        assertEquals("Not Set", SyncSharePresentationPolicy.phoneSubtitle("  ", "Not Set"))
    }
}
