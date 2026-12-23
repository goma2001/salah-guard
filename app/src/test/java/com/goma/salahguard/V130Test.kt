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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.math.abs

class V130Test {

    private fun minutes(t: LocalDateTime) = t.hour * 60 + t.minute

    private fun assertNear(expectedHm: String, actual: LocalDateTime, tol: Int = 4) {
        val (h, m) = expectedHm.split(":").map { it.toInt() }
        val diff = abs(minutes(actual) - (h * 60 + m))
        assertTrue("expected $expectedHm got $actual (diff $diff)", diff <= tol)
    }

    // ---------- طرق الحساب: مرجع تورونتو 13 نوفمبر 2026 ----------

    @Test
    fun eachMethodMatchesReferenceCity() {
        // مواقيت مرجعية منشورة لتورونتو (43.6532, -79.3832، توقيت -5)
        // في 13 نوفمبر 2026، بهامش 4 دقائق لاختلاف التقريب والتعديلات.
        val date = LocalDate.of(2026, 11, 13)
        val expected = mapOf(
            CalcMethod.ISNA to ("05:47" to "18:16"),
            CalcMethod.MWL to ("05:30" to "18:28"),
            CalcMethod.EGYPTIAN to ("05:22" to "18:30"),
            CalcMethod.KARACHI to ("05:30" to "18:33"),
            CalcMethod.UMM_AL_QURA to ("05:27" to "18:24"),
            CalcMethod.DUBAI to ("05:29" to "18:34"),
            CalcMethod.KUWAIT to ("05:30" to "18:30"),
            CalcMethod.QATAR to ("05:30" to "18:24"),
            CalcMethod.SINGAPORE to ("05:19" to "18:34"),
            CalcMethod.TURKEY to ("05:30" to "18:28")
        )
        for ((method, fajrIsha) in expected) {
            val t = PrayerCalc.times(date, 43.6532, -79.3832, -5.0, 1, method = method)
            assertNear(fajrIsha.first, t.fajr)
            assertNear(fajrIsha.second, t.isha)
        }
    }

    @Test
    fun methodAnglesAreThePublishedOnes() {
        assertEquals(18.5, CalcMethod.UMM_AL_QURA.fajrAngle, 0.0)
        assertEquals(90, CalcMethod.UMM_AL_QURA.ishaMinutes)
        assertEquals(19.5, CalcMethod.EGYPTIAN.fajrAngle, 0.0)
        assertEquals(17.5, CalcMethod.EGYPTIAN.ishaAngle!!, 0.0)
        assertEquals(18.0, CalcMethod.MWL.fajrAngle, 0.0)
        assertEquals(17.0, CalcMethod.MWL.ishaAngle!!, 0.0)
        assertEquals(15.0, CalcMethod.ISNA.fajrAngle, 0.0)
        assertEquals(15.0, CalcMethod.ISNA.ishaAngle!!, 0.0)
        assertEquals(18.0, CalcMethod.KARACHI.fajrAngle, 0.0)
        assertEquals(18.0, CalcMethod.KARACHI.ishaAngle!!, 0.0)
        assertEquals(18.2, CalcMethod.DUBAI.fajrAngle, 0.0)
        assertEquals(18.2, CalcMethod.DUBAI.ishaAngle!!, 0.0)
        assertEquals(18.0, CalcMethod.KUWAIT.fajrAngle, 0.0)
        assertEquals(17.5, CalcMethod.KUWAIT.ishaAngle!!, 0.0)
        assertEquals(18.0, CalcMethod.QATAR.fajrAngle, 0.0)
        assertEquals(90, CalcMethod.QATAR.ishaMinutes)
        assertEquals(18.0, CalcMethod.TURKEY.fajrAngle, 0.0)
        assertEquals(17.0, CalcMethod.TURKEY.ishaAngle!!, 0.0)
        assertEquals(20.0, CalcMethod.SINGAPORE.fajrAngle, 0.0)
        assertEquals(18.0, CalcMethod.SINGAPORE.ishaAngle!!, 0.0)
    }

    @Test
    fun suggestedMethodByLocation() {
        assertEquals(CalcMethod.UMM_AL_QURA, CalcMethod.suggested(17.0286, 43.0761)) // جازان
        assertEquals(CalcMethod.EGYPTIAN, CalcMethod.suggested(30.0444, 31.2357)) // القاهرة
        assertEquals(CalcMethod.DUBAI, CalcMethod.suggested(25.2048, 55.2708)) // دبي
        assertEquals(CalcMethod.QATAR, CalcMethod.suggested(25.2854, 51.5310)) // الدوحة
        assertEquals(CalcMethod.KUWAIT, CalcMethod.suggested(29.3759, 47.9774)) // الكويت
        assertEquals(CalcMethod.TURKEY, CalcMethod.suggested(41.0082, 28.9784)) // إسطنبول
        assertEquals(CalcMethod.SINGAPORE, CalcMethod.suggested(1.3521, 103.8198))
        assertEquals(CalcMethod.KARACHI, CalcMethod.suggested(24.8608, 67.0011))
        assertEquals(CalcMethod.ISNA, CalcMethod.suggested(43.6532, -79.3832)) // تورونتو
        assertEquals(CalcMethod.MWL, CalcMethod.suggested(51.5074, -0.1278)) // لندن
    }

