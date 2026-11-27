package com.example.pos.update

import android.content.Context

class UpdateNoticeStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        PREFERENCES,
        Context.MODE_PRIVATE,
    )

    fun dismissedVersionCode(): Int? = if (preferences.contains(KEY_DISMISSED_VERSION)) {
        preferences.getInt(KEY_DISMISSED_VERSION, 0)
    } else {
        null
    }

    fun dismiss(versionCode: Int) {
        preferences.edit().putInt(KEY_DISMISSED_VERSION, versionCode).apply()
    }

    fun markInstallPending(versionCode: Int) {
        preferences.edit().putInt(KEY_PENDING_INSTALL_VERSION, versionCode).commit()
    }

    fun pendingInstallVersionCode(): Int? = if (preferences.contains(KEY_PENDING_INSTALL_VERSION)) {
        preferences.getInt(KEY_PENDING_INSTALL_VERSION, 0)
    } else {
        null
    }

    fun clearPendingInstall() {
        preferences.edit().remove(KEY_PENDING_INSTALL_VERSION).commit()
    }

    fun dismissedAnnouncementVersion(): Int? = if (preferences.contains(KEY_DISMISSED_ANNOUNCEMENT)) {
        preferences.getInt(KEY_DISMISSED_ANNOUNCEMENT, 0)
    } else {
        null
    }

    fun dismissAnnouncement(version: Int) {
        preferences.edit().putInt(KEY_DISMISSED_ANNOUNCEMENT, version).apply()
    }

    private companion object {
        const val PREFERENCES = "hisab_update_notice"
        const val KEY_DISMISSED_VERSION = "dismissed_version_code"
        const val KEY_DISMISSED_ANNOUNCEMENT = "dismissed_announcement_version"
        const val KEY_PENDING_INSTALL_VERSION = "pending_install_version_code"
    }
}
