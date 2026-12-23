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
import java.time.LocalDateTime

class DayLogicTest {

    private val installDay: LocalDate = LocalDate.of(2026, 12, 22)
    private val times = PrayerCalc.times(installDay, 17.0286, 43.0761, 3.0, 1)
    // ثبّت التطبيق مساءً بعد العشاء (19:09) كما في لقطة جوما
    private val firstRunEvening: LocalDateTime = installDay.atTime(20, 0)

    @Test
    fun prayersBeforeFirstRunAreNotMissedNorCounted() {
        for (p in Prayer.values()) {
            assertTrue(
                "$p قبل التفعيل",
                DayLogic.isBeforeActivation(installDay, p, times, Prayer.DHUHR to Prayer.ASR, firstRunEvening, false)
            )
            assertFalse(
                "$p لا يدخل القضاء",
                DayLogic.isMissed(
                    installDay, p, times, Prayer.DHUHR to Prayer.ASR, firstRunEvening,
                    done = false, inActiveSession = false,
                    now = installDay.atTime(21, 0)
                )
            )
            assertEquals(
                DayLogic.Status.BEFORE_ACTIVATION,
                DayLogic.status(
                    installDay, p, times, Prayer.DHUHR to Prayer.ASR, firstRunEvening,
                    done = false, inActiveSession = false, lockEnabled = true,
                    now = installDay.atTime(21, 0)
                )
            )
        }
        assertTrue(
            DayLogic.countedPrayers(installDay, times, Prayer.DHUHR to Prayer.ASR, firstRunEvening) { false }
                .isEmpty()
        )
        // يوم بلا صلوات محسوبة محايد: لا كامل ولا كاسر للسلسلة
        assertTrue(DayLogic.isNeutralDay(installDay, times, Prayer.DHUHR to Prayer.ASR, firstRunEvening) { false })
        assertFalse(DayLogic.isDayComplete(installDay, times, Prayer.DHUHR to Prayer.ASR, firstRunEvening) { false })
    }

    @Test
    fun partialFirstDayCountsOnlyAfterActivation() {
        // تفعيل قبل المغرب: الفجر والظهر والعصر قبل التفعيل، والمغرب والعشاء محسوبة
        val firstRun = installDay.atTime(17, 0)
        val counted = DayLogic.countedPrayers(installDay, times, Prayer.DHUHR to Prayer.ASR, firstRun) { false }
        assertEquals(listOf(Prayer.MAGHRIB, Prayer.ISHA), counted)
        // إتمام المحسوبة يجعل اليوم كاملًا رغم جزئيته
        assertTrue(
            DayLogic.isDayComplete(installDay, times, Prayer.DHUHR to Prayer.ASR, firstRun) {
                it == Prayer.MAGHRIB || it == Prayer.ISHA
            }
        )
        // تفويت محسوبة بعد انتهاء جلستها يدخل القضاء
        assertTrue(
            DayLogic.isMissed(
                installDay, Prayer.MAGHRIB, times, Prayer.DHUHR to Prayer.ASR, firstRun,
                done = false, inActiveSession = false, now = installDay.atTime(23, 0)
            )
        )
        // اليوم التالي محسوب كله
        val nextDay = installDay.plusDays(1)
        val nextTimes = PrayerCalc.times(nextDay, 17.0286, 43.0761, 3.0, 1)
        assertEquals(
            5,
            DayLogic.countedPrayers(nextDay, nextTimes, Prayer.DHUHR to Prayer.ASR, firstRunEvening) { false }.size
        )
    }

    @Test
    fun dhuhrStaysWithAsrUntilCombinedSessionEnds() {
        val firstRun = installDay.minusDays(3).atTime(8, 0)
        // بعد الظهر وقبل العصر: مع العصر لا فاتت
        assertEquals(
            DayLogic.Status.COMBINED,
            DayLogic.status(
                installDay, Prayer.DHUHR, times, Prayer.DHUHR to Prayer.ASR, firstRun,
                done = false, inActiveSession = false, lockEnabled = true,
                now = times.dhuhr.plusMinutes(30)
            )
        )
        // أثناء جلسة العصر المدمجة وبعدها بقليل: ما زال مع العصر/جارية
        assertEquals(
            DayLogic.Status.COMBINED,
            DayLogic.status(
                installDay, Prayer.DHUHR, times, Prayer.DHUHR to Prayer.ASR, firstRun,
                done = false, inActiveSession = false, lockEnabled = true,
                now = times.asr.plusMinutes(20)
            )
        )
        assertEquals(
            DayLogic.Status.ACTIVE,
            DayLogic.status(
                installDay, Prayer.DHUHR, times, Prayer.DHUHR to Prayer.ASR, firstRun,
                done = false, inActiveSession = true, lockEnabled = true,
                now = times.asr.plusMinutes(20)
            )
        )
        // بعد انتهاء جلسة العصر (+45 دقيقة) دون صلاة: فاتت وتدخل القضاء
        assertEquals(
            DayLogic.Status.MISSED,
            DayLogic.status(
                installDay, Prayer.DHUHR, times, Prayer.DHUHR to Prayer.ASR, firstRun,
                done = false, inActiveSession = false, lockEnabled = true,
                now = times.asr.plusMinutes(46)
            )
        )
        assertTrue(
            DayLogic.isMissed(
                installDay, Prayer.DHUHR, times, Prayer.DHUHR to Prayer.ASR, firstRun,
                done = false, inActiveSession = false,
                now = times.asr.plusMinutes(46)
            )
        )
        // وبلا جمع الظهر يفوت بعد جلسته هو (الافتراضي للمستخدم الجديد)
        assertEquals(
            DayLogic.Status.MISSED,
            DayLogic.status(
                installDay, Prayer.DHUHR, times, null, firstRun,
                done = false, inActiveSession = false, lockEnabled = true,
                now = times.dhuhr.plusMinutes(46)
            )
        )
    }

    @Test
    fun dueWindowBeforeMissed() {
        val firstRun = installDay.minusDays(3).atTime(8, 0)
        // بعد الأذان مباشرة: حان وقتها لا فاتت
        assertEquals(
            DayLogic.Status.DUE,
            DayLogic.status(
                installDay, Prayer.MAGHRIB, times, Prayer.DHUHR to Prayer.ASR, firstRun,
                done = false, inActiveSession = false, lockEnabled = true,
                now = times.maghrib.plusMinutes(5)
            )
        )
        assertEquals(
            DayLogic.Status.UPCOMING,
            DayLogic.status(
                installDay, Prayer.MAGHRIB, times, Prayer.DHUHR to Prayer.ASR, firstRun,
                done = false, inActiveSession = false, lockEnabled = true,
                now = times.maghrib.minusMinutes(5)
            )
        )
    }
}
