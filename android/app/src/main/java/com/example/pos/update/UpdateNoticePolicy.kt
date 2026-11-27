package com.example.pos.update

data class ClientUpdate(
    val latestVersionCode: Int = 0,
    val latestVersionName: String = "",
    val minimumVersionCode: Int = 0,
    val downloadUrl: String = "",
    val sha256: String = "",
    val releaseNotes: String = "",
    val announcementVersion: Int = 0,
    val announcementTitle: String = "",
    val announcementMessage: String = "",
)

object UpdateNoticePolicy {
    fun hasVerifiedDownload(update: ClientUpdate): Boolean =
        update.sha256.matches(Regex("^[a-f0-9]{64}$"))

    fun shouldDeleteDownloadedApk(installedVersionCode: Int, requestedVersionCode: Int?): Boolean =
        requestedVersionCode != null &&
            requestedVersionCode > 0 &&
            installedVersionCode >= requestedVersionCode

    fun shouldPrompt(
        currentVersionCode: Int,
        update: ClientUpdate,
        dismissedVersionCode: Int?,
    ): Boolean {
        if (update.latestVersionCode <= currentVersionCode) return false
        if (update.downloadUrl.isBlank()) return false
        return update.minimumVersionCode > currentVersionCode ||
            dismissedVersionCode != update.latestVersionCode
    }

    fun isRequired(currentVersionCode: Int, update: ClientUpdate): Boolean =
        update.minimumVersionCode > currentVersionCode

    fun shouldShowAnnouncement(update: ClientUpdate, dismissedVersion: Int?): Boolean =
        update.announcementVersion > 0 &&
            update.announcementTitle.isNotBlank() &&
            update.announcementMessage.isNotBlank() &&
            dismissedVersion != update.announcementVersion
}