    @Test
    fun ramadanIshaInterval120ForFixedIntervalMethods() {
        val date = LocalDate.of(2026, 12, 23)
        // أم القرى وقطر: العشاء بعد المغرب بفاصل ثابت، 120 في رمضان
        val uq = PrayerCalc.times(date, 17.0286, 43.0761, 3.0, 1, ishaMinutes = 120)
        assertEquals(120L, java.time.Duration.between(uq.maghrib, uq.isha).toMinutes())
        val qa = PrayerCalc.times(
            date, 25.2854, 51.5310, 3.0, 1,
            ishaMinutes = 120, method = CalcMethod.QATAR
        )
        assertEquals(120L, java.time.Duration.between(qa.maghrib, qa.isha).toMinutes())
        // الطرق ذات الزاوية لا تتأثر بفاصل رمضان
        val eg = PrayerCalc.times(
            date, 30.0444, 31.2357, 2.0, 1,
            ishaMinutes = 120, method = CalcMethod.EGYPTIAN
        )
        val egNormal = PrayerCalc.times(
            date, 30.0444, 31.2357, 2.0, 1, method = CalcMethod.EGYPTIAN
        )
        assertEquals(egNormal.isha, eg.isha)
    }

    // ---------- جمع صلاة مع صلاة تانية ----------

    @Test
    fun newUserHasEachPrayerOnItsOwn() {
        val date = LocalDate.of(2026, 12, 23)
        val times = PrayerCalc.times(date, 17.0286, 43.0761, 3.0, 1)
        val sessions = CombineLogic.sessions(times, null)
        assertEquals(
            listOf("FAJR", "DHUHR", "ASR", "MAGHRIB", "ISHA"),
            sessions.map { it.first }
        )
        assertEquals(times.dhuhr, sessions[1].second)
        assertNull(CombineLogic.migratedPair(existingInstall = false, legacyNightMode = true))
        assertNull(CombineLogic.migratedPair(existingInstall = false, legacyNightMode = false))
    }

    @Test
    fun existingNightModeUserKeepsDhuhrWithAsr() {
        assertEquals(
            Prayer.DHUHR to Prayer.ASR,
            CombineLogic.migratedPair(existingInstall = true, legacyNightMode = true)
        )
        assertNull(CombineLogic.migratedPair(existingInstall = true, legacyNightMode = false))
    }

    @Test
    fun combinedSessionIsOneAtSecondPrayerTime() {
        val date = LocalDate.of(2026, 12, 23)
        val times = PrayerCalc.times(date, 17.0286, 43.0761, 3.0, 1)
        val sessions = CombineLogic.sessions(times, Prayer.MAGHRIB to Prayer.ISHA)
        assertEquals(listOf("FAJR", "DHUHR", "ASR", "MAGHRIB+ISHA"), sessions.map { it.first })
        assertEquals(times.isha, sessions.last().second)
        assertEquals(10, CombineLogic.minPrayMinutes("MAGHRIB+ISHA"))
        assertEquals(12, CombineLogic.minPrayMinutes("DHUHR+ASR"))
        assertEquals(12, CombineLogic.minPrayMinutes("DHUHR_ASR")) // مفتاح قديم
        assertEquals(listOf(Prayer.DHUHR, Prayer.ASR), CombineLogic.prayersOf("DHUHR_ASR"))
        assertTrue(CombineLogic.isValidPair(Prayer.DHUHR, Prayer.ASR))
        assertFalse(CombineLogic.isValidPair(Prayer.ASR, Prayer.DHUHR))
        assertFalse(CombineLogic.isValidPair(Prayer.ASR, Prayer.ASR))
    }

    @Test
    fun combinedFirstPrayerNotMissedBeforeSecondSession() {
        val date = LocalDate.of(2026, 12, 23)
        val times = PrayerCalc.times(date, 17.0286, 43.0761, 3.0, 1)
        val firstRun = date.minusDays(3).atTime(8, 0)
        val combine = Prayer.MAGHRIB to Prayer.ISHA
        assertEquals(
            DayLogic.Status.COMBINED,
            DayLogic.status(
                date, Prayer.MAGHRIB, times, combine, firstRun,
                done = false, inActiveSession = false, lockEnabled = true,
                now = times.maghrib.plusMinutes(30)
            )
        )
        assertEquals(
            DayLogic.Status.MISSED,
            DayLogic.status(
                date, Prayer.MAGHRIB, times, combine, firstRun,
                done = false, inActiveSession = false, lockEnabled = true,
                now = times.isha.plusMinutes(46)
            )
        )
        assertEquals(
            DayLogic.Status.MISSED,
            DayLogic.status(
                date, Prayer.MAGHRIB, times, null, firstRun,
                done = false, inActiveSession = false, lockEnabled = true,
                now = times.maghrib.plusMinutes(46)
            )
        )
    }

