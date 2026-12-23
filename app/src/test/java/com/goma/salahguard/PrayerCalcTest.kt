/*
 * حارس الصلاة (Salah Guard)
 * Copyright (C) 2026 Goma Mohamed
 *
 * هذا البرنامج حر: يمكنك إعادة توزيعه وتعديله بموجب رخصة جنو العمومية
 * الإصدار 3 كما نشرتها مؤسسة البرمجيات الحرة. يُوزَّع دون أي ضمان.
 * النص الكامل في ملف LICENSE.
 */
package com.goma.salahguard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import kotlin.math.abs

class PrayerCalcTest {

    private fun minutes(t: LocalTime) = t.hour * 60 + t.minute

    private fun assertClose(expected: String, actual: LocalTime, toleranceMin: Int = 2) {
        val (h, m) = expected.split(":").map { it.toInt() }
        val diff = abs(minutes(actual) - (h * 60 + m))
        assertTrue("expected $expected ±$toleranceMin but was $actual", diff <= toleranceMin)
    }

    @Test
    fun jazanCityUmmAlQura2026_12_22() {
        // مرجع أم القرى لمدينة جازان 22 ديسمبر 2026:
        // فجر 05:15، شروق 06:35، ظهر 12:08، عصر 15:19، مغرب 17:42، عشاء 19:12
        val t = PrayerCalc.times(LocalDate.of(2026, 12, 22), 16.8892, 42.5511, 3.0, 1)
        assertClose("05:15", t.fajr.toLocalTime())
        assertClose("06:35", t.sunrise.toLocalTime())
        assertClose("12:08", t.dhuhr.toLocalTime())
        assertClose("15:19", t.asr.toLocalTime())
        assertClose("17:42", t.maghrib.toLocalTime())
        assertClose("19:12", t.isha.toLocalTime())
    }

    @Test
    fun gomaLocation2026_12_22() {
        // موقع جوما الافتراضي شرق المدينة قليلًا فتتقدم المواقيت نحو دقيقتين
        val t = PrayerCalc.times(LocalDate.of(2026, 12, 22), 17.0286, 43.0761, 3.0, 1)
        assertClose("05:13", t.fajr.toLocalTime())
        assertClose("06:33", t.sunrise.toLocalTime())
        assertClose("12:06", t.dhuhr.toLocalTime())
        assertClose("15:16", t.asr.toLocalTime())
        assertClose("17:39", t.maghrib.toLocalTime())
        assertClose("19:09", t.isha.toLocalTime())
    }

    @Test
    fun ishaIs90MinutesAfterMaghrib() {
        val t = PrayerCalc.times(LocalDate.of(2026, 6, 21), 17.0286, 43.0761, 3.0, 1)
        assertEquals(90L, java.time.Duration.between(t.maghrib, t.isha).toMinutes())
    }

    @Test
    fun hanafiAsrLaterThanShafii() {
        val date = LocalDate.of(2026, 12, 22)
        val shafii = PrayerCalc.times(date, 17.0286, 43.0761, 3.0, 1)
        val hanafi = PrayerCalc.times(date, 17.0286, 43.0761, 3.0, 2)
        assertTrue(hanafi.asr.isAfter(shafii.asr.plusMinutes(30)))
        assertClose("16:03", hanafi.asr.toLocalTime(), 3)
    }

    @Test
    fun orderingThroughoutYear() {
        var date = LocalDate.of(2026, 1, 1)
        repeat(365) {
            val t = PrayerCalc.times(date, 17.0286, 43.0761, 3.0, 1)
            assertTrue(t.fajr.isBefore(t.sunrise))
            assertTrue(t.sunrise.isBefore(t.dhuhr))
            assertTrue(t.dhuhr.isBefore(t.asr))
            assertTrue(t.asr.isBefore(t.maghrib))
            assertTrue(t.maghrib.isBefore(t.isha))
            date = date.plusDays(1)
        }
    }
}
