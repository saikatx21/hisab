package com.example.pos.update

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateNoticePolicyTest {
    private val update = ClientUpdate(
        latestVersionCode = 3,
        latestVersionName = "1.2.0",
        minimumVersionCode = 1,
        downloadUrl = "https://downloads.example.test/hisab.apk",
        releaseNotes = "Notes",
    )

    @Test
    fun downloaded_apk_is_deleted_only_after_requested_version_is_installed() {
        assertTrue(UpdateNoticePolicy.shouldDeleteDownloadedApk(4, 4))
        assertTrue(UpdateNoticePolicy.shouldDeleteDownloadedApk(5, 4))
        assertFalse(UpdateNoticePolicy.shouldDeleteDownloadedApk(3, 4))
        assertFalse(UpdateNoticePolicy.shouldDeleteDownloadedApk(4, null))
    }

    @Test
    fun in_app_update_requires_a_sha256_checksum() {
        assertTrue(UpdateNoticePolicy.hasVerifiedDownload(update.copy(sha256 = "a".repeat(64))))
        assertFalse(UpdateNoticePolicy.hasVerifiedDownload(update.copy(sha256 = "")))
        assertFalse(UpdateNoticePolicy.hasVerifiedDownload(update.copy(sha256 = "not-a-checksum")))
    }

    @Test
    fun newer_version_prompts_once_until_dismissed() {
        assertTrue(UpdateNoticePolicy.shouldPrompt(2, update, null))
        assertFalse(UpdateNoticePolicy.shouldPrompt(2, update, 3))
    }

    @Test
    fun current_or_older_manifest_does_not_prompt() {
        assertFalse(UpdateNoticePolicy.shouldPrompt(3, update, null))
        assertFalse(UpdateNoticePolicy.shouldPrompt(4, update, null))
    }

    @Test
    fun minimum_version_keeps_prompting_after_dismissal() {
        val required = update.copy(minimumVersionCode = 3)
        assertTrue(UpdateNoticePolicy.isRequired(2, required))
        assertTrue(UpdateNoticePolicy.shouldPrompt(2, required, 3))
    }

    @Test
    fun missing_download_url_never_prompts() {
        assertFalse(
            UpdateNoticePolicy.shouldPrompt(
                2,
                update.copy(downloadUrl = ""),
                null,
            ),
        )
    }

    @Test
    fun plain_text_announcement_is_independent_of_apk_updates() {
        val announcement = ClientUpdate(
            announcementVersion = 4,
            announcementTitle = "Counter notice",
            announcementMessage = "Planned catalogue refresh tonight.",
        )
        assertTrue(UpdateNoticePolicy.shouldShowAnnouncement(announcement, null))
        assertFalse(UpdateNoticePolicy.shouldShowAnnouncement(announcement, 4))
    }
}
