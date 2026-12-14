package com.example.pos.ui.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TransactionSettingsCatalogTest {
    @Test
    fun referenceSettingsAreGroupedIntoSixCategories() {
        assertEquals(6, TransactionSettingsCatalog.Category.entries.size)
        assertEquals(39, TransactionSettingsCatalog.options.size)
        assertTrue(TransactionSettingsCatalog.Category.entries.all { category ->
            TransactionSettingsCatalog.byCategory(category).isNotEmpty()
        })
    }

    @Test
    fun onlySettingsWithExistingWorkingBehaviorAreMarkedAvailable() {
        val active = TransactionSettingsCatalog.options
            .filter { it.behavior != TransactionSettingsCatalog.Behavior.UNAVAILABLE }
            .map { it.title }

        assertEquals(
            listOf(
                "Invoice/Bill Number",
                "Cash Sale by default",
                "Billing name of Parties",
                "PO Details (of customer)",
                "Add Time On Transactions",
                "Print Time on Invoices",
                "Allow Inclusive/Exclusive tax on Rate (Price/unit)",
                "Display Purchase Price",
                "Show Last 5 Sale Price of Items",
                "Count",
                "Barcode scanning for items",
                "Transaction wise Discount",
                "Round Off Transaction amount",
                "Terms & Conditions",
                "Set Terms & Conditions",
                "Enable Invoice Preview",
                "Share Transaction as",
                "Due Dates and Payment terms",
                "Discount during Payment",
                "Link Payments to Invoices",
                "Additional Fields",
                "Transportation Details",
                "Show Profit while making Sale Invoice",
                "State of Supply",
                "E-Way Bill No.",
                "Sale invoices",
                "Credit Note",
                "Sale Order",
                "Purchase Order",
                "Estimate",
                "Proforma Invoice",
                "Delivery Challan",
                "Payment-In",
                "Sale FA",
            ),
            active,
        )
    }

    @Test
    fun pendingFinancialOptionsExplainTheirAccountingConstraint() {
        assertTrue(TransactionSettingsCatalog.unavailableReason("Free Item quantity").contains("different GST and stock treatment"))
        assertTrue(TransactionSettingsCatalog.unavailableReason("Reverse Charge").contains("notified supply categories"))
        assertTrue(TransactionSettingsCatalog.unavailableReason("Additional Charges").contains("ledger account"))
    }

    @Test
    fun transactionWideTaxIsNotOfferedAndVoucherPasscodeUsesRolePolicy() {
        assertTrue(TransactionSettingsCatalog.options.none { it.title == "Transaction wise Tax" })
        val passcode = TransactionSettingsCatalog.options.single { it.title == "Passcode for edit/delete" }
        assertEquals("Role-based", passcode.statusLabel)
        assertTrue(passcode.statusDescription.orEmpty().contains("Posted vouchers stay immutable"))
    }
}
