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
import java.time.YearMonth

/**
 * جمع صلاة مع صلاة تانية — استثناء اختياري يختاره المستخدم:
 * صلاة تُؤجَّل جلستها لتُصلّى مع صلاة لاحقة يحددها، بإيقاظ وقفل عند
 * الثانية فقط وجلسة واحدة بمؤقّت أطول وأذكار مرة واحدة.
 * الافتراضي لأي مستخدم جديد: كل صلاة بتوقيتها لوحدها، بلا جمع.
 */
object CombineLogic {

    /** زوج صالح: الثانية بعد الأولى في ترتيب اليوم. */
    fun isValidPair(from: Prayer, with: Prayer): Boolean = with.ordinal > from.ordinal

    /** مفتاح جلسة مجمعة مثل DHUHR+ASR؛ والمفتاح القديم DHUHR_ASR يُفهم أيضًا. */
    fun keyOf(from: Prayer, with: Prayer): String = "${from.name}+${with.name}"

    fun prayersOf(key: String): List<Prayer> = when {
        key == "TEST" -> emptyList()
        key == "DHUHR_ASR" -> listOf(Prayer.DHUHR, Prayer.ASR)
        "+" in key -> key.split("+").mapNotNull { name ->
            Prayer.values().firstOrNull { it.name == name }
        }
        else -> Prayer.values().filter { it.name == key }
    }

    fun isCombinedKey(key: String): Boolean = prayersOf(key).size > 1

    /** الصلاة الثانية في الجلسة (صاحبة التوقيت والإيقاظ والأذان). */
    fun secondPrayer(key: String): Prayer? = prayersOf(key).lastOrNull()

    fun titleOf(key: String): String = when (key) {
        "TEST" -> "تجربة القفل"
        else -> prayersOf(key).joinToString(" + ") { it.arabic }
            .ifBlank { "الصلاة" }
    }

    /** مؤقّت الجلسة المجمعة أطول: مجموع المؤقّتين ناقص دقيقتين (الظهر+العصر=12). */
    fun minPrayMinutes(key: String): Int {
        val prayers = prayersOf(key)
        return when {
            key == "TEST" -> 1
            prayers.isEmpty() -> 7
            prayers.size == 1 -> prayers[0].minPrayMinutes
            else -> (prayers.sumOf { it.minPrayMinutes } - 2)
                .coerceAtLeast(prayers.maxOf { it.minPrayMinutes } + 3)
        }
    }

    /**
     * جلسات اليوم بمفاتيحها وأوقاتها: بلا جمع خمس جلسات منفصلة،
     * وبالجمع تختفي جلسة الأولى وتظهر جلسة مجمعة عند وقت الثانية.
     */
    fun sessions(
        times: DayTimes,
        combine: Pair<Prayer, Prayer>?
    ): List<Pair<String, LocalDateTime>> {
        val list = mutableListOf<Pair<String, LocalDateTime>>()
        for (p in Prayer.values()) {
            when {
                combine != null && p == combine.first -> Unit // تُؤجَّل للثانية
                combine != null && p == combine.second ->
                    list.add(keyOf(combine.first, combine.second) to times.of(p))
                else -> list.add(p.name to times.of(p))
            }
        }
        return list.sortedBy { it.second }
    }

    /**
     * ترحيل الإعداد القديم: مستخدم موجود كان وضع الوردية الليلي عنده
     * مفعّلًا يبقى الظهر مع العصر كما هو دون إعادة ضبط؛ والمستخدم
     * الجديد يبدأ بلا جمع إطلاقًا.
     */
    fun migratedPair(
        existingInstall: Boolean,
        legacyNightMode: Boolean
    ): Pair<Prayer, Prayer>? =
        if (existingInstall && legacyNightMode) Prayer.DHUHR to Prayer.ASR else null
}

