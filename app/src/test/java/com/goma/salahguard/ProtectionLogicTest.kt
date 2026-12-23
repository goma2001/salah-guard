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

class ProtectionLogicTest {

    private val hour = 60L * 60 * 1000
    private val day = 24 * hour

    // ---------- تصنيف التخفيف ----------
    @Test
    fun weakeningClassification() {
        // تعطيل قفل صلاة تخفيف، تفعيله تشديد
        assertTrue(ProtectionLogic.lockChangeWeakens(old = true, new = false))
        assertFalse(ProtectionLogic.lockChangeWeakens(old = false, new = true))
        assertFalse(ProtectionLogic.lockChangeWeakens(old = true, new = true))
        // إزالة محظور تخفيف، إضافته تشديد
        assertTrue(ProtectionLogic.blockedChangeWeakens(wasBlocked = true, nowBlocked = false))
        assertFalse(ProtectionLogic.blockedChangeWeakens(wasBlocked = false, nowBlocked = true))
        // زيادة المهلة تخفيف، تقليلها تشديد
        assertTrue(ProtectionLogic.graceChangeWeakens(7, 8))
        assertFalse(ProtectionLogic.graceChangeWeakens(7, 6))
        assertFalse(ProtectionLogic.graceChangeWeakens(7, 7))
        // تقليل التنبيه تخفيف، زيادته تشديد
        assertTrue(ProtectionLogic.preChangeWeakens(10, 5))
        assertFalse(ProtectionLogic.preChangeWeakens(10, 15))
        // إيقاف منبه الإيقاظ والدوام الليلي ومسؤول الجهاز تخفيف
        assertTrue(ProtectionLogic.wakeChangeWeakens(old = true, new = false))
        assertFalse(ProtectionLogic.wakeChangeWeakens(old = false, new = true))
        assertTrue(ProtectionLogic.nightModeChangeWeakens(old = true, new = false))
        assertFalse(ProtectionLogic.nightModeChangeWeakens(old = false, new = true))
        assertTrue(ProtectionLogic.deviceAdminChangeWeakens(old = true, new = false))
        assertFalse(ProtectionLogic.deviceAdminChangeWeakens(old = false, new = true))
        // تأخير الوقت يدويًا تخفيف، تقديمه تشديد
        assertTrue(ProtectionLogic.offsetChangeWeakens(0, 5))
        assertFalse(ProtectionLogic.offsetChangeWeakens(5, 0))
    }

    // ---------- استحقاق المعلّق ----------
    @Test
    fun pendingDueAfter24Hours() {
        val startWall = 1_700_000_000_000L
        val startElapsed = 500_000L
        val wallDue = startWall + day
        val elapsedDue = startElapsed + day
        // قبل الموعد بساعة: غير مستحق
        assertFalse(
            ProtectionLogic.isDue(
                wallDue, elapsedDue, 3,
                startWall + 23 * hour, startElapsed + 23 * hour, 3
            )
        )
        // عند الموعد تمامًا: مستحق
        assertTrue(
            ProtectionLogic.isDue(
                wallDue, elapsedDue, 3,
                wallDue, elapsedDue, 3
            )
        )
        // المتبقي قبل الموعد بساعة = ساعة
        assertEquals(
            hour,
            ProtectionLogic.remainingMs(
                wallDue, elapsedDue, 3,
                startWall + 23 * hour, startElapsed + 23 * hour, 3
            )
        )
    }

    @Test
    fun pendingNotAcceleratedByClockJump() {
        val startWall = 1_700_000_000_000L
        val startElapsed = 500_000L
        val wallDue = startWall + day
        val elapsedDue = startElapsed + day
        // قُدّمت ساعة الحائط يومين بعد ساعة واحدة حقيقية: غير مستحق
        assertFalse(
            ProtectionLogic.isDue(
                wallDue, elapsedDue, 3,
                startWall + 2 * day, startElapsed + hour, 3
            )
        )
        assertEquals(
            23 * hour,
            ProtectionLogic.remainingMs(
                wallDue, elapsedDue, 3,
                startWall + 2 * day, startElapsed + hour, 3
            )
        )
        // أُخّرت ساعة الحائط: لا يستحق قبل موعدها ولو مرّ رتيبًا
        assertFalse(
            ProtectionLogic.isDue(
                wallDue, elapsedDue, 3,
                startWall + hour, startElapsed + 2 * day, 3
            )
        )
    }

    @Test
    fun pendingAfterRebootUsesWallClock() {
        val startWall = 1_700_000_000_000L
        val wallDue = startWall + day
        // إقلاع مختلف: لا مرساة رتيبة صالحة، ساعة الحائط تحكم
        assertTrue(
            ProtectionLogic.isDue(wallDue, 999_999_999L, 3, wallDue + hour, 10_000L, 4)
        )
        assertFalse(
            ProtectionLogic.isDue(wallDue, 0L, 3, wallDue - hour, 10_000L, 4)
        )
    }

