package com.example.pos

import com.example.pos.ui.shell.CatalogSharePolicy
import org.junit.Assert.assertEquals
import org.junit.Test

class CatalogSharePolicyTest {
    @Test
    fun sharePrefersTheItemCodeAndFallsBackToHisabId() {
        assertEquals("SKU-21", CatalogSharePolicy.identifier(" SKU-21 ", "hisab-1"))
        assertEquals("hisab-1", CatalogSharePolicy.identifier("  ", "hisab-1"))
        assertEquals("hisab-1", CatalogSharePolicy.identifier(null, "hisab-1"))
    }
}
