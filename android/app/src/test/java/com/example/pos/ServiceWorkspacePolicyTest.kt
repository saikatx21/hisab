package com.example.pos

import com.example.pos.ui.shell.ServiceAccess
import com.example.pos.ui.shell.ServiceWorkspaceRow
import com.example.pos.ui.shell.serviceRowAccess
import com.example.pos.ui.shell.serviceWorkspaceReadOnly
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServiceWorkspacePolicyTest {

    private val management = listOf(
        ServiceWorkspaceRow.RATE_CARDS,
        ServiceWorkspaceRow.PROJECTS,
        ServiceWorkspaceRow.TIMESHEETS,
    )

    @Test fun `cached services are always a browsable capability`() {
        for (signedIn in listOf(true, false)) {
            for (configured in listOf(true, false)) {
                assertEquals(
                    ServiceAccess.CAPABILITY,
                    serviceRowAccess(ServiceWorkspaceRow.CACHED_SERVICES, signedIn, configured),
                )
            }
        }
    }

    @Test fun `management rows need secure sign-in when configured but signed out`() {
        for (row in management) {
            assertEquals(
                "row $row",
                ServiceAccess.SECURE_SIGN_IN,
                serviceRowAccess(row, signedIn = false, apiConfigured = true),
            )
        }
    }

    @Test fun `an unconfigured till is told to configure before anything else`() {
        for (row in management) {
            assertEquals(
                "row $row",
                ServiceAccess.CONFIGURE,
                serviceRowAccess(row, signedIn = false, apiConfigured = false),
            )
        }
    }

    @Test fun `a signed-in admin gets the management capability`() {
        for (row in management) {
            for (configured in listOf(true, false)) {
                assertEquals(
                    "row $row configured=$configured",
                    ServiceAccess.CAPABILITY,
                    serviceRowAccess(row, signedIn = true, apiConfigured = configured),
                )
            }
        }
    }

    @Test fun `the till token never unlocks management by itself`() {
        // The till is configured but not signed in: management must stay locked,
        // never silently become a capability.
        for (row in management) {
            assertFalse(
                "row $row must not be a capability for a till-only build",
                serviceRowAccess(row, signedIn = false, apiConfigured = true) == ServiceAccess.CAPABILITY,
            )
        }
    }

    @Test fun `the workspace is read-only exactly when signed out`() {
        assertTrue(serviceWorkspaceReadOnly(signedIn = false))
        assertFalse(serviceWorkspaceReadOnly(signedIn = true))
    }
}
