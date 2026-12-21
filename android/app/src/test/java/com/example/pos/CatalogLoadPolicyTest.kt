package com.example.pos

import com.example.pos.ui.shell.CatalogLoadAction
import com.example.pos.ui.shell.catalogLoadAction
import org.junit.Assert.assertEquals
import org.junit.Test

class CatalogLoadPolicyTest {
    @Test fun `configured catalogue shows Room before refreshing`() {
        assertEquals(
            CatalogLoadAction.CACHE_THEN_REFRESH,
            catalogLoadAction(apiConfigured = true),
        )
    }

    @Test fun `unconfigured catalogue stays cache only for offline use`() {
        assertEquals(
            CatalogLoadAction.CACHE_ONLY,
            catalogLoadAction(apiConfigured = false),
        )
    }
}