    // ---------- لا تراجع ----------
    @Test
    fun noRetreatLifecycle() {
        val startWall = 1_700_000_000_000L
        val startElapsed = 1_000_000L
        val state = ProtectionLogic.NoRetreatState(
            startWall = startWall, startElapsed = startElapsed, bootAtStart = 7
        )
        // نشط في اليوم الأول واليوم العشرين
        assertTrue(
            ProtectionLogic.noRetreatActive(
                state, startWall + hour, startElapsed + hour, 7
            )
        )
        assertTrue(
            ProtectionLogic.noRetreatActive(
                state, startWall + 20 * day, startElapsed + 20 * day, 7
            )
        )
        assertFalse(
            ProtectionLogic.noRetreatExpired(
                state, startWall + 20 * day, startElapsed + 20 * day, 7
            )
        )
        // ينتهي تلقائيًا بعد 21 يومًا
        assertFalse(
            ProtectionLogic.noRetreatActive(
                state, startWall + 21 * day, startElapsed + 21 * day, 7
            )
        )
        assertTrue(
            ProtectionLogic.noRetreatExpired(
                state, startWall + 21 * day + hour, startElapsed + 21 * day + hour, 7
            )
        )
        // تقديم ساعة الحائط لا ينهيه مبكرًا
        assertTrue(
            ProtectionLogic.noRetreatActive(
                state, startWall + 30 * day, startElapsed + day, 7
            )
        )
        // المتبقي بعد يوم = 20 يومًا
        assertEquals(
            20 * day,
            ProtectionLogic.noRetreatRemainingMs(
                state, startWall + day, startElapsed + day, 7
            )
        )
        // حالة فارغة غير نشطة
        assertFalse(
            ProtectionLogic.noRetreatActive(
                ProtectionLogic.NoRetreatState(), startWall, startElapsed, 7
            )
        )
    }

    @Test
    fun noRetreatEarlyExitWaits24Hours() {
        val startWall = 1_700_000_000_000L
        val startElapsed = 1_000_000L
        val exitWall = startWall + 3 * day
        val exitElapsed = startElapsed + 3 * day
        val state = ProtectionLogic.NoRetreatState(
            startWall = startWall, startElapsed = startElapsed, bootAtStart = 7,
            exitRequestedWall = exitWall, exitRequestedElapsed = exitElapsed,
            bootAtExitRequest = 7
        )
        // قبل اكتمال الانتظار: لا إنهاء
        assertFalse(
            ProtectionLogic.noRetreatExitReady(
                state, exitWall + 23 * hour, exitElapsed + 23 * hour, 7
            )
        )
        // بعد 24 ساعة: يمكن الإنهاء
        assertTrue(
            ProtectionLogic.noRetreatExitReady(
                state, exitWall + day, exitElapsed + day, 7
            )
        )
        // تقديم الساعة لا يختصر الانتظار
        assertFalse(
            ProtectionLogic.noRetreatExitReady(
                state, exitWall + 2 * day, exitElapsed + hour, 7
            )
        )
        // بلا طلب إنهاء: غير جاهز أبدًا
        val noRequest = state.copy(exitRequestedWall = 0, exitRequestedElapsed = 0)
        assertFalse(
            ProtectionLogic.noRetreatExitReady(
                noRequest, exitWall + 10 * day, exitElapsed + 10 * day, 7
            )
        )
    }

    // ---------- خنق سجل التلاعب ----------
    @Test
    fun tamperLogThrottle() {
        val window = 5 * 60_000L
        val now = 1_700_000_000_000L
        // أول حدث يُسجَّل دائمًا
        assertTrue(ProtectionLogic.shouldLog(emptyMap(), "attempt:x", now, window))
        val last = mapOf("attempt:x" to now)
        // تكرار داخل النافذة يُخنق
        assertFalse(ProtectionLogic.shouldLog(last, "attempt:x", now + 60_000L, window))
        assertFalse(ProtectionLogic.shouldLog(last, "attempt:x", now + window - 1, window))
        // بعد النافذة يُسجَّل من جديد
        assertTrue(ProtectionLogic.shouldLog(last, "attempt:x", now + window, window))
        // مفتاح مختلف لا يتأثر
        assertTrue(ProtectionLogic.shouldLog(last, "attempt:y", now + 1000L, window))
    }

    @Test
    fun logCapKeepsNewest() {
        val lines = (1..250).map { "line$it" }
        val capped = ProtectionLogic.capLog(lines, 200)
        assertEquals(200, capped.size)
        assertEquals("line1", capped.first())
        assertEquals("line200", capped.last())
        assertEquals(3, ProtectionLogic.capLog(listOf("a", "b", "c"), 200).size)
    }
}
