package com.example.pos

import com.example.pos.ui.shell.CatalogLoadAction
import com.example.pos.ui.shell.catalogLoadAction
import org.junit.Assert.assertEquals
import org.junit.Test

class CatalogLoadPolicyTest {
    @Test fun `configured signed-in catalogue refreshes from the server`() {
        assertEquals(
            CatalogLoadAction.REFRESH_ONLINE_ONLY,
            catalogLoadAction(apiConfigured = true, signedIn = true),
        )
    }

    @Test fun `configured signed-out catalogue shows cache then refreshes`() {
        assertEquals(
            CatalogLoadAction.CACHE_THEN_REFRESH,
            catalogLoadAction(apiConfigured = true, signedIn = false),
        )
    }

    @Test fun `unconfigured catalogue stays cache only for offline use`() {
        assertEquals(
            CatalogLoadAction.CACHE_ONLY,
            catalogLoadAction(apiConfigured = false, signedIn = false),
        )
    }
}