    // ---------- وضع التركيز ----------

    @Test
    fun focusScheduleSameDayAndCrossMidnight() {
        val mon = LocalDate.of(2026, 12, 21) // اثنين
        assertEquals(1, mon.dayOfWeek.value)
        val days = setOf(1)
        assertTrue(FocusLogic.scheduleActive(days, 21 * 60, 23 * 60, mon.atTime(22, 0)))
        assertFalse(FocusLogic.scheduleActive(days, 21 * 60, 23 * 60, mon.atTime(20, 0)))
        assertFalse(FocusLogic.scheduleActive(days, 21 * 60, 23 * 60, mon.plusDays(1).atTime(22, 0)))
        assertTrue(FocusLogic.scheduleActive(days, 23 * 60, 60, mon.atTime(23, 30)))
        assertTrue(FocusLogic.scheduleActive(days, 23 * 60, 60, mon.plusDays(1).atTime(0, 30)))
        assertFalse(FocusLogic.scheduleActive(days, 23 * 60, 60, mon.plusDays(1).atTime(1, 30)))
        assertFalse(FocusLogic.scheduleActive(days, 23 * 60, 60, mon.atTime(0, 30)))
    }

    @Test
    fun focusWeakeningClassification() {
        val days = setOf(1, 2, 3, 4, 5)
        assertTrue(FocusLogic.scheduleWeakens(days, 1260, 1380, days - 5, 1260, 1380))
        assertTrue(FocusLogic.scheduleWeakens(days, 1260, 1380, days, 1290, 1380))
        assertTrue(FocusLogic.scheduleWeakens(days, 1260, 1380, days, 1260, 1350))
        assertTrue(FocusLogic.scheduleWeakens(days, 1260, 1380, days, 1320, 0))
        assertFalse(FocusLogic.scheduleWeakens(days, 1260, 1380, days + 6, 1200, 1410))
        assertFalse(FocusLogic.scheduleWeakens(days, 1260, 1380, days, 1260, 1380))
        val encoded = FocusLogic.encode(days, 1260, 1380)
        val decoded = FocusLogic.decode(encoded)
        assertEquals(days, decoded!!.first)
        assertEquals(1260, decoded.second)
        assertEquals(1380, decoded.third)
        assertNull(FocusLogic.decode("فساد"))
    }

    // ---------- إحصائيات السنة ----------

    @Test
    fun yearStatsLogic() {
        val base = LocalDate.of(2026, 1, 1)
        val complete = (0..9).map { base.plusDays(it.toLong()) }.toSet() +
            (20..24).map { base.plusDays(it.toLong()) }.toSet()
        assertEquals(10, StatsLogic.longestStreak(complete))
        assertEquals(0, StatsLogic.longestStreak(emptySet()))

        val today = LocalDate.of(2026, 12, 23)
        val months = StatsLogic.monthlyRatios(today, 12, doneCount = { 5 }, countedCount = { 5 })
        assertEquals(12, months.size)
        assertEquals(months.last().second, months.last().third)
        assertTrue(months.last().third > 0)
        assertEquals(2026, months.last().first.year)
        assertEquals(12, months.last().first.monthValue)

        val rates = StatsLogic.prayerRates(
            today.minusDays(9), today,
            isDone = { _, p -> p != Prayer.FAJR },
            isCountedDue = { _, _ -> true }
        )
        val fajrRate = rates.first { it.first == Prayer.FAJR }
        assertEquals(0, fajrRate.second)
        assertEquals(10, fajrRate.third)
        val dhuhrRate = rates.first { it.first == Prayer.DHUHR }
        assertEquals(dhuhrRate.second, dhuhrRate.third)
    }

    // ---------- رمضان ----------

    @Test
    fun ramadanCalendarLogic() {
        val start = RamadanLogic.ramadanStart(LocalDate.of(2026, 12, 23))
        assertEquals(9, RamadanLogic.hijriMonth(start))
        assertEquals(1, RamadanLogic.hijriDay(start))
        val days = RamadanLogic.ramadanDays(start)
        assertTrue(days.size == 29 || days.size == 30)
        assertEquals(start, days.first())
        assertTrue(Hijri.isRamadan(days[10]))
        assertFalse(Hijri.isRamadan(start.minusDays(1)))
        val day21 = days[20]
        assertTrue(RamadanLogic.isLastTen(day21))
        assertTrue(RamadanLogic.isOddLastTenNight(day21))
        assertFalse(RamadanLogic.isOddLastTenNight(days[21]))
        assertFalse(RamadanLogic.isLastTen(days[19]))
    }
}
