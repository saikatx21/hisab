package com.example.pos

import com.example.pos.item.ItemCategoryPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ItemCategoryPolicyTest {
    @Test
    fun emptyCategoryUsesExistingGeneralCategory() {
        assertEquals("general", ItemCategoryPolicy.normalize(null))
        assertEquals("general", ItemCategoryPolicy.normalize("  "))
        assertEquals("Beverages", ItemCategoryPolicy.normalize(" Beverages "))
    }

    @Test
    fun categoryMustFitServerMaximumAfterTrimming() {
        assertTrue(ItemCategoryPolicy.isValid("  ${"x".repeat(40)}  "))
        assertFalse(ItemCategoryPolicy.isValid("x".repeat(41)))
    }
}