/** السنن التي تُتابع اختياريًا بجانب الفرائض، بلا قفل ولا إزعاج. */
enum class SunnahItem(val arabic: String, val rakaat: String) {
    FAJR_SUNNAH("سنة الفجر", "ركعتان قبل الفجر"),
    DUHA("صلاة الضحى", "ركعتان على الأقل"),
    DHUHR_BEFORE("سنة الظهر القبلية", "أربع ركعات"),
    DHUHR_AFTER("سنة الظهر البعدية", "ركعتان"),
    MAGHRIB_AFTER("سنة المغرب", "ركعتان بعد المغرب"),
    ISHA_AFTER("سنة العشاء", "ركعتان بعد العشاء"),
    WITR("الوتر", "ركعة على الأقل")
}

/**
 * منطق وضع التركيز النقي: جدول أيام وساعات قد يعبر منتصف الليل،
 * وتصنيف تخفيف الجدول (تقصير النافذة أو حذف يوم أو الإيقاف تخفيف
 * مؤجل 24 ساعة، والتوسيع تشديد فوري).
 */
object FocusLogic {

    /** هل الجدول يعمل في هذه اللحظة؟ نهاية قبل البداية تعني عبور منتصف الليل. */
    fun scheduleActive(
        days: Set<Int>, startMinute: Int, endMinute: Int, now: LocalDateTime
    ): Boolean {
        if (days.isEmpty() || startMinute == endMinute) return false
        val minute = now.hour * 60 + now.minute
        val today = now.dayOfWeek.value
        return if (startMinute < endMinute) {
            today in days && minute in startMinute until endMinute
        } else {
            // نافذة تعبر منتصف الليل: مساء يوم مختار أو فجر اليوم التالي له
            val yesterday = now.minusDays(1).dayOfWeek.value
            (today in days && minute >= startMinute) ||
                (yesterday in days && minute < endMinute)
        }
    }

    /** طول النافذة اليومية بالدقائق. */
    fun windowMinutes(startMinute: Int, endMinute: Int): Int =
        Math.floorMod(endMinute - startMinute, 1440)

    /**
     * هل الجدول الجديد أضعف من القديم؟ حذف يوم، أو تقصير النافذة،
     * أو تأخير البداية/تقديم النهاية بما ينقص التغطية.
     */
    fun scheduleWeakens(
        oldDays: Set<Int>, oldStart: Int, oldEnd: Int,
        newDays: Set<Int>, newStart: Int, newEnd: Int
    ): Boolean {
        if (!(oldDays - newDays).isEmpty()) return true
        if (windowMinutes(newStart, newEnd) < windowMinutes(oldStart, oldEnd)) return true
        // نفس الطول لكن مزاحة بحيث تخرج ساعات كانت مغطاة
        val oldCovered = coveredMinutes(oldStart, oldEnd)
        val newCovered = coveredMinutes(newStart, newEnd)
        return !(oldCovered - newCovered).isEmpty()
    }

    private fun coveredMinutes(startMinute: Int, endMinute: Int): Set<Int> {
        val out = mutableSetOf<Int>()
        var m = startMinute
        var guard = 0
        while (m != endMinute && guard < 1440) {
            out.add(m)
            m = (m + 1) % 1440
            guard++
        }
        return out
    }

    fun encode(days: Set<Int>, startMinute: Int, endMinute: Int): String =
        "${days.sorted().joinToString(".")}|$startMinute|$endMinute"

    fun decode(encoded: String): Triple<Set<Int>, Int, Int>? {
        val parts = encoded.split("|")
        if (parts.size != 3) return null
        val days = parts[0].split(".").mapNotNull { it.toIntOrNull() }
            .filter { it in 1..7 }.toSet()
        val start = parts[1].toIntOrNull()?.takeIf { it in 0..1439 } ?: return null
        val end = parts[2].toIntOrNull()?.takeIf { it in 0..1439 } ?: return null
        if (days.isEmpty()) return null
        return Triple(days, start, end)
    }
}

