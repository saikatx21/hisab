package com.example.pos

import com.example.pos.search.GlobalSearchPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GlobalSearchPolicyTest {

    @Test fun matchesItemByNameCodeBarcodeTaxCodeOrIdIgnoringCase() {
        assertTrue(GlobalSearchPolicy.matchesItem("Maggi Noodles", "MAG-1", "890123", "1905", "itm_1", "maggi"))
        assertTrue(GlobalSearchPolicy.matchesItem("Maggi Noodles", "MAG-1", "890123", "1905", "itm_1", "mag-1"))
        assertTrue(GlobalSearchPolicy.matchesItem("Maggi Noodles", "MAG-1", "890123", "1905", "itm_1", "890123"))
        assertTrue(GlobalSearchPolicy.matchesItem("Maggi Noodles", "MAG-1", "890123", "1905", "itm_1", "1905"))
        assertTrue(GlobalSearchPolicy.matchesItem("Maggi Noodles", null, null, "1905", "itm_1", "itm_1"))
        assertFalse(GlobalSearchPolicy.matchesItem("Maggi Noodles", "MAG-1", "890123", "1905", "itm_1", "pepsi"))
    }

    @Test fun blankQueryMatchesEveryItem() {
        assertTrue(GlobalSearchPolicy.matchesItem("Anything", null, null, "", "id", ""))
        assertTrue(GlobalSearchPolicy.matchesItem("Anything", null, null, "", "id", "   "))
    }

    @Test fun nullCodeAndBarcodeDoNotMatchArbitraryTerms() {
        assertFalse(GlobalSearchPolicy.matchesItem("Anything", null, null, "", "id", "null"))
    }
}
