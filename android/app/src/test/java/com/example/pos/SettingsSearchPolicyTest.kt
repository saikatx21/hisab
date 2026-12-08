package com.example.pos

import com.example.pos.ui.shell.SettingsSearchPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsSearchPolicyTest {
    @Test
    fun matchesTitleAndDescriptionWithoutCaseSensitivity() {
        assertTrue(SettingsSearchPolicy.matches("theme", "General", "Choose a theme"))
        assertTrue(SettingsSearchPolicy.matches("PARTY", "Party", "Party List And Settings"))
        assertFalse(SettingsSearchPolicy.matches("reminders", "Item", "Item Catalogue And Settings"))
        assertTrue(SettingsSearchPolicy.matches("  ", "General", "Choose a theme"))
    }

    @Test
    fun reminderPreferencesAreSearchableByReminderOrSchedule() {
        val title = "Reminder Settings"
        val description = "Company Payment Reminder Schedule"
        assertTrue(SettingsSearchPolicy.matches("reminder", title, description))
        assertTrue(SettingsSearchPolicy.matches("schedule", title, description))
    }
}
