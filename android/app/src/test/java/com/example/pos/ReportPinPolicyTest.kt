package com.example.pos

import com.example.pos.ui.shell.ReportPinPolicy
import org.junit.Assert.assertEquals
import org.junit.Test

class ReportPinPolicyTest {
    @Test
    fun pinnedReportsMoveAheadWithoutReorderingWithinEitherGroup() {
        val reports = listOf("sales", "day-book", "stock", "cash")

        assertEquals(
            listOf("day-book", "cash", "sales", "stock"),
            ReportPinPolicy.pinnedFirst(reports, setOf("day-book", "cash")) { it },
        )
    }

    @Test
    fun unknownPinnedReportDoesNotChangeTheAvailableList() {
        val reports = listOf("sales", "stock")

        assertEquals(reports, ReportPinPolicy.pinnedFirst(reports, setOf("future")) { it })
    }
}
