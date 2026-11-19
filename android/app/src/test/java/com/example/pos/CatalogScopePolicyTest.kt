package com.example.pos

import com.example.pos.data.CatalogScopePolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogScopePolicyTest {
    @Test fun sameCompanyKeepsCache() {
        assertFalse(CatalogScopePolicy.shouldClear("company-a", "company-a"))
    }

    @Test fun changedCompanyClearsCache() {
        assertTrue(CatalogScopePolicy.shouldClear("company-a", "company-b"))
    }

    @Test fun signedOutScopeClearsCache() {
        assertTrue(CatalogScopePolicy.shouldClear("company-a", null))
    }
}
