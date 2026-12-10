package com.example.pos

import com.example.pos.ui.displayName
import com.example.pos.ui.serverErrorDisplayName
import com.example.pos.ui.masterRecordName
import org.junit.Assert.assertEquals
import org.junit.Test

class DisplayTextTest {
    @Test
    fun server_error_codes_are_presented_as_readable_title_case() {
        assertEquals("Current Password Is Required", serverErrorDisplayName("current_password is required"))
        assertEquals("Company Code Does Not Match", serverErrorDisplayName("company code does not match"))
    }

    @Test
    fun party_and_item_names_keep_their_saved_spelling() {
        assertEquals("iPhone PART-7", masterRecordName("iPhone PART-7"))
    }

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
    fun limited_liability_partnership_remains_an_acronym() {
        assertEquals("Business LLP", displayName("business llp"))
    }

    @Test
    fun common_indian_bank_acronyms_remain_uppercase() {
        assertEquals("SBI HDFC ICICI IDFC RBI Bank", displayName("sbi hdfc icici idfc rbi bank"))
    }

    @Test
    fun names_and_words_with_digits_are_normalized_safely() {
        assertEquals("Saikat Das CSF-64", displayName("SAIKAT DAS CSF-64"))
    }

    @Test
    fun server_auth_validation_copy_uses_title_case_and_keeps_codes() {
        assertEquals("Username Must Be 3-32 Characters", displayName("username must be 3-32 characters"))
        assertEquals("Invalid OTP 2FA Code", displayName("invalid OTP 2FA code"))
    }
}
