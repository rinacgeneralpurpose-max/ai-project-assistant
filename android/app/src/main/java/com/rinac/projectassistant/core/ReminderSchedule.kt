package com.rinac.projectassistant.core

import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

/** Target reminder time is 10:00 IST; background delivery is inexact on Android. */
object ReminderSchedule {
    val zone: ZoneId = ZoneId.of("Asia/Kolkata")

    fun delayUntilNextTenAm(now: ZonedDateTime): Long {
        val indiaNow = now.withZoneSameInstant(zone)
        var target = indiaNow.toLocalDate().atTime(10, 0).atZone(zone)
        if (!target.isAfter(indiaNow)) target = target.plusDays(1)
        return ChronoUnit.MILLIS.between(indiaNow, target)
    }
}
