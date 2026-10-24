package com.example.pos

import com.example.pos.auth.SessionAuthPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionAuthPolicyTest {
    @Test
    fun credentialsAreEscapedAndPasswordsStayInTheLoginBodyOnly() {
        val body = SessionAuthPolicy.credentialsBody("owner", "a\"b\\c")
        assertEquals("{\"username\":\"owner\",\"password\":\"a\\\"b\\\\c\"}", body)
    }

    @Test
    fun invalidCredentialsAreRejectedBeforeNetworkWork() {
        assertNotNull(SessionAuthPolicy.validate("ab", "long-enough"))
        assertNotNull(SessionAuthPolicy.validate("valid_name", "short"))
        assertNotNull(SessionAuthPolicy.validate("bad name", "long-enough"))
        assertNull(SessionAuthPolicy.validate("valid_name", "long-enough"))
    }

    @Test
    fun loginResponseRequiresAValidSessionAndParsesIdentity() {
        val json = """
            {"token":"${"a".repeat(64)}","user":{"id":7,"username":"owner","role":"owner","display_name":"Owner"}}
        """.trimIndent()
        val session = SessionAuthPolicy.parseLogin(json)
        assertNotNull(session)
        assertEquals("owner", session?.username)
        assertEquals(7, session?.userId)
        assertTrue(SessionAuthPolicy.isAdmin(session?.role.orEmpty()))
        assertFalse(SessionAuthPolicy.isAdmin("sales"))
        assertNull(SessionAuthPolicy.parseLogin("{\"token\":\"not-a-token\"}"))
    }

    @Test
    fun loginResponseRetainsEntityMemberships() {
        val json = """
            {
              "token":"${"b".repeat(64)}",
              "user":{"id":7,"username":"owner","role":"owner","display_name":"Owner"},
              "entities":[
                {"id":11,"company_id":"entity-one","legal_name":"One Trading","role_name":"Owner","role_key":"owner"},
                {"id":12,"company_id":"entity-two","legal_name":"Two Services","role_name":"Sales","role_key":"sales"}
              ]
            }
        """.trimIndent()

        val session = SessionAuthPolicy.parseLogin(json)

        assertNotNull(session)
        assertEquals(2, session?.entities?.size)
        assertEquals(11, session?.entities?.first()?.id)
        assertEquals("entity-one", session?.entities?.first()?.companyId)
        assertEquals("Two Services", session?.entities?.last()?.legalName)
        assertEquals("sales", session?.entities?.last()?.roleKey)
        assertNull(session?.selectedEntityId)
        assertNull(session?.selectedCompanyId)
        assertTrue(session?.lookupId?.isNotBlank() == true)
    }

    @Test
    fun restoredLookupIdentityCanBeReappliedWithoutChangingSessionScope() {
        val session = SessionAuthPolicy.Session("a".repeat(64), 7, "owner", "owner", "Owner")
        val restored = SessionAuthPolicy.withLookupId(session, "restored-session")
        assertEquals("restored-session", restored.lookupId)
        assertEquals(session.token, restored.token)
        assertEquals(session.userId, restored.userId)
    }

    @Test
    fun selectionResponseParsesSelectedEntityContext() {
        val json = """
            {"entity":{"id":12,"company_id":"entity-two","legal_name":"Two Services","role_name":"Sales","role_key":"sales"}}
        """.trimIndent()

        val selected = SessionAuthPolicy.parseSelectionContext(json)

        assertNotNull(selected)
        assertEquals(12, selected?.id)
        assertEquals("entity-two", selected?.companyId)
        assertEquals("Sales", selected?.roleName)
        assertEquals("sales", selected?.roleKey)
    }

    @Test
    fun selectingAnEntityUpdatesOnlyTheSelectedContext() {
        val first = SessionAuthPolicy.EntityMembership(11, "entity-one", "One", "Owner", "owner")
        val second = SessionAuthPolicy.EntityMembership(12, "entity-two", "Two", "Sales", "sales")
        val session = SessionAuthPolicy.Session("a".repeat(64), 7, "owner", "owner", "Owner", listOf(first, second))

        val selected = session.withSelectedEntity(second)

        assertEquals(12, selected.selectedEntityId)
        assertEquals("entity-two", selected.selectedCompanyId)
        assertEquals(2, selected.entities.size)
        assertEquals("One", selected.entities.first().legalName)
    }
}
