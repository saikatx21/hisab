package com.example.pos.security

import android.os.Build
import java.io.File

/**
 * Conservative, warning-only checks for common modified-device indicators.
 * These signals are not proof of root and never grant or deny server access.
 */
object RootWarningDetector {
    private val suspiciousPaths = setOf(
        "/data/adb/magisk",
        "/sbin/su",
        "/system/bin/su",
        "/system/xbin/su",
        "/system/app/Superuser.apk",
        "/system/app/SuperSU.apk",
    )

    fun current(): Boolean = isLikelyCompromised(
        buildTags = Build.TAGS,
        existingPaths = suspiciousPaths.filter { File(it).exists() }.toSet(),
    )

    internal fun isLikelyCompromised(
        buildTags: String?,
        existingPaths: Set<String>,
    ): Boolean {
        val tags = buildTags.orEmpty().split(',').map(String::trim)
        return "test-keys" in tags || existingPaths.any(suspiciousPaths::contains)
    }
}
