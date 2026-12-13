package com.example.pos.ui.shell

/** Transaction settings shown in the category layout based on the supplied reference. */
internal object TransactionSettingsCatalog {
    enum class Category(val title: String) {
        HEADER("Transaction Header"),
        ITEMS("Items Table"),
        TOTALS("Taxes, Discount & Total"),
        MORE("More Transaction Features"),
        GST("GST"),
        PREFIXES("Transaction Prefixes"),
    }

    enum class Behavior {
        INVOICE_NUMBERING, PRICE_MODE, ROUND_OFF, PURCHASE_PRICE, BARCODE_SCANNING, PRINT_TIME,
        BILL_FOOTER_ENABLED, BILL_FOOTER_TEXT, CASH_SALE_DEFAULT, INVOICE_PREVIEW, UNAVAILABLE,
        BILLING_NAME, ADD_TIME, LAST_FIVE_PRICES, SHARE_FORMAT,
        CUSTOMER_PO_DETAILS, PAYMENT_TERMS, ADDITIONAL_DETAILS, TRANSPORTATION_DETAILS,
        STATE_OF_SUPPLY, EWAY_BILL_NUMBER,
    }

    data class Option(
        val category: Category,
        val title: String,
        val behavior: Behavior = Behavior.UNAVAILABLE,
        val statusLabel: String? = null,
        val statusDescription: String? = null,
    )

    val options = listOf(
        Option(Category.HEADER, "Invoice/Bill Number", Behavior.INVOICE_NUMBERING),
        Option(Category.HEADER, "Cash Sale by default", Behavior.CASH_SALE_DEFAULT),
        Option(Category.HEADER, "Billing name of Parties", Behavior.BILLING_NAME),
        Option(Category.HEADER, "PO Details (of customer)", Behavior.CUSTOMER_PO_DETAILS),
        Option(Category.HEADER, "Add Time On Transactions", Behavior.ADD_TIME),
        Option(Category.HEADER, "Print Time on Invoices", Behavior.PRINT_TIME),
        Option(Category.ITEMS, "Allow Inclusive/Exclusive tax on Rate (Price/unit)", Behavior.PRICE_MODE),
        Option(Category.ITEMS, "Display Purchase Price", Behavior.PURCHASE_PRICE),
        Option(Category.ITEMS, "Show Last 5 Sale Price of Items", Behavior.LAST_FIVE_PRICES),
        Option(Category.ITEMS, "Free Item quantity"),
        Option(Category.ITEMS, "Count"),
        Option(Category.ITEMS, "Barcode scanning for items", Behavior.BARCODE_SCANNING),
        Option(Category.TOTALS, "Transaction wise Discount"),
        Option(Category.TOTALS, "Round Off Transaction amount", Behavior.ROUND_OFF),
        Option(Category.MORE, "Terms & Conditions", Behavior.BILL_FOOTER_ENABLED),
        Option(Category.MORE, "Set Terms & Conditions", Behavior.BILL_FOOTER_TEXT),
        Option(Category.MORE, "Enable Invoice Preview", Behavior.INVOICE_PREVIEW),
        Option(Category.MORE, "Share Transaction as", Behavior.SHARE_FORMAT),
        Option(Category.MORE, "Due Dates and Payment terms", Behavior.PAYMENT_TERMS),
        Option(
            Category.MORE,
            "Passcode for edit/delete",
            statusLabel = "Role-based",
            statusDescription = "Draft access follows existing user roles. Posted vouchers stay immutable; correct them with a reversal or credit/debit note.",
        ),
        Option(Category.MORE, "Discount during Payment"),
        Option(Category.MORE, "Link Payments to Invoices"),
        Option(Category.MORE, "Additional Fields", Behavior.ADDITIONAL_DETAILS),
        Option(Category.MORE, "Transportation Details", Behavior.TRANSPORTATION_DETAILS),
        Option(Category.MORE, "Additional Charges"),
        Option(Category.MORE, "Show Profit while making Sale Invoice"),
        Option(Category.GST, "Reverse Charge"),
        Option(Category.GST, "State of Supply", Behavior.STATE_OF_SUPPLY),
        Option(Category.GST, "E-Way Bill No.", Behavior.EWAY_BILL_NUMBER),
        Option(Category.PREFIXES, "Firm"),
        Option(Category.PREFIXES, "Sale invoices", Behavior.INVOICE_NUMBERING),
        Option(Category.PREFIXES, "Credit Note"),
        Option(Category.PREFIXES, "Sale Order"),
        Option(Category.PREFIXES, "Purchase Order"),
        Option(Category.PREFIXES, "Estimate"),
        Option(Category.PREFIXES, "Proforma Invoice"),
        Option(Category.PREFIXES, "Delivery Challan"),
        Option(Category.PREFIXES, "Payment-In"),
        Option(Category.PREFIXES, "Sale FA"),
    )

    fun byCategory(category: Category): List<Option> = options.filter { it.category == category }

    fun unavailableReason(title: String): String = when (title) {
        "Free Item quantity" -> "Promotional bundles and free samples have different GST and stock treatment; a generic free-quantity mode could misstate tax."
        "Count" -> "Count is a display-only value on each invoice line, with an editable label such as Pcs/Pack. It does not change stock; entry and printing are not implemented yet."
        "Transaction wise Discount" -> "Only invoice-recorded discounts given before or at supply reduce taxable value here; later discounts need a separate credit-note flow."
        "Passcode for edit/delete" -> "Posted vouchers cannot be edited or deleted; corrections use reversal or credit/debit notes, and access is controlled by user roles."
        "Discount during Payment" -> "A settlement discount must not silently change the original invoice's GST or ledger posting."
        "Link Payments to Invoices" -> "Invoice settlement must use the ledger's recorded allocation rules; a display-only switch would give misleading balances."
        "Additional Charges" -> "Each charge needs a documented supply classification, tax treatment, and ledger account before it can be posted."
        "Show Profit while making Sale Invoice" -> "A reliable preview needs FIFO cost estimates and role-gated profit visibility; the setting is not wired yet."
        "Reverse Charge" -> "RCM applies only to notified supply categories and depends on transaction details; it cannot be enabled as a generic company-wide tax switch."
        else -> "This option is not available until its behavior and ledger-safe implementation are defined."
    }
}
