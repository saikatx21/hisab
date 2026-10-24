package com.example.pos

import com.example.pos.auth.SessionAuthPolicy
import com.example.pos.customer.Customer
import com.example.pos.customer.CustomerLookupAccess
import com.example.pos.customer.CustomerLookupFailure
import com.example.pos.customer.CustomerLookupResult
import com.example.pos.customer.customerLookupFailureForHttpStatus
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class CustomerLookupTest {
    private val entityA = SessionAuthPolicy.EntityMembership(11, "company-a", "Shop A", "Sales", "sales")
    private val entityB = SessionAuthPolicy.EntityMembership(12, "company-b", "Shop B", "Sales", "sales")
    private fun signedIn() = SessionAuthPolicy.Session(
        "a".repeat(64), 7, "cashier", "sales", "Cashier", listOf(entityA, entityB), entityA,
    )
    private val loaded = CustomerLookupResult.Loaded(listOf(Customer(1, "C001", "Customer One")))

    @Test fun signedOutLookupNeverCallsTransport() {
        val access = CustomerLookupAccess { null }
        assertEquals(CustomerLookupResult.Failed(CustomerLookupFailure.SIGN_IN_REQUIRED),
            access.load(access.capture()) { error("No legacy-token fallback allowed") })
    }

    @Test fun unselectedEntityNeverCallsTransport() {
        val session = signedIn().copy(selectedEntity = null)
        val access = CustomerLookupAccess { session }
        assertEquals(CustomerLookupResult.Failed(CustomerLookupFailure.ENTITY_REQUIRED),
            access.load(access.capture()) { error("No default-company fallback allowed") })
    }

    @Test fun invalidCompanyContextNeverCallsTransport() {
        val session = signedIn().copy(selectedEntity = entityA.copy(companyId = ""))
        val access = CustomerLookupAccess { session }
        assertEquals(CustomerLookupResult.Failed(CustomerLookupFailure.ENTITY_REQUIRED),
            access.load(access.capture()) { error("Invalid entity") })
    }

    @Test fun missingNamedTokenNeverUsesAnotherCredential() {
        val session = signedIn().copy(token = "")
        val access = CustomerLookupAccess { session }
        assertEquals(CustomerLookupResult.Failed(CustomerLookupFailure.SIGN_IN_REQUIRED),
            access.load(access.capture()) { error("No fallback credential") })
    }

    @Test fun invalidEntityIdentifierNeverCallsTransport() {
        val session = signedIn().copy(selectedEntity = entityA.copy(id = 0))
        val access = CustomerLookupAccess { session }
        assertEquals(CustomerLookupResult.Failed(CustomerLookupFailure.ENTITY_REQUIRED),
            access.load(access.capture()) { error("Invalid entity identifier") })
    }

    @Test fun selectedSessionSendsItsOwnTokenAndRetainsMinimalRows() {
        val session = signedIn()
        val access = CustomerLookupAccess { session }
        val request = access.capture()
        assertEquals("Shop A", request.entityName)
        assertSame(loaded, access.load(request) { bearer ->
            assertEquals(session.token, bearer)
            loaded
        })
        assertTrue(access.isCurrent(request))
        assertTrue(request.scopeKey?.contains("company-a") == true)
    }

    @Test fun customRoleIsNotDeniedLocallyBeforeServerPermissionCheck() {
        val session = signedIn().copy(role = "custom", selectedEntity = entityA.copy(roleKey = "custom"))
        val access = CustomerLookupAccess { session }
        assertSame(loaded, access.load(access.capture()) { loaded })
    }

    @Test fun entitySwitchBeforeRequestRejectsOldContextWithoutNetwork() {
        var session = signedIn()
        val access = CustomerLookupAccess { session }
        val request = access.capture()
        access.withSessionChange { session = session.withSelectedEntity(entityB) }
        assertFalse(access.isCurrent(request))
        assertEquals(CustomerLookupResult.Failed(CustomerLookupFailure.SESSION_CHANGED),
            access.load(request) { error("Stale request must not run") })
        assertEquals("Shop B", access.capture().entityName)
    }

    @Test fun switchingAtoBtoADoesNotReviveOldResults() {
        var session = signedIn()
        val access = CustomerLookupAccess { session }
        val request = access.capture()
        access.withSessionChange { session = session.withSelectedEntity(entityB) }
        access.withSessionChange { session = session.withSelectedEntity(entityA) }
        assertFalse(access.isCurrent(request))
        assertTrue(access.capture().scopeKey?.contains("company-a") == true)
    }

    @Test fun sameAccountNewLoginAndRestoredSessionInvalidateOldResults() {
        var session = signedIn()
        val access = CustomerLookupAccess { session }
        val request = access.capture()
        access.withSessionChange { session = session.copy() }
        assertFalse(access.isCurrent(request))
    }

    @Test fun logoutAfterResponseDiscardsRows() {
        var session: SessionAuthPolicy.Session? = signedIn()
        val access = CustomerLookupAccess { session }
        val result = access.load(access.capture()) {
            session = null
            loaded
        }
        assertEquals(CustomerLookupResult.Failed(CustomerLookupFailure.SESSION_CHANGED), result)
    }

    @Test fun unchangedContextCanDisplayResultsAfterActivityRecreation() {
        val session = signedIn()
        val access = CustomerLookupAccess { session }
        assertTrue(access.isCurrent(access.capture()))
    }

    @Test fun networkFailureIsNotReportedAsAnEmptyList() {
        val session = signedIn()
        val access = CustomerLookupAccess { session }
        assertEquals(CustomerLookupResult.Failed(CustomerLookupFailure.CONNECTION),
            access.load(access.capture()) { throw IOException("offline") })
    }

    @Test fun emptySuccessAndDeniedResponseStayDistinct() {
        val session = signedIn()
        val access = CustomerLookupAccess { session }
        val empty = CustomerLookupResult.Loaded(emptyList())
        val denied = CustomerLookupResult.Failed(CustomerLookupFailure.FORBIDDEN)
        assertSame(empty, access.load(access.capture()) { empty })
        assertSame(denied, access.load(access.capture()) { denied })
    }

    @Test fun refreshingAfterPermissionRevocationDoesNotReuseEarlierRows() {
        val session = signedIn()
        val access = CustomerLookupAccess { session }
        assertSame(loaded, access.load(access.capture()) { loaded })
        val denied = CustomerLookupResult.Failed(CustomerLookupFailure.FORBIDDEN)
        assertSame(denied, access.load(access.capture()) { denied })
    }

    @Test fun interruptedEntitySelectionLeavesLookupBlockedUntilReselection() {
        var session = signedIn()
        val access = CustomerLookupAccess { session }
        val originalRequest = access.capture()
        try {
            access.withSessionChange {
                session = session.copy(selectedEntity = null)
                throw IOException("Selection response was lost")
            }
        } catch (_: IOException) {
            // The app persists this unselected state before sending the request.
        }
        assertFalse(access.isCurrent(originalRequest))
        assertEquals(CustomerLookupResult.Failed(CustomerLookupFailure.ENTITY_REQUIRED),
            access.load(access.capture()) { error("Selection outcome is unknown") })
        access.withSessionChange { session = session.withSelectedEntity(entityB) }
        assertSame(loaded, access.load(access.capture()) { loaded })
    }

    @Test fun httpOutcomesHaveSpecificFailureStates() {
        assertNull(customerLookupFailureForHttpStatus(200))
        assertEquals(CustomerLookupFailure.SIGN_IN_REQUIRED, customerLookupFailureForHttpStatus(401))
        assertEquals(CustomerLookupFailure.FORBIDDEN, customerLookupFailureForHttpStatus(403))
        assertEquals(CustomerLookupFailure.ENTITY_REQUIRED, customerLookupFailureForHttpStatus(409))
        assertEquals(CustomerLookupFailure.UNAVAILABLE, customerLookupFailureForHttpStatus(404))
        assertEquals(CustomerLookupFailure.INVALID_RESPONSE, customerLookupFailureForHttpStatus(204))
        assertEquals(CustomerLookupFailure.SERVER_ERROR, customerLookupFailureForHttpStatus(429))
        assertEquals(CustomerLookupFailure.SERVER_ERROR, customerLookupFailureForHttpStatus(500))
    }

    @Test fun entitySelectionWaitsUntilTheLookupRequestFinishes() {
        val session = signedIn()
        val access = CustomerLookupAccess { session }
        val enteredTransport = CountDownLatch(1)
        val releaseTransport = CountDownLatch(1)
        val attemptingSelection = CountDownLatch(1)
        val enteredSelection = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val lookup = pool.submit<CustomerLookupResult> {
                access.load(access.capture()) {
                    enteredTransport.countDown()
                    check(releaseTransport.await(5, TimeUnit.SECONDS))
                    loaded
                }
            }
            assertTrue(enteredTransport.await(5, TimeUnit.SECONDS))
            val selection = pool.submit {
                attemptingSelection.countDown()
                access.withSessionChange { enteredSelection.countDown() }
            }
            assertTrue(attemptingSelection.await(5, TimeUnit.SECONDS))
            assertFalse(enteredSelection.await(100, TimeUnit.MILLISECONDS))
            releaseTransport.countDown()
            assertSame(loaded, lookup.get(5, TimeUnit.SECONDS))
            selection.get(5, TimeUnit.SECONDS)
            assertEquals(0L, enteredSelection.count)
        } finally {
            releaseTransport.countDown()
            pool.shutdownNow()
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun invalidCustomerIdIsNotDisplayed() { Customer(0, "C001", "Name") }

    @Test fun integerIdsAndUnicodeNamesArePreserved() {
        val expected = Customer(7, "C007", "ग्राहक & Sons")
        assertEquals(expected, Customer.fromFields(7, "C007", "ग्राहक & Sons"))
        assertEquals(expected, Customer.fromFields(7L, "C007", "ग्राहक & Sons"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun numericStringIdsAreNotCoerced() { Customer.fromFields("7", "C007", "Name") }

    @Test(expected = IllegalArgumentException::class)
    fun fractionalIdsAreNotTruncated() { Customer.fromFields(7.5, "C007", "Name") }

    @Test(expected = IllegalArgumentException::class)
    fun overflowingIdsAreNotTruncated() { Customer.fromFields(Long.MAX_VALUE, "C007", "Name") }

    @Test(expected = IllegalArgumentException::class)
    fun nullNamesAreNotCoercedToText() { Customer.fromFields(7, "C007", null) }

    @Test(expected = IllegalArgumentException::class)
    fun blankCustomerNameIsNotDisplayed() { Customer(1, "C001", " ") }

    @Test(expected = IllegalArgumentException::class)
    fun blankCustomerCodeIsNotDisplayed() { Customer(1, " ", "Name") }

    @Test(expected = IllegalArgumentException::class)
    fun duplicateCustomerIdsRejectTheWholeResponse() {
        CustomerLookupResult.Loaded(listOf(Customer(1, "A", "One"), Customer(1, "B", "Two")))
    }
}
