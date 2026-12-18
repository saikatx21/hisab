package com.example.pos.ledger

import com.example.pos.data.LocalSaleDocumentEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LocalSaleBillSnapshotPolicyTest {
    private val sale = LocalSaleDocumentEntity(
        scope = "company-1",
        clientRef = "sale-1",
        businessDate = "1970-01-01",
        documentNumber = "A/69-70/0001",
        totalPaise = 11_400,
        paymentMode = "split",
        partyId = "7",
        sourceJson = """{"items":[{"id":"tea-1","name":"Tea","tax_code":"0902","unit":"PCS","gst_rate_bps":1800,"qty":1,"price":11800,"discount_paise":100,"display_count":"1","count_label":"Pcs"}],"invoice_discount_paise":200,"party_name":"Corner Shop","payment_mode":"split","payments":[{"payment_mode":"cash","amount_paise":5000},{"payment_mode":"credit","amount_paise":6400}],"document_details":{"customer_po_number":"PO-7","additional_details":"Handle with care","_offline_bill_settings":{"legal_name":"Original Store","address":"Original street","phone":"9000000000","gstin":"19ABCDE1234F1Z5","gst_registration":"regular","print_time_on_invoices":true,"print_party_name_on_invoices":true,"print_place_of_supply_enabled":true,"count_label":"Pcs/Pack","bill_footer":"Thank you","bill_footer_enabled":true}}}""",
        calculationJson = """{"registration":"regular","place_of_supply":"27","total_paise":11400,"cgst_paise":0,"sgst_paise":0,"igst_paise":1746,"round_off_paise":-46,"lines":[{"product_id":"tea-1","taxable_paise":9700,"cgst_paise":0,"sgst_paise":0,"igst_paise":1746}]}""",
        createdAtMillis = 0,
    )
    private val shop = """{"offline_bill_settings":{"legal_name":"Navi Stores","address":"Kolkata","phone":"9000000000","gstin":"19ABCDE1234F1Z5","gst_registration":"regular","bill_format":"58mm","print_time_on_invoices":true,"print_party_name_on_invoices":true,"print_place_of_supply_enabled":true,"count_label":"Pcs/Pack","bill_footer":"Thank you","bill_footer_enabled":true}}"""

    @Test fun restoresIstInvoiceLinesDiscountPaymentAndPrintSettings() {
        val bill = LocalSaleBillSnapshotPolicy.decode(sale, shop, "a4")

        assertEquals("A/69-70/0001", bill.document.invoiceNumber)
        assertEquals("1970-01-01 05:30", bill.document.soldAt)
        assertEquals("Corner Shop", bill.document.partyName)
        assertEquals("Split (cash + credit)", bill.document.paymentMode)
        assertEquals(200L, bill.document.invoiceDiscountPaise)
        assertEquals("PO-7", bill.document.customerPoNumber)
        assertEquals(9700L, bill.document.taxablePaise)
        assertEquals(11_400L, bill.document.totalPaise)
        assertEquals("Original Store", bill.settings.legalName)
        assertEquals("a4", bill.settings.format)
    }

    @Test fun neverInfersMissingRegistrationFromTodaysShop() {
        val noEvidence = sale.copy(sourceJson = sale.sourceJson.replace("gst_registration", "missing"))
        val conflicting = sale.copy(sourceJson = sale.sourceJson.replaceFirst("{", """{"registration":"composition","""))
        for (invalid in listOf(noEvidence, conflicting)) {
            assertThrows(IllegalArgumentException::class.java) {
                LocalSaleBillSnapshotPolicy.decode(invalid, shop, "a4")
            }
        }
    }

    @Test fun rejectsMismatchedLocalLineSnapshotsAndInvoiceTotals() {
        val wrongLine = sale.copy(
            calculationJson = sale.calculationJson.replace("tea-1", "other-item"),
        )
        assertThrows(IllegalArgumentException::class.java) {
            LocalSaleBillSnapshotPolicy.decode(wrongLine, shop, "58mm")
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalSaleBillSnapshotPolicy.decode(sale.copy(totalPaise = 12_000), shop, "58mm")
        }
    }

    @Test fun rejectsInvalidPaymentTotalsDuplicateModesAndFractionalAmounts() {
        val wrongPaymentTotal = sale.copy(
            sourceJson = sale.sourceJson.replace("\"amount_paise\":6400", "\"amount_paise\":6399"),
        )
        val duplicatePaymentMode = sale.copy(
            sourceJson = sale.sourceJson.replace("\"payment_mode\":\"credit\"", "\"payment_mode\":\"cash\""),
        )
        val fractionalPrice = sale.copy(
            sourceJson = sale.sourceJson.replace("\"price\":11800", "\"price\":11800.5"),
        )
        listOf(wrongPaymentTotal, duplicatePaymentMode, fractionalPrice).forEach { invalid ->
            assertThrows(IllegalArgumentException::class.java) {
                LocalSaleBillSnapshotPolicy.decode(invalid, shop, "58mm")
            }
        }
    }
}
