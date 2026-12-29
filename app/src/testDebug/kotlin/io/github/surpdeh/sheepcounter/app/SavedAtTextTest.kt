package io.github.surpdeh.sheepcounter.app

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class SavedAtTextTest {
    private val savedAt = Instant.parse("2026-12-25T21:05:00Z")

    private fun text(zone: String, now: String, is24Hour: Boolean = false) =
        savedAtText(savedAt, Instant.parse(now).atZone(ZoneId.of(zone)), is24Hour)

    @Test
    fun usesThePhonesZone() {
        assertEquals("Today, 9:05 pm", text("UTC", "2026-12-25T23:00:00Z"))
        assertEquals("Today, 8:05 am", text("Australia/Sydney", "2026-12-25T23:00:00Z"))
        assertEquals("Today, 2:50 am", text("Asia/Kathmandu", "2026-12-25T23:00:00Z"))
    }

    @Test
    fun namesTheDayAfterMidnight() {
        assertEquals("Today, 9:05 pm", text("UTC", "2026-12-25T23:59:59Z"))
        assertEquals("Fri 25 Dec, 9:05 pm", text("UTC", "2026-12-26T00:00:00Z"))
    }

    @Test
    fun namesAnotherYear() {
        assertEquals("Fri 25 Dec 2026, 9:05 pm", text("UTC", "2027-01-01T00:00:00Z"))
        assertEquals("Fri 25 Dec, 9:05 pm", text("UTC", "2026-01-01T00:00:00Z"))
    }

    @Test
    fun follows24HourTime() {
        assertEquals("Today, 21:05", text("UTC", "2026-12-25T23:00:00Z", is24Hour = true))
        assertEquals("Sat 26 Dec, 08:05", text("Australia/Sydney", "2026-12-27T00:00:00Z", is24Hour = true))
    }

    @Test
    fun noonAndMidnightAreTwelve() {
        val noon = Instant.parse("2026-12-25T12:00:00Z").atZone(ZoneId.of("UTC"))
        assertEquals("Today, 12:00 pm", savedAtText(noon.toInstant(), noon, is24Hour = false))
        assertEquals("Today, 12:00 am", savedAtText(noon.toInstant(), noon.withZoneSameInstant(ZoneId.of("Etc/GMT+12")), is24Hour = false))
    }
}
