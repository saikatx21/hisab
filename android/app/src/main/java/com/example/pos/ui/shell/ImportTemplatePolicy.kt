package com.example.pos.ui.shell

import android.content.Context
import android.net.Uri

/** Canonical CSV headings for the upload flows shown in the Android app. */
internal object ImportTemplatePolicy {
    fun parties(): String = csv(
        "Name*", "Dr/Cr", "Contact No.", "Email ID", "Address",
        "Opening Balance", "Opening Date (dd/MM/yyyy)", "Shipping Address",
    )

    fun stockReconciliation(): String = csv(
        "Product ID", "Item Code", "Item Name", "HSN", "Sale Price", "Purchase Price",
        "Discount Type", "Sale Discount", "Opening Stock Quantity", "Minimum Stock Quantity",
        "Item Location", "Tax Rate", "Tax Inclusive",
    )

    fun items(): String = csv(
        "Product ID", "Item Code", "Item Name", "HSN", "Sale Price", "Purchase Price",
        "Discount Type", "Sale Discount", "Opening Stock Quantity", "Minimum Stock Quantity",
        "Item Location", "Tax Rate", "Tax Inclusive",
    )

    fun stockAddition(): String = csv("product_id", "qty", "cost_paise")

    fun write(context: Context, uri: Uri, content: String) {
        val stream = context.contentResolver.openOutputStream(uri)
            ?: error("Could not open the selected destination")
        stream.bufferedWriter(Charsets.UTF_8).use { it.write(content) }
    }

    private fun csv(vararg headers: String): String = headers.joinToString(",") + "\r\n"
}
