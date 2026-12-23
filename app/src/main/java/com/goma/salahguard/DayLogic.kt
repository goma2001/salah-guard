/*
 * حارس الصلاة (Salah Guard)
 * Copyright (C) 2026 Goma Mohamed
 *
 * هذا البرنامج حر: يمكنك إعادة توزيعه وتعديله بموجب رخصة جنو العمومية
 * الإصدار 3 كما نشرتها مؤسسة البرمجيات الحرة. يُوزَّع دون أي ضمان.
 * النص الكامل في ملف LICENSE.
 */
package com.goma.salahguard

import java.time.LocalDate
import java.time.LocalDateTime

/**
 * منطق أول يوم وحالات الصلاة — نقي وقابل للاختبار دون أندرويد.
 *
 * القاعدة: صلاة مرّت جلستها قبل أول تشغيل/تفعيل للحارس لا تُحسب فائتة
 * ولا تدخل القضاء ولا تكسر السلسلة؛ حالتها محايدة «قبل التفعيل».
 * وإن اختار المستخدم جمع صلاة مع صلاة تانية، فجلسة الأولى المؤجلة
 * هي جلسة الثانية، فلا تظهر «فاتت» قبل انتهاء الجلسة المجمعة.
 * الافتراضي بلا جمع: كل صلاة بتوقيتها لوحدها.
 */
object DayLogic {

    /** دقائق بعد وقت الجلسة تُعدّ بعدها الصلاة فائتة إن لم تتم. */
    const val MISSED_AFTER_MINUTES = 45L

    enum class Status { DONE, BEFORE_ACTIVATION, ACTIVE, COMBINED, NO_LOCK, MISSED, DUE, UPCOMING }

    /** وقت جلسة الصلاة: المؤجلة بالجمع جلستها عند وقت الثانية. */
    fun sessionTime(
        prayer: Prayer, times: DayTimes, combine: Pair<Prayer, Prayer>?
    ): LocalDateTime =
        if (combine != null && prayer == combine.first) times.of(combine.second)
        else times.of(prayer)

    /** هل مرّت جلسة الصلاة قبل أول تفعيل للحارس؟ (يوم التثبيت الجزئي أو قبله) */
    fun isBeforeActivation(
        date: LocalDate,
        prayer: Prayer,
        times: DayTimes,
        combine: Pair<Prayer, Prayer>?,
        firstRun: LocalDateTime,
        done: Boolean
    ): Boolean {
        if (done) return false
        if (date.isBefore(firstRun.toLocalDate())) return true
        if (date.isAfter(firstRun.toLocalDate())) return false
        return sessionTime(prayer, times, combine).isBefore(firstRun)
    }

    /** الصلوات المحسوبة في يوم: ما لم يمرّ قبل التفعيل (أو تمّ فعلًا). */
    fun countedPrayers(
        date: LocalDate,
        times: DayTimes,
        combine: Pair<Prayer, Prayer>?,
        firstRun: LocalDateTime,
        done: (Prayer) -> Boolean
    ): List<Prayer> = Prayer.values().filter {
        !isBeforeActivation(date, it, times, combine, firstRun, done(it))
    }

    /** يوم كامل: كل صلواته المحسوبة تمت (وبينها صلاة محسوبة واحدة على الأقل). */
    fun isDayComplete(
        date: LocalDate,
        times: DayTimes,
        combine: Pair<Prayer, Prayer>?,
        firstRun: LocalDateTime,
        done: (Prayer) -> Boolean
    ): Boolean {
        val counted = countedPrayers(date, times, combine, firstRun, done)
        return counted.isNotEmpty() && counted.all { done(it) }
    }

    /** يوم محايد: لا صلوات محسوبة فيه أصلًا (ثُبّت بعد العشاء مثلًا) فلا يكسر سلسلة. */
    fun isNeutralDay(
        date: LocalDate,
        times: DayTimes,
        combine: Pair<Prayer, Prayer>?,
        firstRun: LocalDateTime,
        done: (Prayer) -> Boolean
    ): Boolean = countedPrayers(date, times, combine, firstRun, done).isEmpty()

    /** هل تُعدّ الصلاة فائتة للقضاء الآن؟ */
    fun isMissed(
        date: LocalDate,
        prayer: Prayer,
        times: DayTimes,
        combine: Pair<Prayer, Prayer>?,
        firstRun: LocalDateTime,
        done: Boolean,
        inActiveSession: Boolean,
        now: LocalDateTime
    ): Boolean {
        if (done || inActiveSession) return false
        if (isBeforeActivation(date, prayer, times, combine, firstRun, done)) return false
        if (date.isBefore(now.toLocalDate())) return true
        if (date.isAfter(now.toLocalDate())) return false
        return now.isAfter(sessionTime(prayer, times, combine).plusMinutes(MISSED_AFTER_MINUTES))
    }

    /** حالة صلاة اليوم لعرضها في شريط صلوات اليوم. */
    fun status(
        date: LocalDate,
        prayer: Prayer,
        times: DayTimes,
        combine: Pair<Prayer, Prayer>?,
        firstRun: LocalDateTime,
        done: Boolean,
        inActiveSession: Boolean,
        lockEnabled: Boolean,
        now: LocalDateTime
    ): Status {
        if (done) return Status.DONE
        if (isBeforeActivation(date, prayer, times, combine, firstRun, done)) {
            return Status.BEFORE_ACTIVATION
        }
        if (inActiveSession) return Status.ACTIVE
        val sessionAt = sessionTime(prayer, times, combine)
        // الصلاة المؤجلة بالجمع تبقى «مع الثانية» حتى تنتهي الجلسة المجمعة
        if (combine != null && prayer == combine.first &&
            !now.isAfter(sessionAt.plusMinutes(MISSED_AFTER_MINUTES))
        ) return Status.COMBINED
        if (!lockEnabled) return Status.NO_LOCK
        if (now.isAfter(sessionAt.plusMinutes(MISSED_AFTER_MINUTES))) return Status.MISSED
        if (!now.isBefore(sessionAt)) return Status.DUE
        return Status.UPCOMING
    }
}
