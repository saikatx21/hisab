package com.example.pos

import com.example.pos.auth.SessionAuthPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionAuthPolicyTest {

    @Test fun unauthorizedSessionRetryUsesNewerCurrentTokenWithoutRefreshingAgain() {
        assertEquals(
            SessionAuthPolicy.UnauthorizedRetryAction.RETRY_WITH_CURRENT_TOKEN,
            SessionAuthPolicy.unauthorizedRetryAction("old-session", "new-session", responseCount = 1),
        )
    }

    @Test fun unauthorizedCurrentSessionRequestsOneRefreshBeforeRetry() {
        assertEquals(
            SessionAuthPolicy.UnauthorizedRetryAction.REFRESH_SESSION,
            SessionAuthPolicy.unauthorizedRetryAction("session", "session", responseCount = 1),
        )
    }

    @Test fun unauthorizedRetryStopsAfterOneRetryOrWithoutASession() {
        assertEquals(
            SessionAuthPolicy.UnauthorizedRetryAction.STOP,
            SessionAuthPolicy.unauthorizedRetryAction("session", "session", responseCount = 2),
        )
        assertEquals(
            SessionAuthPolicy.UnauthorizedRetryAction.STOP,
            SessionAuthPolicy.unauthorizedRetryAction("legacy", null, responseCount = 1),
        )
    }

    @Test fun posDraftScopeSurvivesRestoreButChangesWithUserOrCompany() {
        val firstLogin = SessionAuthPolicy.Session(
            token = "token-a", userId = 7, username = "owner", role = "owner",
            displayName = "Owner", companyId = "company-a", lookupId = "login-a",
        )
        val restoredLogin = firstLogin.copy(token = "token-b", lookupId = "login-b")
        val anotherUser = firstLogin.copy(userId = 8)
        val anotherCompany = firstLogin.copy(companyId = "company-b")

        assertEquals(
            SessionAuthPolicy.posDraftScopeId(firstLogin),
            SessionAuthPolicy.posDraftScopeId(restoredLogin),
        )
        assertTrue(SessionAuthPolicy.posDraftScopeId(firstLogin) != SessionAuthPolicy.posDraftScopeId(anotherUser))
        assertTrue(SessionAuthPolicy.posDraftScopeId(firstLogin) != SessionAuthPolicy.posDraftScopeId(anotherCompany))
        assertNull(SessionAuthPolicy.posDraftScopeId(null))
    }

    @Test fun buildsCredentialsBody() {
        val body = SessionAuthPolicy.credentialsBody("owner", "s3cret-pass")
        assertTrue(body.contains("\"username\":\"owner\""))
        assertTrue(body.contains("\"password\":\"s3cret-pass\""))
    }

    @Test fun credentialsBodyEscapesQuotes() {
        val body = SessionAuthPolicy.credentialsBody("ow\"ner", "p\\ass")
        assertTrue(body.contains("ow\\\"ner"))
        assertTrue(body.contains("p\\\\ass"))
    }

    @Test fun authenticatorSetupPreservesPasswordWhitespaceAndEscapesJson() {
        assertEquals(
            "{\"password\":\" p\\\"ass\\\\word \"}",
            SessionAuthPolicy.totpStartBody(" p\"ass\\word "),
        )
    }

    @Test fun buildsCompanyScopedLoginBody() {
        val body = SessionAuthPolicy.loginBody("Acme-Shop", "owner", "longpass")
        assertTrue(body.contains("\"company_code\":\"acme-shop\""))
        assertTrue(body.contains("\"username\":\"owner\""))
    }

    @Test fun activeSessionTokenTakesPrecedenceOverLegacyTillToken() {
        assertEquals("company-session", SessionAuthPolicy.preferredBearerToken("company-session", "legacy-till"))
        assertEquals("legacy-till", SessionAuthPolicy.preferredBearerToken(null, "legacy-till"))
        assertEquals("legacy-till", SessionAuthPolicy.preferredBearerToken("  ", "legacy-till"))
    }

    @Test fun validatesCompanyCodeAndLegalName() {
        assertNull(SessionAuthPolicy.validateCompanyCode("acme-shop"))
        assertTrue(SessionAuthPolicy.validateCompanyCode("bad code") != null)
        assertNull(SessionAuthPolicy.validateCompanyName("Acme Retail"))
        assertTrue(SessionAuthPolicy.validateCompanyName("   ") != null)
    }

    @Test fun validateAcceptsGoodCredentials() {
        assertNull(SessionAuthPolicy.validate("owner", "longenough"))
        assertNull(SessionAuthPolicy.validate("Owner", "longenough"))          // uppercase allowed
        assertNull(SessionAuthPolicy.validate("SAIKAT_Das-1", "longenough"))   // mixed case allowed
    }

    @Test fun validateRejectsBadCredentials() {
        assertTrue(SessionAuthPolicy.validate("ab", "longenough") != null)       // short username
        assertTrue(SessionAuthPolicy.validate("owner", "short") != null)         // short password
        assertTrue(SessionAuthPolicy.validate("bad name", "longenough") != null) // space in username
    }

    @Test fun parsesALoginResponse() {
        val json = """{"token":"abc123","user":{"id":1,"username":"owner","role":"owner","display_name":"Boss"}}"""
        val s = SessionAuthPolicy.parseLogin(json)!!
        assertEquals("abc123", s.token)
        assertEquals(1, s.userId)
        assertEquals("owner", s.username)
        assertEquals("owner", s.role)
        assertEquals("Boss", s.displayName)
    }

    @Test fun parsesRotatingRefreshCredentialAndBuildsRefreshRequest() {
        val access = "b".repeat(64)
        val refresh = "a".repeat(64)
        val json = """{"token":"${access}","refresh_token":"${refresh}","user":{"id":1,"username":"owner","role":"owner","company_id":"shop-a"}}"""
        val session = SessionAuthPolicy.parseLogin(json)!!
        assertEquals(refresh, session.refreshToken)
        assertEquals(
            """{"refresh_token":"${refresh}"}""",
            SessionAuthPolicy.refreshTokenBody(refresh),
        )
    }

    @Test fun rejectsMalformedRefreshCredentialAndAcceptsOlderLoginPayloads() {
        val oldPayload = """{"token":"test-token","user":{"id":1,"username":"owner","role":"owner"}}"""
        assertNull(SessionAuthPolicy.parseLogin(
            oldPayload.replace("\"user\"", "\"refresh_token\":\"not-a-token\",\"user\""),
        ))
        assertNull(SessionAuthPolicy.parseLogin(oldPayload)?.refreshToken)
    }

    @Test fun returnsNullForAMissingTokenOrUser() {
        assertNull(SessionAuthPolicy.parseLogin("""{"user":{"id":1}}"""))
        assertNull(SessionAuthPolicy.parseLogin("""{"token":"x"}"""))
        assertNull(SessionAuthPolicy.parseLogin("not json"))
    }

    @Test fun isAdminOnlyForOwnerOrAdmin() {
        assertTrue(SessionAuthPolicy.isAdmin("owner"))
        assertTrue(SessionAuthPolicy.isAdmin("admin"))
        assertFalse(SessionAuthPolicy.isAdmin("sales"))
        assertFalse(SessionAuthPolicy.isAdmin("accountant"))
    }

    @Test fun inventoryRoleCanUseItemAndStockWriteActionsButSalesCannot() {
        assertTrue(SessionAuthPolicy.canWriteInventory("owner"))
        assertTrue(SessionAuthPolicy.canWriteInventory("admin"))
        assertTrue(SessionAuthPolicy.canWriteInventory("inventory"))
        assertFalse(SessionAuthPolicy.canWriteInventory("sales"))
        assertFalse(SessionAuthPolicy.canWriteInventory("accountant"))
    }

    @Test fun customerLookupAllowsSalesWithoutGrantingAdmin() {
        for (role in listOf("sales", "owner", "admin")) {
            assertTrue(SessionAuthPolicy.canReadCustomers(role))
        }
        assertFalse(SessionAuthPolicy.isAdmin("sales"))
    }

    @Test fun customerLookupDeniesOtherAndUnknownRoles() {
        for (role in listOf("accountant", "inventory", "auditor", "", "OWNER", "unknown")) {
            assertFalse(SessionAuthPolicy.canReadCustomers(role))
        }
    }

    @Test fun aNewLoginNeverReusesThePreviousCustomerSelectionScope() {
        val json = """{"token":"test-token","user":{"id":1,"username":"cashier","role":"sales"}}"""
        val first = SessionAuthPolicy.parseLogin(json)!!
        val second = SessionAuthPolicy.parseLogin(json)!!
        assertTrue(first.lookupId.isNotBlank())
        assertFalse(first.lookupId == first.token)
        assertFalse(first.lookupId == second.lookupId)
    }

    @Test fun parsesTheServerCompanyForTenantScopedOfflineCache() {
        val json = """{"token":"test-token","user":{"id":1,"username":"cashier","role":"sales","company_id":"entity-b"}}"""
        val session = SessionAuthPolicy.parseLogin(json)!!
        assertEquals("entity-b", session.companyId)
    }

    @Test fun oldLoginResponsesUseTheSafeDefaultCompanyScope() {
        val json = """{"token":"test-token","user":{"id":1,"username":"cashier","role":"sales"}}"""
        val session = SessionAuthPolicy.parseLogin(json)!!
        assertEquals("default", session.companyId)
    }

    @Test fun loginChallengeRecognizesOnlySupportedFactors() {
        val email = SessionAuthPolicy.loginChallenge("test-id", "email_otp")!!
        val totp = SessionAuthPolicy.loginChallenge("test-id", "totp")!!
        assertEquals(SessionAuthPolicy.LoginFactor.EMAIL, email.factor)
        assertEquals(SessionAuthPolicy.LoginFactor.TOTP, totp.factor)
        assertNull(SessionAuthPolicy.loginChallenge("", "totp"))
        assertNull(SessionAuthPolicy.loginChallenge("test-id", "unknown"))
    }

    @Test fun verificationCodeKeepsLeadingZeroAndRejectsNonAsciiDigits() {
        assertEquals("001234", SessionAuthPolicy.verificationCode(" 001234 "))
        assertNull(SessionAuthPolicy.verificationCode("00123"))
        assertNull(SessionAuthPolicy.verificationCode("0012345"))
        assertNull(SessionAuthPolicy.verificationCode("१२३४५६"))
    }
}
