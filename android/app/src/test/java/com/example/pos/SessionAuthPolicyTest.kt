package com.example.pos

import com.example.pos.auth.SessionAuthPolicy
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionAuthPolicyTest {

    @Test fun buildsCredentialsBody() {
        val body = JSONObject(SessionAuthPolicy.credentialsBody("owner", "s3cret-pass"))
        assertEquals("owner", body.getString("username"))
        assertEquals("s3cret-pass", body.getString("password"))
    }

    @Test fun validateAcceptsGoodCredentials() {
        assertNull(SessionAuthPolicy.validate("owner", "longenough"))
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
}
