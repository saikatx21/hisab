package com.example.pos

import com.example.pos.ui.shell.CatalogBrowsePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogBrowsePolicyTest {
    @Test
    fun groupsAreSortedAndCaseInsensitiveWithoutDroppingCounts() {
        assertEquals(
            listOf(CatalogBrowsePolicy.Group("PCS", 2), CatalogBrowsePolicy.Group("UlM", 1)),
            CatalogBrowsePolicy.groups(listOf("pcs", "UlM", "PCS", " ")),
        )
    }

    @Test
    fun selectionMatchesCaseInsensitively() {
        assertTrue(CatalogBrowsePolicy.contains("Fruits", "fruits"))
        assertFalse(CatalogBrowsePolicy.contains("Fruits", "Vegetables"))
    }
}
