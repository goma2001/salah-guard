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

/** اختبارات أخطاء مراجعة v1.2.1: حفظ الإعدادات والاستيراد والمواقيت الحدية. */
class AuditFixTest {

    @Test
    fun legacyMergeKeepsCurrentAndFillsMissing() {
        val current = mapOf<String, Any?>("theme_mode" to "NAVY", "night_mode" to true)
        val legacy = mapOf<String, Any?>(
            "theme_mode" to "SAND", "blocked" to setOf("com.facebook.katana")
        )
        val merged = Preservation.mergeMissing(current, legacy)
        assertEquals("NAVY", merged["theme_mode"])
        assertEquals(true, merged["night_mode"])
        assertEquals(setOf("com.facebook.katana"), merged["blocked"])
    }

    @Test
    fun backupValidationRejectsBadEntries() {
        assertTrue(BackupLogic.isValidCompletedEntry("2026-12-22:FAJR"))
        assertFalse(BackupLogic.isValidCompletedEntry("2026-12-22:NOPE"))
        assertFalse(BackupLogic.isValidCompletedEntry("not-a-date:FAJR"))
        assertFalse(BackupLogic.isValidCompletedEntry("2999-01-01:FAJR"))
        assertNull(BackupLogic.parseDateKey("2026-13-40"))
        assertNull(BackupLogic.parseDateKey("2010-01-01"))
    }

    @Test
    fun locationDelayDetectsWestwardMove() {
        val base = LocalDateTime.of(2026, 12, 22, 5, 13)
        val current = listOf(base, base.plusHours(10), base.plusHours(12))
        val delayed = current.map { it.plusMinutes(47) }
        val earlier = current.map { it.minusMinutes(20) }
        assertEquals(47L, LocationDelay.maxDelayMinutes(current, delayed))
        assertEquals(-20L, LocationDelay.maxDelayMinutes(current, earlier))
        assertEquals(0L, LocationDelay.maxDelayMinutes(emptyList(), delayed))
    }

    @Test
    fun dstAdjustmentShiftsPreTransitionPrayer() {
        val date = LocalDate.of(2026, 3, 29)
        val t = DayTimes(
            date, date.atTime(2, 30), date.atTime(6, 0), date.atTime(12, 0),
            date.atTime(15, 0), date.atTime(18, 0), date.atTime(19, 30)
        )
        // إزاحة الظهر +2، وقبل الانتقال (فجر/شروق) +1
        val adjusted = PrayerCalc.adjustForZoneOffsets(t, 2.0) { dt ->
            if (dt.hour < 3) 1.0 else 2.0
        }
        assertEquals(date.atTime(1, 30), adjusted.fajr)
        assertEquals(date.atTime(12, 0), adjusted.dhuhr)
        assertEquals(date.atTime(19, 30), adjusted.isha)
    }

    @Test
    fun highLatitudeSummerFajrIsSaneAndOrdered() {
        // لندن صيفًا: زاوية -18 لا تتحقق، البديل سُبع الليل
        val t = PrayerCalc.times(
            LocalDate.of(2026, 6, 21), 51.5074, -0.1278, 1.0, 1, 90
        )
        assertTrue(t.fajr.isBefore(t.sunrise))
        assertTrue(t.sunrise.isBefore(t.dhuhr))
        assertTrue(t.dhuhr.isBefore(t.asr))
        assertTrue(t.asr.isBefore(t.maghrib))
        assertTrue(t.maghrib.isBefore(t.isha))
        // الفجر ليس قبل منتصف الليل السابق بساعات غير واقعية
        assertTrue(t.fajr.hour in 0..6)
    }

    @Test
    fun jazanTimesUnchangedByHighLatitudeFallback() {
        val t = PrayerCalc.times(
            LocalDate.of(2026, 12, 22), 17.0286, 43.0761, 3.0, 1, 90
        )
        assertEquals(5, t.fajr.hour)
        assertEquals(12, t.dhuhr.hour)
        assertTrue(t.fajr.isBefore(t.sunrise))
        assertTrue(t.asr.isBefore(t.maghrib))
    }
}
