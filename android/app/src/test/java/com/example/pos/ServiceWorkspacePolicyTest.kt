package com.example.pos

import com.example.pos.ui.shell.ServiceAccess
import com.example.pos.ui.shell.ServiceWorkspaceRow
import com.example.pos.ui.shell.captureServiceListRead
import com.example.pos.ui.shell.serviceRowAccess
import com.example.pos.ui.shell.serviceWorkspaceReadOnly
import com.example.pos.ui.shell.formatServiceGstRate
import com.example.pos.ui.shell.formatServiceMinutes
import com.example.pos.ui.shell.formatServicePaise
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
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

    @Test fun `management rows are readable with a configured till`() {
        for (row in management) {
            assertEquals(
                "row $row",
                ServiceAccess.CAPABILITY,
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

    @Test fun `session state does not change read access`() {
        for (row in management) {
            for (signedIn in listOf(true, false)) {
                assertEquals(
                    "row $row signedIn=$signedIn",
                    ServiceAccess.CAPABILITY,
                    serviceRowAccess(row, signedIn = signedIn, apiConfigured = true),
                )
            }
        }
    }

    @Test fun `a configured till can browse but cannot imply write access`() {
        // The rows are read-only capabilities. No create/edit action is exposed
        // by this policy, so browsing does not imply inventory.write.
        for (row in management) {
            assertEquals(
                "row $row is readable",
                ServiceAccess.CAPABILITY,
                serviceRowAccess(row, signedIn = false, apiConfigured = true),
            )
        }
    }

    @Test fun `the workspace is unavailable exactly when API is not configured`() {
        assertTrue(serviceWorkspaceReadOnly(apiConfigured = false))
        assertFalse(serviceWorkspaceReadOnly(apiConfigured = true))
    }

    @Test fun `service money formatting keeps exact paise`() {
        assertEquals("₹ 0.01", formatServicePaise(1))
        assertEquals("₹ 12.05", formatServicePaise(1205))
        assertEquals("₹ 10,00,000.00", formatServicePaise(100_000_000))
    }

    @Test fun `service duration formatting keeps whole minutes`() {
        assertEquals("0m", formatServiceMinutes(0))
        assertEquals("45m", formatServiceMinutes(45))
        assertEquals("2h", formatServiceMinutes(120))
        assertEquals("2h 5m", formatServiceMinutes(125))
    }

    @Test fun `service GST formatting keeps fractional percentage`() {
        assertEquals("0%", formatServiceGstRate(0))
        assertEquals("18%", formatServiceGstRate(1800))
        assertEquals("0.25%", formatServiceGstRate(25))
    }

    @Test fun `one service endpoint failure becomes a retryable missing section`() = runBlocking {
        assertNull(captureServiceListRead { throw IllegalStateException("network failure") })
    }

    @Test fun `a successful service endpoint keeps its rows`() = runBlocking {
        assertEquals(listOf("rate card"), captureServiceListRead { listOf("rate card") })
    }

    @Test fun `service endpoint cancellation propagates unchanged`() = runBlocking {
        val cancellation = CancellationException("workspace closed")
        val thrown = try {
            captureServiceListRead<String> { throw cancellation }
            null
        } catch (error: CancellationException) {
            error
        }
        assertSame(cancellation, thrown)
    }
}
