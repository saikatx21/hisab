package com.example.pos

import com.example.pos.ui.shell.ShellDestination
import com.example.pos.ui.shell.greetingFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShellDestinationTest {
    @Test
    fun unknown_or_missing_saved_destination_falls_back_to_home() {
        assertEquals(ShellDestination.HOME, ShellDestination.parse(null))
        assertEquals(ShellDestination.HOME, ShellDestination.parse("REPORTS_V9"))
        assertEquals(ShellDestination.HOME, ShellDestination.parse("BOOKS"))
        assertEquals(ShellDestination.STOCK, ShellDestination.parse("STOCK"))
    }

    @Test
    fun each_root_tab_can_be_restored_by_its_saved_destination() {
        listOf(
            ShellDestination.HOME,
            ShellDestination.DASHBOARD,
            ShellDestination.STOCK,
            ShellDestination.MORE,
        ).forEach { destination ->
            assertEquals(destination, ShellDestination.parse(destination.name))
        }
    }

    @Test
    fun sell_opens_the_till_and_is_never_restored_as_a_tab() {
        assertTrue(ShellDestination.SELL.opensTill)
        assertFalse(ShellDestination.HOME.opensTill)
        // Restoring "SELL" as a tab would leave an empty content pane.
        assertEquals(ShellDestination.HOME, ShellDestination.parse("SELL"))
    }

    @Test
    fun greeting_follows_local_hour_boundaries() {
        assertEquals("Good morning", greetingFor(0))
        assertEquals("Good morning", greetingFor(11))
        assertEquals("Good afternoon", greetingFor(12))
        assertEquals("Good afternoon", greetingFor(16))
        assertEquals("Good Evening", greetingFor(17))
        assertEquals("Good Evening", greetingFor(23))
    }
}
