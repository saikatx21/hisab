package com.example.pos

import com.example.pos.ui.shell.OptionalItemPickerPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OptionalItemPickerPolicyTest {
    @Test
    fun failedLoadOffersRetryAndKeepsUnassignedChoice() {
        val state = OptionalItemPickerPolicy.present(names = null, emptyItemLabel = "Unassigned")

        assertEquals(listOf("Unassigned"), state.options)
        assertTrue(state.retryAvailable)
        assertFalse(state.itemSelectionEnabled)
    }

    @Test
    fun successfulLoadKeepsSavedItemNamesAndHidesRetry() {
        val state = OptionalItemPickerPolicy.present(
            names = listOf("miXeD Product", "Test Item"),
            emptyItemLabel = "Unassigned",
        )

        assertEquals(listOf("Unassigned", "miXeD Product", "Test Item"), state.options)
        assertFalse(state.retryAvailable)
        assertTrue(state.itemSelectionEnabled)
    }

    @Test
    fun successfulEmptyLoadDoesNotShowRetryOrEnablePicker() {
        val state = OptionalItemPickerPolicy.present(names = emptyList(), emptyItemLabel = "Unassigned")

        assertEquals(listOf("Unassigned"), state.options)
        assertFalse(state.retryAvailable)
        assertFalse(state.itemSelectionEnabled)
    }
}
