package com.example.pos.ui.shell

/**
 * Top-level destinations in the app shell.
 *
 * SELL is not a tab. It opens the full-screen till, so a cashier keeps the whole
 * screen for catalog and cart. That's also why it must never be restored as the
 * selected tab: there is no fragment for it.
 */
enum class ShellDestination(val opensTill: Boolean = false) {
    HOME,
    SELL(opensTill = true),
    STOCK,
    DASHBOARD,
    BOOKS,
    MORE;

    companion object {
        fun parse(value: String?): ShellDestination =
            value?.let { runCatching { valueOf(it) }.getOrNull() }
                ?.takeUnless { it.opensTill || it == BOOKS }
                ?: HOME
    }
}

/** Greeting for a local 24-hour clock hour (0–23). */
fun greetingFor(hour: Int): String = when (hour) {
    in 0..11 -> "Good morning"
    in 12..16 -> "Good afternoon"
    else -> "Good Evening"
}
