package com.example.pos

import com.example.pos.ui.displayName
import org.junit.Assert.assertEquals
import org.junit.Test

class DisplayTextTest {
    @Test
    fun lowercase_name_words_are_presented_in_title_case() {
        assertEquals("Saikat Das", displayName("Saikat das"))
    }

    @Test
    fun extra_whitespace_is_removed_for_display_only() {
        assertEquals("Saikat Das", displayName("  saikat   das  "))
    }

    @Test
    fun existing_branding_case_is_preserved() {
        assertEquals("eBay GST", displayName("eBay GST"))
    }

    @Test
    fun all_caps_words_are_title_cased_except_known_acronyms() {
        assertEquals("Sale : Paid GSTIN", displayName("SALE : PAID GSTIN"))
    }

    @Test
    fun names_and_words_with_digits_are_normalized_safely() {
        assertEquals("Saikat Das CSF-64", displayName("SAIKAT DAS CSF-64"))
    }
}
