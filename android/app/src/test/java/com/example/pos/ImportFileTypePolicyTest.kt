package com.example.pos

import com.example.pos.ui.shell.ImportFileTypePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ImportFileTypePolicyTest {
    @Test
    fun `uses filename extension when the document provider supplies one`() {
        assertEquals("text/csv", ImportFileTypePolicy.contentType("items.csv", "application/octet-stream"))
        assertEquals(
            "application/vnd.ms-excel",
            ImportFileTypePolicy.contentType("parties.xls", "application/octet-stream"),
        )
    }

    @Test
    fun `falls back to provider MIME type when filename has no extension`() {
        assertEquals("text/csv", ImportFileTypePolicy.contentType("Items", "text/csv"))
        assertEquals(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            ImportFileTypePolicy.contentType("Parties", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
        )
    }

    @Test
    fun `rejects unknown filenames and generic MIME types`() {
        assertNull(ImportFileTypePolicy.contentType("Items", "application/octet-stream"))
    }
}
