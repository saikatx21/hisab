package com.example.pos.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class DailyVerificationSchedulePolicyTest {
    private val zone = ZoneId.of("Asia/Kolkata")

    @Test fun beforeAfternoonCheckpointSchedulesTodayAtFourPm() {
        val now = ZonedDateTime.of(2026, 12, 15, 10, 0, 0, 0, zone).toInstant()
        val checkpoint = DailyVerificationSchedulePolicy.nextAfter(now)
        assertEquals(Instant.parse("2026-12-15T10:30:00Z"), checkpoint.at)
        assertEquals(DailyVerificationSchedulePolicy.Kind.INTERIM, checkpoint.kind)
        assertEquals(LocalDate.parse("2026-12-15"), checkpoint.businessDate)
    }

    @Test fun afterFourPmSchedulesMidnightForTheDayThatJustEnded() {
        val now = ZonedDateTime.of(2026, 12, 15, 18, 0, 0, 0, zone).toInstant()
        val checkpoint = DailyVerificationSchedulePolicy.nextAfter(now)
        assertEquals(Instant.parse("2026-12-15T18:30:00Z"), checkpoint.at)
        assertEquals(DailyVerificationSchedulePolicy.Kind.END_OF_DAY, checkpoint.kind)
        assertEquals(LocalDate.parse("2026-12-15"), checkpoint.businessDate)
    }

    @Test fun deviceTimezoneDoesNotChangeIstCheckpointDates() {
        val now = Instant.parse("2026-12-15T10:45:00Z") // 16:15 IST
        val checkpoint = DailyVerificationSchedulePolicy.nextAfter(now)
        assertEquals(Instant.parse("2026-12-15T18:30:00Z"), checkpoint.at)
        assertEquals(LocalDate.parse("2026-12-15"), checkpoint.businessDate)
    }

    @Test fun eachCheckpointHasAnIndependentStableWorkName() {
        val afternoon = DailyVerificationSchedulePolicy.nextAfter(
            ZonedDateTime.of(2026, 12, 15, 10, 0, 0, 0, zone).toInstant(),
        )
        val midnight = DailyVerificationSchedulePolicy.nextAfter(
            ZonedDateTime.of(2026, 12, 15, 18, 0, 0, 0, zone).toInstant(),
        )

        assertEquals(
            DailyVerificationSchedulePolicy.uniqueWorkName("company-a", afternoon),
            DailyVerificationSchedulePolicy.uniqueWorkName("company-a", afternoon),
        )
        assertNotEquals(
            DailyVerificationSchedulePolicy.uniqueWorkName("company-a", afternoon),
            DailyVerificationSchedulePolicy.uniqueWorkName("company-a", midnight),
        )
        assertNotEquals(
            DailyVerificationSchedulePolicy.uniqueWorkName("company-a", afternoon),
            DailyVerificationSchedulePolicy.uniqueWorkName("company-b", afternoon),
        )
    }

    @Test fun keepsBothUpcomingCheckpointsScheduledInOrder() {
        val now = ZonedDateTime.of(2026, 12, 15, 10, 0, 0, 0, zone).toInstant()
        val checkpoints = DailyVerificationSchedulePolicy.nextTwoAfter(now)

        assertEquals(2, checkpoints.size)
        assertEquals(Instant.parse("2026-12-15T10:30:00Z"), checkpoints[0].at)
        assertEquals(DailyVerificationSchedulePolicy.Kind.INTERIM, checkpoints[0].kind)
        assertEquals(Instant.parse("2026-12-15T18:30:00Z"), checkpoints[1].at)
        assertEquals(DailyVerificationSchedulePolicy.Kind.END_OF_DAY, checkpoints[1].kind)
    }
}
