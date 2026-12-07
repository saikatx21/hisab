package com.example.pos.party

/** Validates reminder schedule preferences; it does not enable message delivery. */
object PartyReminderSettingsPolicy {
    fun isValid(enabled: Boolean, firstAfterDays: Int?, repeatEveryDays: Int?): Boolean =
        !enabled || (firstAfterDays != null && firstAfterDays in 1..365 && repeatEveryDays != null && repeatEveryDays in 1..365)
}
