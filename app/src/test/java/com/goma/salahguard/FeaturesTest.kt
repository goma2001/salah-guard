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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.chrono.HijrahDate
import java.time.temporal.ChronoField

class FeaturesTest {

    @Test
    fun ramadanDetectedAndIsha120() {
        // أول رمضان 1447 هـ يوافق تقريبًا 18 فبراير 2026 (أم القرى)
        val ramadan1 = LocalDate.from(HijrahDate.of(1447, 9, 1))
        assertTrue(Hijri.isRamadan(ramadan1))
        assertTrue(Hijri.isRamadan(ramadan1.plusDays(15)))
        assertFalse(Hijri.isRamadan(ramadan1.minusDays(2)))
        assertFalse(Hijri.isRamadan(LocalDate.of(2026, 12, 22)))

        val t = PrayerCalc.times(ramadan1, 17.0286, 43.0761, 3.0, 1, ishaMinutes = 120)
        assertEquals(120L, java.time.Duration.between(t.maghrib, t.isha).toMinutes())
    }

    @Test
    fun hijriFormatContainsMonthAndYear() {
        val s = Hijri.format(LocalDate.of(2026, 12, 22))
        // 22 ديسمبر 2026 يوافق 13 رجب 1448 هـ تقريبًا (أم القرى)
        assertTrue(s.contains("هـ"))
        val h = Hijri.hijrah(LocalDate.of(2026, 12, 22))
        assertEquals(1448, h.get(ChronoField.YEAR))
        assertEquals(7, h.get(ChronoField.MONTH_OF_YEAR)) // رجب
    }

    @Test
    fun offsetsAppliedPerPrayer() {
        val base = PrayerCalc.times(LocalDate.of(2026, 12, 22), 17.0286, 43.0761, 3.0, 1)
        val adj = PrayerCalc.applyOffsets(
            base, mapOf(Prayer.FAJR to 3, Prayer.MAGHRIB to -2)
        )
        assertEquals(base.fajr.plusMinutes(3), adj.fajr)
        assertEquals(base.maghrib.minusMinutes(2), adj.maghrib)
        assertEquals(base.dhuhr, adj.dhuhr)
        assertEquals(base.isha, adj.isha)
        // الشروق لا يتأثر بالتعديلات
        assertEquals(base.sunrise, adj.sunrise)
    }

    @Test
    fun qiblaBearingFromJazanNorthwest() {
        val b = PrayerCalc.qiblaBearing(17.0286, 43.0761)
        assertTrue("bearing=$b", b in 320.0..331.0)
        // من الرياض القبلة غرب جنوب غرب تقريبًا 243
        val r = PrayerCalc.qiblaBearing(24.7136, 46.6753)
        assertTrue("riyadh=$r", r in 238.0..250.0)
        // من القاهرة جنوب شرق تقريبًا 136
        val c = PrayerCalc.qiblaBearing(30.0444, 31.2357)
        assertTrue("cairo=$c", c in 130.0..142.0)
    }

    @Test
    fun dailyDuaRotatesDeterministically() {
        val d1 = Hijri.dailyDua(LocalDate.of(2026, 12, 22))
        val d1Again = Hijri.dailyDua(LocalDate.of(2026, 12, 22))
        val d2 = Hijri.dailyDua(LocalDate.of(2026, 12, 23))
        assertEquals(d1, d1Again)
        assertTrue(d1.second.isNotBlank())
        assertTrue(d1 != d2)
    }
}
