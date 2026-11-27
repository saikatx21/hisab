package com.example.pos.ui.shell

import android.content.Context
import android.net.Uri

/** Canonical CSV headings for the upload flows shown in the Android app. */
internal object ImportTemplatePolicy {
    fun parties(): String = csv(
        "Name*", "Party Type", "Contact No.", "Email ID", "Address",
        "Opening Balance", "Opening Date (dd/MM/yyyy)", "Shipping Address",
    )

    fun stockReconciliation(): String = csv(
        "Item Code", "Item Name", "Actual Quantity", "Purchase Price", "Count Date",
    )

    fun stockAddition(): String = csv("product_id", "qty", "cost_paise")

    fun write(context: Context, uri: Uri, content: String) {
        val stream = context.contentResolver.openOutputStream(uri)
            ?: error("Could not open the selected destination")
        stream.bufferedWriter(Charsets.UTF_8).use { it.write(content) }
    }

    private fun csv(vararg headers: String): String = headers.joinToString(",") + "\r\n"
}
