package com.example.pos

import com.example.pos.net.ImportRowIssue
import com.example.pos.ui.shell.ImportReportPolicy
import org.junit.Assert.assertEquals
import org.junit.Test

class ImportReportPolicyTest {
    @Test
    fun `formats row failures and caps long reports`() {
        val summary = ImportReportPolicy.summary(
            listOf(
                ImportRowIssue(line = 2, message = "name is required"),
                ImportRowIssue(line = 3, message = "duplicate item code"),
                ImportRowIssue(line = null, message = "unknown row error"),
                ImportRowIssue(line = 7, message = "invalid price"),
            ),
        )

        assertEquals(
            "Row 2: name is required\nRow 3: duplicate item code\nRow: unknown row error\nAnd 1 more row needs attention.",
            summary,
        )
    }

    @Test
    fun `prefers row details for a rejected all-invalid import`() {
        assertEquals(
            "Row 2: name is required",
            ImportReportPolicy.failureText(
                message = "bad request",
                issues = listOf(ImportRowIssue(line = 2, message = "name is required")),
            ),
        )
        assertEquals("could not parse CSV", ImportReportPolicy.failureText("could not parse CSV", emptyList()))
    }

    @Test
    fun `preview can show every issue before import`() {
        val issues = (1..6).map { ImportRowIssue(line = it + 1, message = "issue $it") }
        assertEquals(
            (1..6).joinToString("\n") { "Row ${it + 1}: issue $it" },
            ImportReportPolicy.summary(issues, maxShown = issues.size),
        )
    }
}
