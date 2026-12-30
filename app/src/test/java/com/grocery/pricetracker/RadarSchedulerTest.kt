package com.grocery.pricetracker

import com.grocery.pricetracker.radar.RadarScheduler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.ZonedDateTime

class RadarSchedulerTest {
    @Test
    fun nextRunIsNextWednesdayMorning() {
        // Tuesday 2026-04-14 10:00 Darwin → Wednesday 2026-04-15 07:45
        val tue = ZonedDateTime.of(2026, 4, 14, 10, 0, 0, 0, RadarScheduler.ZONE)
        val millis = RadarScheduler.nextRunMillis(tue)
        val next = ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(millis), RadarScheduler.ZONE)
        assertEquals(DayOfWeek.WEDNESDAY, next.dayOfWeek)
        assertEquals(LocalTime.of(7, 45), next.toLocalTime())
        assertEquals(LocalDate.of(2026, 4, 15), next.toLocalDate())
    }

    @Test
    fun nextRunAfterWednesdayMorningIsFollowingWeek() {
        val wedAfternoon = ZonedDateTime.of(2026, 4, 15, 8, 0, 0, 0, RadarScheduler.ZONE)
        val millis = RadarScheduler.nextRunMillis(wedAfternoon)
        val next = ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(millis), RadarScheduler.ZONE)
        assertEquals(LocalDate.of(2026, 4, 22), next.toLocalDate())
        assertEquals(LocalTime.of(7, 45), next.toLocalTime())
    }

    @Test
    fun darwinIsFixedOffset() {
        // Australia/Darwin is UTC+9:30 year-round (no DST).
        val offset = RadarScheduler.ZONE.rules.getOffset(java.time.Instant.parse("2026-01-15T00:00:00Z"))
        assertEquals(ZoneOffset.ofHoursMinutes(9, 30), offset)
        val winter = RadarScheduler.ZONE.rules.getOffset(java.time.Instant.parse("2026-07-15T00:00:00Z"))
        assertEquals(ZoneOffset.ofHoursMinutes(9, 30), winter)
        assertTrue(RadarScheduler.RUN_TIME.hour == 7 && RadarScheduler.RUN_TIME.minute == 45)
    }
}
