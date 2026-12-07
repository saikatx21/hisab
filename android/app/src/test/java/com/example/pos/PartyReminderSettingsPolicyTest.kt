package com.example.pos

import com.example.pos.party.PartyReminderSettingsPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PartyReminderSettingsPolicyTest {
    @Test
    fun disabledScheduleMayRemainUnset() {
        assertTrue(PartyReminderSettingsPolicy.isValid(false, null, null))
    }

    @Test
    fun enabledScheduleRequiresWholeDayIntervalsWithinBounds() {
        assertTrue(PartyReminderSettingsPolicy.isValid(true, 1, 365))
        assertFalse(PartyReminderSettingsPolicy.isValid(true, null, 7))
        assertFalse(PartyReminderSettingsPolicy.isValid(true, 0, 7))
        assertFalse(PartyReminderSettingsPolicy.isValid(true, 7, 366))
    }
}
