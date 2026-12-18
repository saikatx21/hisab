package com.example.pos.sync

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.security.MessageDigest

/** Fixed business checkpoints independent of the device's configured timezone. */
object DailyVerificationSchedulePolicy {
    val businessZone: ZoneId = ZoneId.of("Asia/Kolkata")
    private val afternoon = LocalTime.of(16, 0)
    private val midnight = LocalTime.MIDNIGHT

    enum class Kind { INTERIM, END_OF_DAY }

    data class Checkpoint(
        val at: Instant,
        val kind: Kind,
        /** The IST calendar date whose transaction set this run verifies. */
        val businessDate: LocalDate,
    )

    /** Return the first checkpoint strictly after [now]. Midnight belongs to the prior date. */
    fun nextAfter(now: Instant): Checkpoint {
        val localNow = now.atZone(businessZone)
        val today = localNow.toLocalDate()
        val candidates = listOf(
            Checkpoint(today.atTime(midnight).atZone(businessZone).toInstant(), Kind.END_OF_DAY, today.minusDays(1)),
            Checkpoint(today.atTime(afternoon).atZone(businessZone).toInstant(), Kind.INTERIM, today),
            Checkpoint(today.plusDays(1).atTime(midnight).atZone(businessZone).toInstant(), Kind.END_OF_DAY, today),
        )
        return candidates.firstOrNull { it.at.isAfter(now) }
            ?: Checkpoint(today.plusDays(1).atTime(afternoon).atZone(businessZone).toInstant(), Kind.INTERIM, today.plusDays(1))
    }

    /** Keep both upcoming checkpoints enqueued, including while the device is offline. */
    fun nextTwoAfter(now: Instant): List<Checkpoint> {
        val first = nextAfter(now)
        return listOf(first, nextAfter(first.at))
    }

    /** A checkpoint's unique name must not share a retry chain with later checkpoints. */
    fun uniqueWorkName(companyId: String, checkpoint: Checkpoint): String {
        val companyDigest = MessageDigest.getInstance("SHA-256")
            .digest(companyId.toByteArray(Charsets.UTF_8))
            .take(32)
            .joinToString("") { "%02x".format(it) }
        return "local-sale-verification-$companyDigest-${checkpoint.at.toEpochMilli()}"
    }
}
