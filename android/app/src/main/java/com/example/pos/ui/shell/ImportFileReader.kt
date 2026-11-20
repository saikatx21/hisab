package com.example.pos.ui.shell

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.ByteArrayOutputStream

internal object ImportFileReader {
    private const val MAX_BYTES = 5 * 1024 * 1024

    data class Upload(val bytes: ByteArray, val contentType: String)

    fun read(context: Context, uri: Uri): Upload {
        val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0).orEmpty() else "" }
            .orEmpty()
        val contentType = when (name.substringAfterLast('.', "").lowercase()) {
            "csv" -> "text/csv"
            "xls" -> "application/vnd.ms-excel"
            "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            else -> throw IllegalArgumentException("Choose a .csv, .xls or .xlsx file")
        }
        val output = ByteArrayOutputStream()
        context.contentResolver.openInputStream(uri)?.use { input ->
            val chunk = ByteArray(8192)
            while (true) {
                val count = input.read(chunk)
                if (count < 0) break
                if (output.size() + count > MAX_BYTES) throw IllegalArgumentException("File must be 5 MB or smaller")
                output.write(chunk, 0, count)
            }
        } ?: throw IllegalArgumentException("Could not open selected file")
        val bytes = output.toByteArray()
        if (bytes.isEmpty()) throw IllegalArgumentException("The selected file is empty")
        return Upload(bytes, contentType)
    }
}
