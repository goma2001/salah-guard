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
import java.time.chrono.HijrahDate

/** التاريخ الهجري بتقويم أم القرى (java.time) ووضع رمضان وذكر اليوم. */
object Hijri {

    val MONTHS = listOf(
        "محرم", "صفر", "ربيع الأول", "ربيع الآخر", "جمادى الأولى", "جمادى الآخرة",
        "رجب", "شعبان", "رمضان", "شوال", "ذو القعدة", "ذو الحجة"
    )

    fun hijrah(date: LocalDate): HijrahDate = HijrahDate.from(date)

    fun format(date: LocalDate): String {
        val h = hijrah(date)
        return "${h.get(java.time.temporal.ChronoField.DAY_OF_MONTH)} " +
            "${MONTHS[h.get(java.time.temporal.ChronoField.MONTH_OF_YEAR) - 1]} " +
            "${h.get(java.time.temporal.ChronoField.YEAR)} هـ"
    }

    fun isRamadan(date: LocalDate): Boolean =
        hijrah(date).get(java.time.temporal.ChronoField.MONTH_OF_YEAR) == 9

    /** دعاء/ذكر اليوم: يتبدل يوميًا بثبات من مجموعة نصوص معروفة قصيرة. */
    fun dailyDua(date: LocalDate): Pair<String, String> {
        val idx = Math.floorMod(date.toEpochDay(), AdhkarData.DAILY_DUAS.size.toLong()).toInt()
        return AdhkarData.DAILY_DUAS[idx]
    }
}
