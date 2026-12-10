package com.rinac.projectassistant.core

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZonedDateTime

class ReminderScheduleTest {
    @Test fun beforeTenAmInIndia() {
        val now = ZonedDateTime.parse("2026-12-10T09:00:00+05:30[Asia/Kolkata]")
        assertEquals(3_600_000L, ReminderSchedule.delayUntilNextTenAm(now))
    }

    @Test fun atTenAmSchedulesTomorrow() {
        val now = ZonedDateTime.parse("2026-12-10T10:00:00+05:30[Asia/Kolkata]")
        assertEquals(86_400_000L, ReminderSchedule.delayUntilNextTenAm(now))
    }

    @Test fun handlesOtherTimeZonesCorrectly() {
        val now = ZonedDateTime.parse("2026-12-10T03:00:00Z[UTC]")
        assertEquals(5_400_000L, ReminderSchedule.delayUntilNextTenAm(now))
    }

    @Test fun arbitraryUserTimeFromIndiaIsHonored() {
        val now = ZonedDateTime.parse("2026-12-10T12:00:00+05:30[Asia/Kolkata]")
        assertEquals(12_600_000L, ReminderSchedule.delayUntilNext(now, 15, 30))
    }
    @Test fun pastCustomTimeIsScheduledNextDay() {
        val now = ZonedDateTime.parse("2026-12-10T12:00:00+05:30[Asia/Kolkata]")
        assertEquals(78_600_000L, ReminderSchedule.delayUntilNext(now, 9, 50))
    }
}
