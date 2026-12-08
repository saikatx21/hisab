package com.example.pos.ui.shell

/** Keeps the Menu's sync badge tied to real session configuration and saved company contact data. */
object SyncSharePresentationPolicy {
    fun isEnabled(signedIn: Boolean, apiConfigured: Boolean): Boolean = signedIn && apiConfigured

    fun phoneSubtitle(savedPhone: String?, missingLabel: String): String =
        savedPhone?.trim()?.takeIf(String::isNotEmpty) ?: missingLabel
}
