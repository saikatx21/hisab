package com.example.pos.ledger

import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalSaleBillRendererTest {
    private val settings = LocalSaleBillSettings(
        legalName = "Navi Stores",
        address = "Kolkata",
        phone = "9000000000",
        gstin = "19ABCDE1234F1Z5",
        registration = "regular",
        format = "a4",
    )

    private fun document(registration: String = "regular") = LocalSaleBillDocument(
        invoiceNumber = "A/26-27/0001",
        soldAt = "2026-12-15 16:30",
        partyName = "A <B> & Sons",
        placeOfSupply = "19",
            invoiceDiscountPaise = 200,
        totalPaise = 11_800,
        taxablePaise = 10_000,
        cgstPaise = 900,
        sgstPaise = 900,
        igstPaise = 0,
        roundOffPaise = 0,
        paymentMode = "cash",
        lines = listOf(
            LocalSaleBillLine(
                name = "Tea <Premium>", taxCode = "0902", quantity = "1", unit = "PCS",
                pricePaise = 11_800, discountPaise = 0, taxablePaise = 10_000,
                gstRateBps = 1_800, cgstPaise = 900, sgstPaise = 900, igstPaise = 0,
            ),
        ),
        registration = registration,
    )

    @Test fun regularInvoiceShowsSellerIdentityLineTaxesAndEscapesNames() {
        val html = LocalSaleBillRenderer.render(document(), settings)

        assertTrue(html.contains("TAX INVOICE"))
        assertTrue(html.contains("GSTIN: 19ABCDE1234F1Z5"))
        assertTrue(html.contains("CGST"))
        assertTrue(html.contains("SGST"))
        assertTrue(html.contains("18%"))
        assertTrue(html.contains("Tea &lt;Premium&gt;"))
        assertTrue(html.contains("A &lt;B&gt; &amp; Sons"))
        assertFalse(html.contains("Tea <Premium>"))
        assertTrue(html.contains("Amount in words:"))
        assertTrue(html.contains("Invoice discount applied: 2.00"))
    }

    @Test fun promotionalInvoiceShowsFreeUnitsWithoutChangingTheLineAmount() {
        val promotional = document().copy(
            lines = listOf(document().lines.single().copy(freeQuantity = 1)),
        )

        val html = LocalSaleBillRenderer.render(promotional, settings)

        assertTrue(html.contains("1 + 1 free PCS"))
        assertTrue(html.contains("100.00"))
    }

    @Test fun compositionBillSuppressesAllTaxAndPrintsRequiredDeclaration() {
        val noTaxSettings = settings.copy(registration = "composition", gstin = null)
        val noTaxDocument = document("composition").copy(
            totalPaise = 10_000,
            taxablePaise = 10_000,
            cgstPaise = 0,
            sgstPaise = 0,
            lines = listOf(
                document().lines.single().copy(
                    taxablePaise = 10_000, cgstPaise = 0, sgstPaise = 0,
                ),
            ),
        )
        val html = LocalSaleBillRenderer.render(noTaxDocument, noTaxSettings)

        assertTrue(html.contains("BILL OF SUPPLY"))
        assertTrue(html.contains("not eligible to collect tax"))
        assertFalse(html.contains("CGST"))
        assertFalse(html.contains("SGST"))
    }

    @Test fun rejectsUnbalancedOrTaxIdentityIncompleteLocalTaxInvoice() {
        assertThrows(IllegalArgumentException::class.java) {
            LocalSaleBillRenderer.render(document().copy(totalPaise = 11_799), settings)
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalSaleBillRenderer.render(document(), settings.copy(gstin = null))
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalSaleBillRenderer.render(document(), settings.copy(address = " "))
        }
    }

    @Test fun rejectsAmountsOutsideJavascriptSafeIntegerRange() {
        val unsafeTax = document().copy(
            cgstPaise = 9_007_199_254_740_992L,
            sgstPaise = 0,
            totalPaise = 9_007_199_254_750_992L,
            lines = listOf(document().lines.single().copy(cgstPaise = 9_007_199_254_740_992L, sgstPaise = 0)),
        )
        assertThrows(IllegalArgumentException::class.java) {
            LocalSaleBillRenderer.render(unsafeTax, settings)
        }
    }
}
