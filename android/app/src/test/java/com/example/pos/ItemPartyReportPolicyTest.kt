package com.example.pos

import com.example.pos.item.ItemPartyReportPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ItemPartyReportPolicyTest {
    @Test
    fun keepsEveryPartyRowForTheSelectedItemAndDropsOtherItems() {
        val first = mapOf("product_id" to "tea", "party_id" to 1, "party_name" to "Customer")
        val second = mapOf("product_id" to "tea", "party_id" to 2, "party_name" to "Supplier")
        val other = mapOf("product_id" to "coffee", "party_id" to 3, "party_name" to "Another")
        val filtered = ItemPartyReportPolicy.forItem(mapOf("items" to listOf(first, other, second)), "tea")!!
        assertEquals(listOf(first, second), filtered["items"])
        assertEquals(2, filtered["count"])
    }

    @Test
    fun rejectsBlankIdAndMalformedRows() {
        assertNull(ItemPartyReportPolicy.forItem(mapOf("items" to listOf(mapOf("product_id" to "tea"))), " "))
        assertEquals(emptyList<Any>(), ItemPartyReportPolicy.forItem(mapOf("items" to listOf("bad")), "tea")!!["items"])
    }
}
