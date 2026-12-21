package com.example.pos

import com.example.pos.data.CatalogScopePolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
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

    @Test fun companySwitchInvalidatesBothActiveCatalogReadinessStates() {
        assertEquals(
            setOf("company-a", "company-b"),
            CatalogScopePolicy.bootstrapScopesToInvalidate("company-a", "company-b"),
        )
        assertEquals(emptySet<String>(), CatalogScopePolicy.bootstrapScopesToInvalidate("company-a", "company-a"))
    }

    @Test fun catalogRefreshCannotReplaceLocalSalesProjection() {
        assertTrue(CatalogScopePolicy.canReplaceCatalogSnapshot(pendingSalesCount = 0, localVoucherCount = 0))
        assertFalse(CatalogScopePolicy.canReplaceCatalogSnapshot(pendingSalesCount = 1, localVoucherCount = 0))
        assertFalse(CatalogScopePolicy.canReplaceCatalogSnapshot(pendingSalesCount = 0, localVoucherCount = 1))
        assertFalse(CatalogScopePolicy.canReplaceCatalogSnapshot(pendingSalesCount = -1, localVoucherCount = 0))
    }
}
