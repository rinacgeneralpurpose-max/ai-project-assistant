package com.rinac.projectassistant.core

import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

/** Adjustable HH:mm reminder time in Asia/Kolkata. WorkManager is inexact. */
object ReminderSchedule {
    val zone: ZoneId = ZoneId.of("Asia/Kolkata")

    fun delayUntilNext(now: ZonedDateTime, hour: Int, minute: Int): Long {
        require(hour in 0..23 && minute in 0..59)
        val indiaNow = now.withZoneSameInstant(zone)
        var target = indiaNow.toLocalDate().atTime(hour, minute).atZone(zone)
        if (!target.isAfter(indiaNow)) target = target.plusDays(1)
        return ChronoUnit.MILLIS.between(indiaNow, target)
    }

    fun delayUntilNextTenAm(now: ZonedDateTime): Long = delayUntilNext(now, 10, 0)
}
