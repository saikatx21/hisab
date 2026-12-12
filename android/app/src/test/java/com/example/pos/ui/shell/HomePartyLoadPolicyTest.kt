package com.example.pos.ui.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomePartyLoadPolicyTest {
    @Test
    fun failedRefreshKeepsCachedRowsAndReportsFailure() {
        val previous = listOf("cached party")

        val result = HomePartyLoadPolicy.resolve<String>(null, previous)

        assertEquals(previous, result.parties)
        assertTrue(result.failed)
    }

    @Test
    fun successfulEmptyResponseClearsCachedRowsWithoutFailure() {
        val result = HomePartyLoadPolicy.resolve(emptyList<String>(), listOf("old party"))

        assertTrue(result.parties.isEmpty())
        assertFalse(result.failed)
    }

    @Test
    fun successfulResponseReplacesCachedRows() {
        val result = HomePartyLoadPolicy.resolve(listOf("current party"), listOf("old party"))

        assertEquals(listOf("current party"), result.parties)
        assertFalse(result.failed)
    }
}
