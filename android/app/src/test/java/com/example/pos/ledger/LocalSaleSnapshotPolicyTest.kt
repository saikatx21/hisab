package com.example.pos.ledger

import com.example.pos.data.ProductEntity
import com.example.pos.ui.CartLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalSaleSnapshotPolicyTest {
    private fun line(id: String = "item-1", name: String = "Tea \"Premium\"\nPack") = CartLine(
        product = ProductEntity(
            id = id, name = name, pricePaise = 11_800, stockMilli = 10_000,
            kind = "good", taxCode = "0902", gstRateBps = 1_800, unit = "PCS",
        ),
        qty = 1,
        displayCount = "1",
        countLabel = "Pack",
        lineDiscountPaise = 100,
    )

    @Test fun sourceSnapshotKeepsOriginalInputsAndEscapesUntrustedStrings() {
        val encoded = LocalSaleSnapshotPolicy.sourceJson(
            lines = listOf(line()), invoiceDiscountPaise = 200, defaultPriceMode = "inclusive",
            registration = "regular", sellerStateCode = "19", partyId = 7,
            partyName = "A & \"Sons\"", placeOfSupply = "19", paymentMode = "split",
            settlements = listOf("cash" to 5_000L, "credit" to 6_400L), totalPaise = 11_400L,
            roundOffEnabled = true,
            documentDetailsJson = "{\"additional_details\":\"Fragile\"}",
            recipientGstin = "27ABCDE1234F1Z5", recipientKnown = true,
        )

        assertTrue(encoded.contains("\"name\":\"Tea \\\"Premium\\\"\\nPack\""))
        assertTrue(encoded.contains("\"discount_paise\":100"))
        assertTrue(encoded.contains("\"free_qty\":0"))
        assertTrue(encoded.contains("\"invoice_discount_paise\":200"))
        assertTrue(encoded.contains("\"gst_rate_bps\":1800,\"price_mode\":\"inclusive\""))
        assertTrue(encoded.contains("\"registration\":\"regular\",\"seller_state_code\":\"19\""))
        assertTrue(encoded.contains("\"round_off_enabled\":true"))
        assertTrue(encoded.contains("\"party_id\":7"))
        assertTrue(encoded.contains("\"recipient_known\":true,\"recipient_gstin\":\"27ABCDE1234F1Z5\""))
        assertTrue(encoded.contains("\"payment_mode\":\"credit\",\"amount_paise\":6400"))
        assertTrue(encoded.endsWith("\"document_details\":{\"additional_details\":\"Fragile\"}}"))
    }

    @Test fun sourceSnapshotPreservesPromotionalFreeQuantity() {
        val encoded = LocalSaleSnapshotPolicy.sourceJson(
            lines = listOf(line().copy(freeQty = 1)), invoiceDiscountPaise = 0, defaultPriceMode = "inclusive",
            registration = "regular", sellerStateCode = "19", partyId = null,
            partyName = null, placeOfSupply = null, paymentMode = "cash",
            settlements = null, totalPaise = 11_800L, roundOffEnabled = false,
            documentDetailsJson = "{}",
            recipientKnown = true,
        )

        assertTrue(encoded.contains("\"qty\":1,\"free_qty\":1,\"price\":11800"))
        assertTrue(encoded.contains("\"recipient_known\":true,\"recipient_gstin\":null"))
    }

    @Test fun sourceSnapshotRejectsMalformedRegisteredRecipientGstin() {
        assertThrows(IllegalArgumentException::class.java) {
            LocalSaleSnapshotPolicy.sourceJson(
                lines = listOf(line()), invoiceDiscountPaise = 0, defaultPriceMode = "inclusive",
                registration = "regular", sellerStateCode = "19", partyId = 7,
                partyName = "Buyer", placeOfSupply = "19", paymentMode = "cash",
                settlements = null, totalPaise = 11_800L, roundOffEnabled = false,
                documentDetailsJson = "{}", recipientGstin = "27ABC123456F1Z5", recipientKnown = true,
            )
        }
    }

    @Test fun calculationSnapshotPreservesPerLineTaxAndRejectsSourceOrderMismatch() {
        val source = listOf(line())
        val calculation = LocalSaleCalculationPolicy.calculate(
            lines = source, sellerStateCode = "19", placeOfSupply = "27",
            defaultPriceMode = "inclusive", registration = "regular",
            invoiceDiscountPaise = 200, roundOffEnabled = true,
        )

        val encoded = LocalSaleSnapshotPolicy.calculationJson(source, calculation, "regular", "27")
        assertTrue(encoded.contains("\"igst_paise\":1746"))
        assertTrue(encoded.contains("\"quantity_milli\":1000"))
        assertTrue(encoded.contains("\"product_id\":\"item-1\""))
        assertEquals("{\"registration\":\"regular\",\"place_of_supply\":\"27\",\"total_paise\":11400,\"goods_taxable_paise\":9700,\"service_taxable_paise\":0,\"cgst_paise\":0,\"sgst_paise\":0,\"igst_paise\":1746,\"round_off_paise\":-46,\"lines\":[{\"product_id\":\"item-1\",\"kind\":\"good\",\"quantity_milli\":1000,\"taxable_paise\":9700,\"cgst_paise\":0,\"sgst_paise\":0,\"igst_paise\":1746}]}", encoded)

        assertThrows(IllegalArgumentException::class.java) {
            LocalSaleSnapshotPolicy.calculationJson(listOf(line("other")), calculation, "regular", "27")
        }
    }
}