/** إحصائيات الالتزام النقية: سلاسل ونسب شهرية ونسب كل صلاة. */
object StatsLogic {

    /** أطول سلسلة أيام كاملة متتالية في مجموعة أيام. */
    fun longestStreak(completeDays: Set<LocalDate>): Int {
        var best = 0
        for (day in completeDays) {
            if (day.minusDays(1) in completeDays) continue
            var len = 0
            var cursor = day
            while (cursor in completeDays) {
                len++
                cursor = cursor.plusDays(1)
            }
            if (len > best) best = len
        }
        return best
    }

    /**
     * نسبة إتمام كل شهر من آخر [months] شهرًا:
     * (الشهر، تم، محسوب) — المحسوب صفر يعني لا بيانات.
     */
    fun monthlyRatios(
        today: LocalDate,
        months: Int,
        doneCount: (LocalDate) -> Int,
        countedCount: (LocalDate) -> Int
    ): List<Triple<YearMonth, Int, Int>> {
        val out = mutableListOf<Triple<YearMonth, Int, Int>>()
        var ym = YearMonth.from(today).minusMonths((months - 1).toLong())
        repeat(months) {
            var done = 0
            var counted = 0
            var day = ym.atDay(1)
            val last = minOf(ym.atEndOfMonth(), today)
            while (!day.isAfter(last)) {
                done += doneCount(day)
                counted += countedCount(day)
                day = day.plusDays(1)
            }
            out.add(Triple(ym, done, counted))
            ym = ym.plusMonths(1)
        }
        return out
    }

    /** نسبة كل صلاة: (الصلاة، تم، مستحق محسوب) عبر نطاق أيام. */
    fun prayerRates(
        from: LocalDate,
        to: LocalDate,
        isDone: (LocalDate, Prayer) -> Boolean,
        isCountedDue: (LocalDate, Prayer) -> Boolean
    ): List<Triple<Prayer, Int, Int>> =
        Prayer.values().map { p ->
            var done = 0
            var due = 0
            var day = from
            while (!day.isAfter(to)) {
                if (isCountedDue(day, p)) {
                    due++
                    if (isDone(day, p)) done++
                }
                day = day.plusDays(1)
            }
            Triple(p, done, due)
        }
}

/** منطق رمضان النقي: أيام الشهر الهجري وليالي العشر الأواخر. */
object RamadanLogic {

    fun hijriDay(date: LocalDate): Int =
        Hijri.hijrah(date).get(java.time.temporal.ChronoField.DAY_OF_MONTH)

    fun hijriMonth(date: LocalDate): Int =
        Hijri.hijrah(date).get(java.time.temporal.ChronoField.MONTH_OF_YEAR)

    fun isLastTen(date: LocalDate): Boolean =
        Hijri.isRamadan(date) && hijriDay(date) >= 21

    fun isOddLastTenNight(date: LocalDate): Boolean =
        isLastTen(date) && hijriDay(date) % 2 == 1

    /** أول يوم في رمضان الحالي أو القادم (بحث أمامي حتى 400 يوم). */
    fun ramadanStart(from: LocalDate): LocalDate {
        var day = from
        // إن كنا داخل رمضان ارجع لأوله
        if (Hijri.isRamadan(day)) {
            while (Hijri.isRamadan(day.minusDays(1))) day = day.minusDays(1)
            return day
        }
        repeat(400) {
            day = day.plusDays(1)
            if (Hijri.isRamadan(day) && hijriDay(day) == 1) return day
        }
        return from
    }

    /** أيام رمضان الحالي/القادم كلها (29 أو 30 يومًا). */
    fun ramadanDays(from: LocalDate): List<LocalDate> {
        val start = ramadanStart(from)
        val out = mutableListOf<LocalDate>()
        var day = start
        while (Hijri.isRamadan(day) && out.size < 30) {
            out.add(day)
            day = day.plusDays(1)
        }
        return out
    }
}
