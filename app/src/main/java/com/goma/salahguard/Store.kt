/*
 * حارس الصلاة (Salah Guard)
 * Copyright (C) 2026 Goma Mohamed
 *
 * هذا البرنامج حر: يمكنك إعادة توزيعه وتعديله بموجب رخصة جنو العمومية
 * الإصدار 3 كما نشرتها مؤسسة البرمجيات الحرة. يُوزَّع دون أي ضمان.
 * النص الكامل في ملف LICENSE.
 */
package com.goma.salahguard

import android.content.Context
import android.content.SharedPreferences
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

enum class Phase { GRACE, STRICT, PRAYING, ADHKAR, TEST }

/** جلسة قفل واحدة: صلاة مفردة، أو الظهر+العصر مدمجة، أو تجربة. */
data class Session(
    val dateKey: String,
    val prayerKey: String, // FAJR..ISHA أو مجمعة مثل DHUHR+ASR أو TEST
    val phase: Phase,
    val adhanAt: Long,
    val graceEndAt: Long,
    val prayEndAt: Long,
    val adhkarIndex: Int,
    val adhkarCount: Int,
    val emergencyUntil: Long,
    val emergencyWaitEndAt: Long,
    val testEndAt: Long,
    // مراسي رتيبة (elapsedRealtime) لنفس المواعيد + رقم الإقلاع:
    // تغيير ساعة الحائط لا يقصّر مؤقتات الجلسة داخل نفس الإقلاع.
    val graceEndElapsed: Long = 0,
    val prayEndElapsed: Long = 0,
    val emergencyUntilElapsed: Long = 0,
    val emergencyWaitEndElapsed: Long = 0,
    val testEndElapsed: Long = 0,
    val bootCount: Int = -1
) {
    val isTest: Boolean get() = prayerKey == "TEST"
    val title: String get() = CombineLogic.titleOf(prayerKey)
    val prayers: List<Prayer> get() = CombineLogic.prayersOf(prayerKey)
    val minPrayMinutes: Int get() = CombineLogic.minPrayMinutes(prayerKey)
    fun emergencyActive(now: Long = System.currentTimeMillis()) = emergencyUntil > now
}

data class City(val name: String, val lat: Double, val lng: Double)

object Store {
    private const val PREFS = "salah_guard"

    val CITIES = listOf(
        City("جازان (موقعك)", 17.0286, 43.0761),
        City("جازان المدينة", 16.8892, 42.5511),
        City("مكة المكرمة", 21.4225, 39.8262),
        City("المدينة المنورة", 24.4672, 39.6111),
        City("الرياض", 24.7136, 46.6753),
        City("جدة", 21.4858, 39.1925),
        City("الدمام", 26.4207, 50.0888),
        City("أبها", 18.2164, 42.5053),
        City("تبوك", 28.3838, 36.5662),
        City("القاهرة", 30.0444, 31.2357),
        City("الإسكندرية", 31.2001, 29.9187)
    )

    /** تطبيقات مقترحة للحظر افتراضيًا إن كانت مثبتة. */
    val SUGGESTED_BLOCKED = setOf(
        "com.facebook.katana", "com.facebook.lite",
        "com.google.android.youtube",
        "com.zhiliaoapp.musically", "com.ss.android.ugc.trill",
        "com.instagram.android",
        "com.twitter.android",
        "com.snapchat.android",
        "com.whatsapp", "com.whatsapp.w4b",
        "org.telegram.messenger",
        "com.netflix.mediaclient",
        "com.tencent.ig", "com.pubg.krmobile", "com.dts.freefireth",
        "com.activision.callofduty.shooter", "com.supercell.clashofclans",
        "com.king.candycrushsaga", "com.roblox.client"
    )

    fun prefs(ctx: Context): SharedPreferences =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // ---------- الإعدادات ----------
    fun getLat(ctx: Context) = prefs(ctx).getFloat("lat", 17.0286f).toDouble()
    fun getLng(ctx: Context) = prefs(ctx).getFloat("lng", 43.0761f).toDouble()
    fun getCityName(ctx: Context): String = prefs(ctx).getString("city", "جازان (موقعك)") ?: "جازان (موقعك)"
    fun setLocation(ctx: Context, name: String, lat: Double, lng: Double) {
        prefs(ctx).edit().putString("city", name)
            .putFloat("lat", lat.toFloat()).putFloat("lng", lng.toFloat()).commit()
    }

    fun asrFactor(ctx: Context) = prefs(ctx).getInt("asr_factor", 1)
    fun setAsrFactor(ctx: Context, v: Int) = prefs(ctx).edit().putInt("asr_factor", v).commit()

    /** طريقة حساب المواقيت؛ الافتراضية أم القرى كما كانت دائمًا. */
    fun calcMethod(ctx: Context): CalcMethod =
        CalcMethod.fromName(prefs(ctx).getString("calc_method", null))
    fun setCalcMethod(ctx: Context, m: CalcMethod) =
        prefs(ctx).edit().putString("calc_method", m.name).commit()

    /**
     * جمع صلاة مع صلاة تانية — استثناء اختياري.
     * الافتراضي لأي مستخدم جديد: بلا جمع، كل صلاة بتوقيتها لوحدها.
     * من كان عنده وضع الوردية الليلي القديم مفعّلًا قبل هذا الإصدار
     * يبقى الظهر مع العصر عنده كما هو دون أن يعيد ضبطه (ترحيل مرة واحدة).
     */
    fun combinePair(ctx: Context): Pair<Prayer, Prayer>? {
        val p = prefs(ctx)
        if (!p.getBoolean("combine_migrated", false)) {
            val storedVersion = p.getInt("last_version_code", 0)
            val existingInstall = p.contains("first_date") &&
                (storedVersion in 0..6)
            val migrated = CombineLogic.migratedPair(
                existingInstall, p.getBoolean("night_mode", true)
            )
            val e = p.edit().putBoolean("combine_migrated", true)
            if (migrated != null) {
                e.putString("combine_from", migrated.first.name)
                    .putString("combine_with", migrated.second.name)
            }
            e.commit()
        }
        val from = Prayer.values().firstOrNull {
            it.name == p.getString("combine_from", null)
        } ?: return null
        val with = Prayer.values().firstOrNull {
            it.name == p.getString("combine_with", null)
        } ?: return null
        return if (CombineLogic.isValidPair(from, with)) from to with else null
    }

    fun setCombinePair(ctx: Context, pair: Pair<Prayer, Prayer>?) {
        val e = prefs(ctx).edit().putBoolean("combine_migrated", true)
        if (pair == null) {
            e.remove("combine_from").remove("combine_with")
        } else {
            e.putString("combine_from", pair.first.name)
                .putString("combine_with", pair.second.name)
        }
        // مزامنة المفتاح القديم لتوافق النسخ الاحتياطية القديمة
        e.putBoolean(
            "night_mode",
            pair != null && pair.first == Prayer.DHUHR && pair.second == Prayer.ASR
        )
        e.commit()
    }

    fun graceMinutes(ctx: Context) = prefs(ctx).getInt("grace_min", 7)
    fun setGraceMinutes(ctx: Context, v: Int) =
        prefs(ctx).edit().putInt("grace_min", v.coerceIn(1, 30)).commit()

    fun blockedApps(ctx: Context): Set<String> =
        prefs(ctx).getStringSet("blocked", null) ?: SUGGESTED_BLOCKED

    fun setBlockedApps(ctx: Context, apps: Set<String>) =
        prefs(ctx).edit().putStringSet("blocked", apps).commit()

    fun firstDate(ctx: Context): LocalDate {
        val p = prefs(ctx)
        var s = p.getString("first_date", null)
        if (s == null) {
            s = LocalDate.now().toString()
            p.edit().putString("first_date", s)
                .putString("challenge_start", s)
                .putLong("first_run_at", System.currentTimeMillis()).commit()
        } else if (!p.contains("first_run_at")) {
            // ترقية من نسخة لم تسجّل لحظة أول تشغيل: إن كان أول يوم هو اليوم
            // فاللحظة هي الآن (صلوات اليوم السابقة قبل التفعيل)، وإن كان في
            // الماضي فاليوم الأول كله جزئي محايد لا يُحسب ضد المستخدم.
            val first = LocalDate.parse(s)
            val at = if (first == LocalDate.now()) System.currentTimeMillis()
            else first.atTime(23, 59, 59)
                .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            p.edit().putLong("first_run_at", at).commit()
        }
        return try {
            val parsed = LocalDate.parse(s)
            when {
                parsed.isAfter(LocalDate.now()) -> LocalDate.now()
                parsed.isBefore(LocalDate.of(2020, 1, 1)) -> LocalDate.of(2020, 1, 1)
                else -> parsed
            }
        } catch (e: Exception) {
            val today = LocalDate.now()
            p.edit().putString("first_date", today.toString()).commit()
            today
        }
    }

    /** لحظة أول تشغيل/تفعيل للحارس — ما قبلها لا يُحسب فائتًا أبدًا. */
    fun firstRunAt(ctx: Context): LocalDateTime {
        firstDate(ctx)
        val millis = prefs(ctx).getLong("first_run_at", System.currentTimeMillis())
        return LocalDateTime.ofInstant(
            java.time.Instant.ofEpochMilli(millis), ZoneId.systemDefault()
        )
    }

    fun challengeStart(ctx: Context): LocalDate {
        firstDate(ctx)
        return try {
            LocalDate.parse(prefs(ctx).getString("challenge_start", LocalDate.now().toString()))
        } catch (e: Exception) {
            LocalDate.now()
        }
    }

    fun resetChallenge(ctx: Context) =
        prefs(ctx).edit().putString("challenge_start", LocalDate.now().toString()).commit()

    // ---------- المواقيت ----------
    fun tzOffsetHours(date: LocalDate): Double {
        val zone = ZoneId.systemDefault()
        val offset = zone.rules.getOffset(date.atTime(12, 0))
        return offset.totalSeconds / 3600.0
    }

    fun dayTimes(ctx: Context, date: LocalDate): DayTimes {
        // وضع رمضان التلقائي: عشاء الفاصل الثابت (أم القرى وقطر) 120 دقيقة
        val method = calcMethod(ctx)
        val ishaMin = if (Hijri.isRamadan(date)) 120 else (method.ishaMinutes ?: 90)
        val noonOffset = tzOffsetHours(date)
        val base = PrayerCalc.times(
            date, getLat(ctx), getLng(ctx), noonOffset, asrFactor(ctx), ishaMin, method
        )
        // يوم انتقال التوقيت الصيفي: إزاحة كل صلاة بفرق إزاحة منطقتها عن الظهر
        val zone = ZoneId.systemDefault()
        val dstAdjusted = PrayerCalc.adjustForZoneOffsets(base, noonOffset) { dt ->
            zone.rules.getOffset(dt).totalSeconds / 3600.0
        }
        return PrayerCalc.applyOffsets(
            dstAdjusted, Prayer.values().associateWith { offsetMinutes(ctx, it) }
        )
    }

    /** جلسات اليوم: كل صلاة لوحدها، أو جلسة مجمعة إن اختار المستخدم الجمع. */
    fun sessionsFor(ctx: Context, date: LocalDate): List<Pair<String, LocalDateTime>> =
        CombineLogic.sessions(dayTimes(ctx, date), combinePair(ctx))

    fun sessionTitle(key: String): String = CombineLogic.titleOf(key)

    // ---------- الجلسة الحالية (آلة الحالات المحفوظة) ----------
    fun session(ctx: Context): Session? {
        val p = prefs(ctx)
        if (!p.getBoolean("s_active", false)) return null
        return Session(
            dateKey = p.getString("s_date", LocalDate.now().toString()) ?: LocalDate.now().toString(),
            prayerKey = p.getString("s_prayer", "FAJR") ?: "FAJR",
            phase = try {
                Phase.valueOf(p.getString("s_phase", "GRACE") ?: "GRACE")
            } catch (e: Exception) { Phase.GRACE },
            adhanAt = p.getLong("s_adhan", 0),
            graceEndAt = p.getLong("s_grace_end", 0),
            prayEndAt = p.getLong("s_pray_end", 0),
            adhkarIndex = p.getInt("s_adhkar_idx", 0),
            adhkarCount = p.getInt("s_adhkar_count", 0),
            emergencyUntil = p.getLong("s_emergency_until", 0),
            emergencyWaitEndAt = p.getLong("s_emergency_wait_end", 0),
            testEndAt = p.getLong("s_test_end", 0),
            graceEndElapsed = p.getLong("s_grace_el", 0),
            prayEndElapsed = p.getLong("s_pray_el", 0),
            emergencyUntilElapsed = p.getLong("s_emergency_until_el", 0),
            emergencyWaitEndElapsed = p.getLong("s_emergency_wait_el", 0),
            testEndElapsed = p.getLong("s_test_el", 0),
            bootCount = p.getInt("s_boot", -1)
        )
    }

    fun saveSession(ctx: Context, s: Session?) {
        val e = prefs(ctx).edit()
        if (s == null) {
            e.putBoolean("s_active", false)
        } else {
            e.putBoolean("s_active", true)
                .putString("s_date", s.dateKey)
                .putString("s_prayer", s.prayerKey)
                .putString("s_phase", s.phase.name)
                .putLong("s_adhan", s.adhanAt)
                .putLong("s_grace_end", s.graceEndAt)
                .putLong("s_pray_end", s.prayEndAt)
                .putInt("s_adhkar_idx", s.adhkarIndex)
                .putInt("s_adhkar_count", s.adhkarCount)
                .putLong("s_emergency_until", s.emergencyUntil)
                .putLong("s_emergency_wait_end", s.emergencyWaitEndAt)
                .putLong("s_test_end", s.testEndAt)
                .putLong("s_grace_el", s.graceEndElapsed)
                .putLong("s_pray_el", s.prayEndElapsed)
                .putLong("s_emergency_until_el", s.emergencyUntilElapsed)
                .putLong("s_emergency_wait_el", s.emergencyWaitEndElapsed)
                .putLong("s_test_el", s.testEndElapsed)
                .putInt("s_boot", s.bootCount)
        }
        e.commit()
    }

    fun startSession(ctx: Context, dateKey: String, prayerKey: String, adhanAt: Long): Session {
        val now = System.currentTimeMillis()
        val s = Protection.stampNewSession(
            ctx,
            Session(
                dateKey = dateKey, prayerKey = prayerKey, phase = Phase.GRACE,
                adhanAt = adhanAt,
                graceEndAt = now + graceMinutes(ctx) * 60_000L,
                prayEndAt = 0, adhkarIndex = 0, adhkarCount = 0,
                emergencyUntil = 0, emergencyWaitEndAt = 0, testEndAt = 0
            )
        )
        saveSession(ctx, s)
        return s
    }

    // ---------- جلسات منتظرة (صلاة دخلت أثناء جلسة سابقة) ----------
    data class QueuedSession(val prayerKey: String, val dateKey: String, val adhanAt: Long)

    fun queuedSessions(ctx: Context): List<QueuedSession> {
        val raw = prefs(ctx).getString("queued_sessions", "") ?: ""
        return raw.split("\n").mapNotNull { line ->
            val parts = line.split("|")
            if (parts.size != 3) null
            else QueuedSession(parts[0], parts[1], parts[2].toLongOrNull() ?: return@mapNotNull null)
        }
    }

    fun queueSession(ctx: Context, prayerKey: String, dateKey: String, adhanAt: Long) {
        val existing = queuedSessions(ctx)
        if (existing.any { it.prayerKey == prayerKey && it.dateKey == dateKey }) return
        val updated = (existing + QueuedSession(prayerKey, dateKey, adhanAt))
            .sortedBy { it.adhanAt }.takeLast(5)
        prefs(ctx).edit().putString(
            "queued_sessions",
            updated.joinToString("\n") { "${it.prayerKey}|${it.dateKey}|${it.adhanAt}" }
        ).commit()
    }

    fun removeQueued(ctx: Context, q: QueuedSession) {
        val updated = queuedSessions(ctx).filterNot {
            it.prayerKey == q.prayerKey && it.dateKey == q.dateKey
        }
        prefs(ctx).edit().putString(
            "queued_sessions",
            updated.joinToString("\n") { "${it.prayerKey}|${it.dateKey}|${it.adhanAt}" }
        ).commit()
    }

    // ---------- سجل الإتمام ----------
    private fun recordKey(date: LocalDate, p: Prayer) = "$date:${p.name}"

    fun completedSet(ctx: Context): Set<String> =
        prefs(ctx).getStringSet("completed", emptySet()) ?: emptySet()

    fun isDone(ctx: Context, date: LocalDate, p: Prayer): Boolean =
        recordKey(date, p) in completedSet(ctx)

    fun markDone(ctx: Context, date: LocalDate, prayers: List<Prayer>) {
        val set = completedSet(ctx).toMutableSet()
        prayers.forEach { set.add(recordKey(date, it)) }
        prefs(ctx).edit().putStringSet("completed", set).commit()
    }

    /** الصلوات المحسوبة في يوم (ما مرّ قبل التفعيل مستبعد). */
    fun countedPrayers(ctx: Context, date: LocalDate): List<Prayer> =
        DayLogic.countedPrayers(
            date, dayTimes(ctx, date), combinePair(ctx), firstRunAt(ctx)
        ) { isDone(ctx, date, it) }

    fun countedCount(ctx: Context, date: LocalDate): Int = countedPrayers(ctx, date).size

    /** المحسوبة التي حان وقتها فعلًا (لمقام تقارير الأسبوع لا كل اليوم). */
    fun dueCountedCount(ctx: Context, date: LocalDate): Int {
        val times = dayTimes(ctx, date)
        val now = LocalDateTime.now()
        return countedPrayers(ctx, date).count { p ->
            isDone(ctx, date, p) ||
                !DayLogic.sessionTime(p, times, combinePair(ctx)).isAfter(now)
        }
    }

    fun isBeforeActivation(ctx: Context, date: LocalDate, p: Prayer): Boolean =
        DayLogic.isBeforeActivation(
            date, p, dayTimes(ctx, date), combinePair(ctx), firstRunAt(ctx),
            isDone(ctx, date, p)
        )

    /** يوم كامل: كل صلواته المحسوبة تمت (يوم التثبيت الجزئي لا يُعاقَب). */
    fun dayComplete(ctx: Context, date: LocalDate): Boolean =
        DayLogic.isDayComplete(
            date, dayTimes(ctx, date), combinePair(ctx), firstRunAt(ctx)
        ) { isDone(ctx, date, it) }

    fun dayDoneCount(ctx: Context, date: LocalDate): Int =
        Prayer.values().count { isDone(ctx, date, it) }

    /**
     * سلسلة الأيام الكاملة المتتالية حتى اليوم أو أمس.
     * اليوم المحايد (لا صلوات محسوبة، كيوم تثبيت بعد العشاء) يُتخطى
     * دون أن يكسر السلسلة أو يزيدها.
     */
    fun streak(ctx: Context): Int {
        val first = firstDate(ctx)
        var day = LocalDate.now()
        if (!dayComplete(ctx, day)) day = day.minusDays(1)
        var n = 0
        var guard = 0
        while (!day.isBefore(first) && guard < 4000) {
            guard++
            when {
                dayComplete(ctx, day) -> { n++; day = day.minusDays(1) }
                DayLogic.isNeutralDay(
                    day, dayTimes(ctx, day), combinePair(ctx), firstRunAt(ctx)
                ) { isDone(ctx, day, it) } -> day = day.minusDays(1)
                else -> break
            }
        }
        return n
    }

    /**
     * صلوات فائتة للقضاء: من أول تفعيل حتى الآن، عدا جلسة جارية.
     * ما مرّ قبل أول تشغيل لا يدخل القضاء أبدًا.
     */
    fun qadaList(ctx: Context): List<Pair<LocalDate, Prayer>> {
        val out = mutableListOf<Pair<LocalDate, Prayer>>()
        val today = LocalDate.now()
        val now = LocalDateTime.now()
        val active = session(ctx)
        val firstRun = firstRunAt(ctx)
        var day = maxOf(firstDate(ctx), today.minusYears(5))
        while (!day.isAfter(today)) {
            // أيام الماضي كاملة: لا حاجة لحساب مواقيتها إلا يوم التفعيل
            val t = if (day == today || day == firstRun.toLocalDate()) {
                dayTimes(ctx, day)
            } else {
                // مواقيت صورية؛ isMissed يحسم الماضي بالتاريخ وحده
                DayTimes(
                    day, day.atTime(5, 0), day.atTime(6, 30), day.atTime(12, 0),
                    day.atTime(15, 0), day.atTime(18, 0), day.atTime(19, 30)
                )
            }
            for (p in Prayer.values()) {
                val inActive = active != null && active.dateKey == day.toString() &&
                    p in active.prayers
                if (DayLogic.isMissed(
                        day, p, t, combinePair(ctx), firstRun,
                        isDone(ctx, day, p), inActive, now
                    )
                ) out.add(day to p)
            }
            day = day.plusDays(1)
        }
        return out
    }

    // ---------- خروج الطوارئ ----------
    fun emergencyUsedToday(ctx: Context): Boolean =
        prefs(ctx).getString("emergency_used_date", null) == LocalDate.now().toString()

    fun markEmergencyUsed(ctx: Context, reason: String) {
        val p = prefs(ctx)
        val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
        val entry = "${LocalDateTime.now().format(fmt)} — $reason"
        val log = (p.getString("emergency_log", "") ?: "")
        p.edit()
            .putString("emergency_used_date", LocalDate.now().toString())
            .putString(
                "emergency_log",
                (listOf(entry) + log.split("\n").filter { it.isNotBlank() })
                    .take(50).joinToString("\n")
            )
            .commit()
    }

    fun emergencyLog(ctx: Context): List<String> =
        (prefs(ctx).getString("emergency_log", "") ?: "")
            .split("\n").filter { it.isNotBlank() }

    // ---------- السبحة اليومية ----------
    fun tasbihTotalToday(ctx: Context): Int {
        val p = prefs(ctx)
        return if (p.getString("tasbih_date", null) == LocalDate.now().toString())
            p.getInt("tasbih_total", 0) else 0
    }

    fun addTasbih(ctx: Context) {
        val total = tasbihTotalToday(ctx) + 1
        prefs(ctx).edit()
            .putString("tasbih_date", LocalDate.now().toString())
            .putInt("tasbih_total", total).commit()
    }

    // ---------- المظهر ----------
    fun themeMode(ctx: Context): String = prefs(ctx).getString("theme_mode", "EMERALD") ?: "EMERALD"
    fun setThemeMode(ctx: Context, v: String) = prefs(ctx).edit().putString("theme_mode", v).commit()

    /** حجم خط داخل التطبيق: 1.0 عادي، 1.18 كبير. */
    fun fontScale(ctx: Context): Float = prefs(ctx).getFloat("font_scale", 1.0f)
    fun setFontScale(ctx: Context, v: Float) = prefs(ctx).edit().putFloat("font_scale", v).commit()

    // ---------- إعدادات كل صلاة ----------
    fun lockEnabled(ctx: Context, p: Prayer): Boolean =
        prefs(ctx).getBoolean("lock_${p.name}", true)
    fun setLockEnabled(ctx: Context, p: Prayer, v: Boolean) =
        prefs(ctx).edit().putBoolean("lock_${p.name}", v).commit()

    /** القفل مفعّل لجلسة (المجمعة: يكفي تفعيل إحدى الصلاتين). */
    fun sessionLockEnabled(ctx: Context, key: String): Boolean =
        key == "TEST" || CombineLogic.prayersOf(key).any { lockEnabled(ctx, it) }

    fun preMinutes(ctx: Context, p: Prayer): Int =
        prefs(ctx).getInt("pre_${p.name}", 10).coerceIn(0, 60)
    fun setPreMinutes(ctx: Context, p: Prayer, v: Int) =
        prefs(ctx).edit().putInt("pre_${p.name}", v.coerceIn(0, 60)).commit()
    fun sessionPreMinutes(ctx: Context, key: String): Int =
        CombineLogic.secondPrayer(key)?.let { preMinutes(ctx, it) } ?: 0

    fun offsetMinutes(ctx: Context, p: Prayer): Int =
        prefs(ctx).getInt("offset_${p.name}", 0).coerceIn(-30, 30)
    fun setOffsetMinutes(ctx: Context, p: Prayer, v: Int) =
        prefs(ctx).edit().putInt("offset_${p.name}", v.coerceIn(-30, 30)).commit()

    // ---------- المنبهات والتذكيرات ----------
    fun wakeAlarm(ctx: Context): Boolean = prefs(ctx).getBoolean("wake_alarm", true)
    fun setWakeAlarm(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean("wake_alarm", v).commit()

    fun wakePending(ctx: Context): Boolean = prefs(ctx).getBoolean("wake_pending", false)
    fun setWakePending(ctx: Context, v: Boolean) {
        val e = prefs(ctx).edit().putBoolean("wake_pending", v)
        if (v) {
            e.putLong("wake_started", System.currentTimeMillis())
            e.putLong("wake_started_elapsed", Protection.elapsedNow())
            e.putInt("wake_boot", Protection.bootCount(ctx))
        }
        e.commit()
    }
    fun wakeStartedAt(ctx: Context): Long = prefs(ctx).getLong("wake_started", 0)

    /** مدة عمل منبّه الإيقاظ بالساعة الرتيبة داخل نفس الإقلاع. */
    fun wakeElapsedMs(ctx: Context): Long {
        val p = prefs(ctx)
        val startedElapsed = p.getLong("wake_started_elapsed", 0)
        if (startedElapsed > 0 && p.getInt("wake_boot", -1) == Protection.bootCount(ctx)) {
            return (Protection.elapsedNow() - startedElapsed).coerceAtLeast(0)
        }
        val startedWall = wakeStartedAt(ctx)
        return if (startedWall > 0) {
            (System.currentTimeMillis() - startedWall).coerceAtLeast(0)
        } else 0
    }

    fun taraweehReminder(ctx: Context): Boolean = prefs(ctx).getBoolean("rem_taraweeh", true)
    fun setTaraweehReminder(ctx: Context, v: Boolean) =
        prefs(ctx).edit().putBoolean("rem_taraweeh", v).commit()

    fun kahfReminder(ctx: Context): Boolean = prefs(ctx).getBoolean("rem_kahf", true)
    fun setKahfReminder(ctx: Context, v: Boolean) =
        prefs(ctx).edit().putBoolean("rem_kahf", v).commit()

    fun fastingReminder(ctx: Context): Boolean = prefs(ctx).getBoolean("rem_fasting", true)
    fun setFastingReminder(ctx: Context, v: Boolean) =
        prefs(ctx).edit().putBoolean("rem_fasting", v).commit()

    fun qiyamReminder(ctx: Context): Boolean = prefs(ctx).getBoolean("rem_qiyam", false)
    fun setQiyamReminder(ctx: Context, v: Boolean) =
        prefs(ctx).edit().putBoolean("rem_qiyam", v).commit()

    // ---------- الورد اليومي والذكر المخصص ----------
    fun wirdGoal(ctx: Context): Int = prefs(ctx).getInt("wird_goal", 300).coerceIn(33, 5000)
    fun setWirdGoal(ctx: Context, v: Int) =
        prefs(ctx).edit().putInt("wird_goal", v.coerceIn(33, 5000)).commit()

    fun customDhikr(ctx: Context): String = prefs(ctx).getString("custom_dhikr", "") ?: ""
    fun setCustomDhikr(ctx: Context, v: String) =
        prefs(ctx).edit().putString("custom_dhikr", v.trim()).commit()

    fun tasbihOptions(ctx: Context): List<String> {
        val c = customDhikr(ctx)
        return if (c.isBlank()) AdhkarData.TASBIH_OPTIONS else AdhkarData.TASBIH_OPTIONS + c
    }

    // ---------- عدّادات الأذكار والسبحة (محفوظة يوميًا) ----------
    fun adhkarCounts(ctx: Context): MutableMap<String, Int> {
        val p = prefs(ctx)
        if (p.getString("adhkar_date", null) != LocalDate.now().toString()) {
            return mutableMapOf()
        }
        val out = mutableMapOf<String, Int>()
        try {
            val obj = org.json.JSONObject(p.getString("adhkar_counts", "{}") ?: "{}")
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                out[k] = obj.optInt(k).coerceAtLeast(0)
            }
        } catch (e: Exception) { }
        return out
    }

    fun saveAdhkarCounts(ctx: Context, counts: Map<String, Int>) {
        val obj = org.json.JSONObject()
        for ((k, v) in counts) obj.put(k, v)
        prefs(ctx).edit()
            .putString("adhkar_date", LocalDate.now().toString())
            .putString("adhkar_counts", obj.toString())
            .commit()
    }

    fun tasbihState(ctx: Context): Triple<Int, Int, Int> {
        val p = prefs(ctx)
        val sameDay = p.getString("tasbih_date", null) == LocalDate.now().toString()
        return Triple(
            p.getInt("tasbih_dhikr", 0).coerceAtLeast(0),
            p.getInt("tasbih_target", 33).takeIf { it in listOf(33, 100, 500) } ?: 33,
            if (sameDay) p.getInt("tasbih_count", 0).coerceAtLeast(0) else 0
        )
    }

    fun saveTasbihState(ctx: Context, dhikr: Int, target: Int, count: Int) {
        prefs(ctx).edit()
            .putInt("tasbih_dhikr", dhikr)
            .putInt("tasbih_target", target)
            .putInt("tasbih_count", count)
            .putString("tasbih_date", LocalDate.now().toString())
            .commit()
    }

    // ---------- الأذان بصوت من الجهاز ----------
    /** اسم ملف صوت الأذان داخل مجلد التطبيق لصلاة، أو للكل بمفتاح ALL. */
    fun adhanFile(ctx: Context, key: String): String? =
        prefs(ctx).getString("adhan_file_$key", null)?.takeIf { it.isNotBlank() }
    fun setAdhanFile(ctx: Context, key: String, fileName: String?) {
        val e = prefs(ctx).edit()
        if (fileName.isNullOrBlank()) e.remove("adhan_file_$key")
        else e.putString("adhan_file_$key", fileName)
        e.commit()
    }
    /** درجة صوت الأذان لكل صلاة 0..100. */
    fun adhanVolume(ctx: Context, p: Prayer): Int =
        prefs(ctx).getInt("adhan_vol_${p.name}", 80).coerceIn(0, 100)
    fun setAdhanVolume(ctx: Context, p: Prayer, v: Int) =
        prefs(ctx).edit().putInt("adhan_vol_${p.name}", v.coerceIn(0, 100)).commit()

    // ---------- وضع المسجد والإقامة ----------
    fun mosqueMode(ctx: Context): Boolean = prefs(ctx).getBoolean("mosque_mode", false)
    fun setMosqueMode(ctx: Context, v: Boolean) =
        prefs(ctx).edit().putBoolean("mosque_mode", v).commit()
    /** true = اهتزاز فقط، false = صامت تمامًا. */
    fun mosqueVibrate(ctx: Context): Boolean = prefs(ctx).getBoolean("mosque_vibrate", true)
    fun setMosqueVibrate(ctx: Context, v: Boolean) =
        prefs(ctx).edit().putBoolean("mosque_vibrate", v).commit()
    /** دقائق الإقامة بعد الأذان لكل صلاة؛ صفر = بلا عدّاد إقامة. */
    fun iqamaMinutes(ctx: Context, p: Prayer): Int =
        prefs(ctx).getInt("iqama_${p.name}", 0).coerceIn(0, 60)
    fun setIqamaMinutes(ctx: Context, p: Prayer, v: Int) =
        prefs(ctx).edit().putInt("iqama_${p.name}", v.coerceIn(0, 60)).commit()
    fun sessionIqamaMinutes(ctx: Context, key: String): Int =
        CombineLogic.secondPrayer(key)?.let { iqamaMinutes(ctx, it) } ?: 0

    // ---------- السنن الرواتب والضحى والوتر ----------
    fun sunnahEnabled(ctx: Context): Boolean = prefs(ctx).getBoolean("sunnah_enabled", true)
    fun setSunnahEnabled(ctx: Context, v: Boolean) =
        prefs(ctx).edit().putBoolean("sunnah_enabled", v).commit()

    fun sunnahDoneSet(ctx: Context): Set<String> =
        prefs(ctx).getStringSet("sunnah_done", emptySet()) ?: emptySet()
    fun isSunnahDone(ctx: Context, date: LocalDate, item: SunnahItem): Boolean =
        "$date:${item.name}" in sunnahDoneSet(ctx)
    fun setSunnahDone(ctx: Context, date: LocalDate, item: SunnahItem, done: Boolean) {
        val set = sunnahDoneSet(ctx).toMutableSet()
        if (done) set.add("$date:${item.name}") else set.remove("$date:${item.name}")
        prefs(ctx).edit().putStringSet("sunnah_done", set).commit()
    }
    fun sunnahDoneCount(ctx: Context, date: LocalDate): Int =
        SunnahItem.values().count { isSunnahDone(ctx, date, it) }

    // ---------- رمضان ----------
    fun suhoorReminder(ctx: Context): Boolean = prefs(ctx).getBoolean("rem_suhoor", true)
    fun setSuhoorReminder(ctx: Context, v: Boolean) =
        prefs(ctx).edit().putBoolean("rem_suhoor", v).commit()
    fun iftarReminder(ctx: Context): Boolean = prefs(ctx).getBoolean("rem_iftar", true)
    fun setIftarReminder(ctx: Context, v: Boolean) =
        prefs(ctx).edit().putBoolean("rem_iftar", v).commit()
    fun tahajjudReminder(ctx: Context): Boolean =
        prefs(ctx).getBoolean("rem_tahajjud", false)
    fun setTahajjudReminder(ctx: Context, v: Boolean) =
        prefs(ctx).edit().putBoolean("rem_tahajjud", v).commit()
    fun lastTenReminder(ctx: Context): Boolean =
        prefs(ctx).getBoolean("rem_last_ten", true)
    fun setLastTenReminder(ctx: Context, v: Boolean) =
        prefs(ctx).edit().putBoolean("rem_last_ten", v).commit()

    // ---------- وضع التركيز ----------
    fun focusScheduleEnabled(ctx: Context): Boolean =
        prefs(ctx).getBoolean("focus_sched_on", false)
    fun setFocusScheduleEnabled(ctx: Context, v: Boolean) =
        prefs(ctx).edit().putBoolean("focus_sched_on", v).commit()
    /** أيام الجدول: أرقام DayOfWeek (الاثنين=1..الأحد=7). */
    fun focusDays(ctx: Context): Set<Int> =
        (prefs(ctx).getString("focus_days", "1,2,3,4,5") ?: "")
            .split(",").mapNotNull { it.trim().toIntOrNull() }
            .filter { it in 1..7 }.toSet()
    fun focusStartMinute(ctx: Context): Int =
        prefs(ctx).getInt("focus_start_min", 21 * 60).coerceIn(0, 1439)
    fun focusEndMinute(ctx: Context): Int =
        prefs(ctx).getInt("focus_end_min", 23 * 60).coerceIn(0, 1439)

    /** تطبيق جدول تركيز كاملًا (تشديد فوري أو سريان معلّق). */
    fun applyFocusSchedule(ctx: Context, days: Set<Int>, startMin: Int, endMin: Int) {
        prefs(ctx).edit()
            .putString("focus_days", days.sorted().joinToString(","))
            .putInt("focus_start_min", startMin.coerceIn(0, 1439))
            .putInt("focus_end_min", endMin.coerceIn(0, 1439))
            .commit()
    }
    fun focusScheduleEncoded(ctx: Context): String =
        FocusLogic.encode(focusDays(ctx), focusStartMinute(ctx), focusEndMinute(ctx))
    fun applyFocusScheduleEncoded(ctx: Context, encoded: String) {
        val decoded = FocusLogic.decode(encoded) ?: return
        applyFocusSchedule(ctx, decoded.first, decoded.second, decoded.third)
    }

    /** جلسة تركيز يدوية بمؤقّت رتيب؛ لا تُنهى مبكرًا من التطبيق. */
    fun focusManualUntil(ctx: Context): Long = prefs(ctx).getLong("focus_manual_until", 0)
    fun startFocusManual(ctx: Context, minutes: Int) {
        val now = System.currentTimeMillis()
        prefs(ctx).edit()
            .putLong("focus_manual_until", now + minutes * 60_000L)
            .putLong("focus_manual_until_el", Protection.elapsedNow() + minutes * 60_000L)
            .putInt("focus_manual_boot", Protection.bootCount(ctx))
            .commit()
    }
    fun focusManualRemainingMs(ctx: Context): Long {
        val until = focusManualUntil(ctx)
        if (until <= 0) return 0
        val p = prefs(ctx)
        return ProtectionLogic.remainingMs(
            until, p.getLong("focus_manual_until_el", 0),
            p.getInt("focus_manual_boot", -1),
            System.currentTimeMillis(), Protection.elapsedNow(), Protection.bootCount(ctx)
        )
    }
    fun clearFocusManualIfExpired(ctx: Context) {
        if (focusManualUntil(ctx) > 0 && focusManualRemainingMs(ctx) <= 0) {
            prefs(ctx).edit()
                .remove("focus_manual_until").remove("focus_manual_until_el")
                .remove("focus_manual_boot").commit()
        }
    }

    /** هل وضع التركيز يعمل الآن (جدول أو يدوي)؟ الصلاة أولى دائمًا. */
    fun focusActive(ctx: Context, now: LocalDateTime = LocalDateTime.now()): Boolean {
        if (focusManualRemainingMs(ctx) > 0) return true
        if (!focusScheduleEnabled(ctx)) return false
        return FocusLogic.scheduleActive(
            focusDays(ctx), focusStartMinute(ctx), focusEndMinute(ctx), now
        )
    }

    // ---------- النسخ الاحتياطي JSON ----------
    /** تصدير الإعدادات والسجل (دون حالة جلسة القفل الجارية). */
    fun exportJson(ctx: Context): String {
        val root = org.json.JSONObject()
        root.put("app", "salah-guard")
        root.put("version", 3)
        val data = org.json.JSONObject()
        for ((k, v) in prefs(ctx).all) {
            if (k.startsWith("s_") || k == "wake_pending" || k == "wake_started" ||
                k == "wake_started_elapsed" || k == "wake_boot" ||
                k == "pending_emergency_reason" || k.startsWith("perm_") ||
                k == "last_version_code" || k.startsWith("legacy_merged_") ||
                k.startsWith("mosque_active") || k.startsWith("mosque_prev") ||
                k.startsWith("focus_manual")
            ) continue
            when (v) {
                is String, is Boolean, is Int, is Long, is Float -> data.put(k, v)
                is Set<*> -> data.put(k, org.json.JSONArray(v.map { it.toString() }))
            }
        }
        root.put("data", data)
        return root.toString(2)
    }

    /**
     * استيراد نسخة احتياطية بتحقق كامل: مفاتيح معروفة فقط بأنواع وقيم
     * سليمة، وحالة الحماية الحالية (معلّق/لا تراجع/سجل/صلاحيات) لا تُستبدل
     * بنسخة أضعف، وأي تخفيف في النسخة يتحول لمعلّق 24 ساعة لا يسري فورًا.
     * [restoringSnapshot] للقطة الداخلية فقط: استعادة مباشرة موثوقة.
     * يعيد عدد ما استُورد/عُلّق أو -1 عند الفشل.
     */
    fun importJson(ctx: Context, json: String, restoringSnapshot: Boolean = false): Int {
        return try {
            if (json.length > 2_000_000) return -1
            val root = org.json.JSONObject(json)
            if (root.optString("app") != "salah-guard") return -1
            if (root.optInt("version", 1) > 3) return -1
            val data = root.getJSONObject("data")
            val p = prefs(ctx)
            val e = p.edit()
            var count = 0
            var pendingCreated = 0

            fun strKey(k: String): String? =
                if (data.has(k) && data.get(k) is String) data.getString(k) else null
            fun boolKey(k: String): Boolean? =
                if (data.has(k) && data.get(k) is Boolean) data.getBoolean(k) else null
            fun intKey(k: String): Int? = when (val v = data.opt(k)) {
                is Int -> v
                is Long -> v.toInt()
                else -> null
            }
            fun doubleKey(k: String): Double? = when (val v = data.opt(k)) {
                is Double -> v
                is Int -> v.toDouble()
                is Long -> v.toDouble()
                else -> null
            }
            fun stringKey(k: String): String? =
                if (data.has(k) && data.get(k) is String) data.getString(k) else null
            fun setKey(k: String): Set<String>? {
                val arr = data.optJSONArray(k) ?: return null
                val out = mutableSetOf<String>()
                for (i in 0 until arr.length()) {
                    val v = arr.optString(i)
                    if (v.isNotBlank() && v.length <= 200) out.add(v)
                }
                return out
            }

            // الموقع: تأخير المواقيت تخفيف معلّق
            val lat = doubleKey("lat")?.takeIf { it in -90.0..90.0 }
            val lng = doubleKey("lng")?.takeIf { it in -180.0..180.0 }
            val city = stringKey("city")?.take(80)
            if (lat != null && lng != null) {
                if (restoringSnapshot ||
                    Protection.locationDelayMinutes(ctx, lat, lng) <= 2
                ) {
                    e.putFloat("lat", lat.toFloat()).putFloat("lng", lng.toFloat())
                    if (city != null) e.putString("city", city)
                    count++
                } else {
                    Protection.requestLocationChange(
                        ctx, city ?: "موقع مستورد", lat, lng
                    )
                    pendingCreated++
                }
            }

            // قفل كل صلاة
            for (prayer in Prayer.values()) {
                val v = boolKey("lock_${prayer.name}") ?: continue
                when {
                    restoringSnapshot || v || !lockEnabled(ctx, prayer) -> {
                        e.putBoolean("lock_${prayer.name}", v); count++
                    }
                    else -> {
                        Protection.requestWeakening(
                            ctx, Protection.KIND_LOCK_OFF, prayer.name, 0,
                            "تعطيل قفل صلاة ${prayer.arabic} (من نسخة احتياطية)"
                        )
                        pendingCreated++
                    }
                }
                intKey("pre_${prayer.name}")?.let { raw ->
                    val target = raw.coerceIn(0, 60)
                    if (restoringSnapshot || target >= preMinutes(ctx, prayer)) {
                        e.putInt("pre_${prayer.name}", target); count++
                    } else {
                        Protection.requestWeakening(
                            ctx, Protection.KIND_PRE_SET, prayer.name, target,
                            "تقليل تنبيه ${prayer.arabic} المسبق إلى $target دقيقة (من نسخة احتياطية)"
                        )
                        pendingCreated++
                    }
                }
                intKey("offset_${prayer.name}")?.let { raw ->
                    val target = raw.coerceIn(-30, 30)
                    if (restoringSnapshot || target <= offsetMinutes(ctx, prayer)) {
                        e.putInt("offset_${prayer.name}", target); count++
                    } else {
                        Protection.requestWeakening(
                            ctx, Protection.KIND_OFFSET_SET, prayer.name, target,
                            "تأخير وقت ${prayer.arabic} إلى +$target دقيقة (من نسخة احتياطية)"
                        )
                        pendingCreated++
                    }
                }
            }

            // المحظورة: اتحاد، والإزالات معلّقة
            setKey("blocked")?.let { imported ->
                if (restoringSnapshot) {
                    e.putStringSet("blocked", imported); count++
                } else {
                    val current = blockedApps(ctx)
                    e.putStringSet("blocked", current + imported); count++
                    for (removed in current - imported) {
                        Protection.requestWeakening(
                            ctx, Protection.KIND_BLOCK_REMOVE, removed, 0,
                            "إزالة $removed من التطبيقات المحظورة (من نسخة احتياطية)"
                        )
                        pendingCreated++
                    }
                }
            }

            // إتمام الصلوات: اتحاد بمدخلات سليمة فقط
            setKey("completed")?.let { imported ->
                val valid = imported.filter { BackupLogic.isValidCompletedEntry(it) }.toSet()
                e.putStringSet("completed", completedSet(ctx) + valid); count++
            }

            // جمع صلاة مع صلاة تانية: تأجيل صلاة تخفيف معلّق، وإلغاؤه فوري.
            // النسخ القديمة فيها night_mode فقط: true تعني الظهر مع العصر.
            val importedFrom = Prayer.values().firstOrNull {
                it.name == strKey("combine_from")
            }
            val importedWith = Prayer.values().firstOrNull {
                it.name == strKey("combine_with")
            }
            val importedPair: Pair<Prayer, Prayer>? = when {
                importedFrom != null && importedWith != null &&
                    CombineLogic.isValidPair(importedFrom, importedWith) ->
                    importedFrom to importedWith
                data.has("combine_from") || data.has("combine_with") -> null
                boolKey("night_mode") == true -> Prayer.DHUHR to Prayer.ASR
                boolKey("night_mode") == false -> null
                else -> combinePair(ctx)
            }
            if (importedPair != combinePair(ctx)) {
                if (restoringSnapshot) {
                    e.putBoolean("combine_migrated", true)
                    if (importedPair == null) {
                        e.remove("combine_from").remove("combine_with")
                    } else {
                        e.putString("combine_from", importedPair.first.name)
                            .putString("combine_with", importedPair.second.name)
                    }
                    count++
                } else {
                    val immediate = Protection.requestCombineChange(ctx, importedPair)
                    if (!immediate) pendingCreated++ else count++
                }
            }
            boolKey("wake_alarm")?.let { v ->
                if (restoringSnapshot || v || !wakeAlarm(ctx)) {
                    e.putBoolean("wake_alarm", v); count++
                } else {
                    Protection.requestWeakening(
                        ctx, Protection.KIND_WAKE_OFF, "wake", 0,
                        "إيقاف منبّه الإيقاظ المتدرج (من نسخة احتياطية)"
                    ); pendingCreated++
                }
            }
            intKey("grace_min")?.let { raw ->
                val target = raw.coerceIn(1, 30)
                if (restoringSnapshot || target <= graceMinutes(ctx)) {
                    e.putInt("grace_min", target); count++
                } else {
                    Protection.requestWeakening(
                        ctx, Protection.KIND_GRACE_SET, "grace", target,
                        "زيادة مهلة الوضوء إلى $target دقيقة (من نسخة احتياطية)"
                    ); pendingCreated++
                }
            }
            intKey("asr_factor")?.let { raw ->
                val target = if (raw == 2) 2 else 1
                if (restoringSnapshot || target <= asrFactor(ctx)) {
                    e.putInt("asr_factor", target); count++
                } else {
                    Protection.requestWeakening(
                        ctx, Protection.KIND_ASR_SET, "asr", target,
                        "تأخير العصر للحساب الحنفي (من نسخة احتياطية)"
                    ); pendingCreated++
                }
            }
            for (k in listOf(
                "rem_taraweeh", "rem_kahf", "rem_fasting", "rem_qiyam",
                "rem_suhoor", "rem_iftar", "rem_tahajjud", "rem_last_ten",
                "mosque_mode", "mosque_vibrate", "sunnah_enabled"
            )) {
                boolKey(k)?.let { e.putBoolean(k, it); count++ }
            }
            // طريقة الحساب: المؤخِّرة معلّقة 24 ساعة
            stringKey("calc_method")?.let { raw ->
                val method = CalcMethod.values().firstOrNull { it.name == raw }
                if (method != null) {
                    if (restoringSnapshot ||
                        Protection.methodDelayMinutes(ctx, method) <= 2
                    ) {
                        e.putString("calc_method", method.name); count++
                    } else {
                        Protection.requestWeakening(
                            ctx, Protection.KIND_METHOD_SET, method.name, 0,
                            "تغيير طريقة الحساب إلى ${method.arabic} (من نسخة احتياطية)"
                        )
                        pendingCreated++
                    }
                }
            }
            // السنن: اتحاد بمدخلات سليمة فقط
            setKey("sunnah_done")?.let { imported ->
                val valid = imported.filter { entry ->
                    val parts = entry.split(":")
                    parts.size == 2 && BackupLogic.parseDateKey(parts[0]) != null &&
                        SunnahItem.values().any { it.name == parts[1] }
                }.toSet()
                e.putStringSet("sunnah_done", sunnahDoneSet(ctx) + valid); count++
            }
            for (prayer in Prayer.values()) {
                intKey("iqama_${prayer.name}")?.let {
                    e.putInt("iqama_${prayer.name}", it.coerceIn(0, 60)); count++
                }
                intKey("adhan_vol_${prayer.name}")?.let {
                    e.putInt("adhan_vol_${prayer.name}", it.coerceIn(0, 100)); count++
                }
            }
            // جدول التركيز: الأضعف معلّق، والأقوى فوري
            val focusDaysImported = stringKey("focus_days")
                ?.split(",")?.mapNotNull { it.trim().toIntOrNull() }
                ?.filter { it in 1..7 }?.toSet()
            val focusStartImported = intKey("focus_start_min")?.coerceIn(0, 1439)
            val focusEndImported = intKey("focus_end_min")?.coerceIn(0, 1439)
            if (focusDaysImported != null && focusStartImported != null &&
                focusEndImported != null && focusDaysImported.isNotEmpty()
            ) {
                val weakens = FocusLogic.scheduleWeakens(
                    focusDays(ctx), focusStartMinute(ctx), focusEndMinute(ctx),
                    focusDaysImported, focusStartImported, focusEndImported
                )
                if (restoringSnapshot || !weakens) {
                    e.putString("focus_days", focusDaysImported.sorted().joinToString(","))
                    e.putInt("focus_start_min", focusStartImported)
                    e.putInt("focus_end_min", focusEndImported)
                    count++
                } else {
                    Protection.requestWeakening(
                        ctx, Protection.KIND_FOCUS_SET, "focus", 0,
                        "إضعاف جدول وضع التركيز (من نسخة احتياطية)",
                        detail = FocusLogic.encode(
                            focusDaysImported, focusStartImported, focusEndImported
                        )
                    )
                    pendingCreated++
                }
            }
            boolKey("focus_sched_on")?.let { v ->
                if (restoringSnapshot || v || !focusScheduleEnabled(ctx)) {
                    e.putBoolean("focus_sched_on", v); count++
                } else {
                    Protection.requestWeakening(
                        ctx, Protection.KIND_FOCUS_OFF, "focus", 0,
                        "إيقاف جدول وضع التركيز (من نسخة احتياطية)"
                    )
                    pendingCreated++
                }
            }
            intKey("wird_goal")?.let {
                e.putInt("wird_goal", it.coerceIn(33, 5000)); count++
            }
            intKey("tasbih_total")?.let {
                if (stringKey("tasbih_date") == LocalDate.now().toString()) {
                    e.putInt("tasbih_total", it.coerceAtLeast(0))
                    e.putString("tasbih_date", LocalDate.now().toString())
                    count++
                }
            }
            stringKey("theme_mode")?.takeIf {
                it in listOf("EMERALD", "NAVY", "SAND", "AUTO")
            }?.let { e.putString("theme_mode", it); count++ }
            doubleKey("font_scale")?.let {
                e.putFloat("font_scale", it.toFloat().coerceIn(0.8f, 1.5f)); count++
            }
            stringKey("custom_dhikr")?.let {
                e.putString("custom_dhikr", it.take(200)); count++
            }

            // التواريخ: لا مستقبل، ولا إضعاف لحظة التفعيل الحالية
            stringKey("first_date")?.let { raw ->
                BackupLogic.parseDateKey(raw)?.let { imported ->
                    val current = try {
                        LocalDate.parse(p.getString("first_date", null))
                    } catch (ex: Exception) { null }
                    val chosen = when {
                        restoringSnapshot -> imported
                        current == null -> imported
                        imported.isBefore(current) -> imported
                        else -> current
                    }
                    e.putString("first_date", chosen.toString()); count++
                }
            }
            stringKey("challenge_start")?.let { raw ->
                BackupLogic.parseDateKey(raw)?.let {
                    e.putString("challenge_start", it.toString()); count++
                }
            }
            (data.opt("first_run_at") as? Number)?.let { num ->
                val imported = num.toLong()
                val current = p.getLong("first_run_at", 0)
                val now = System.currentTimeMillis()
                if (imported in 1..now &&
                    (restoringSnapshot || current == 0L || imported <= current)
                ) {
                    e.putLong("first_run_at", imported); count++
                }
            }
            stringKey("emergency_used_date")?.let { raw ->
                if (BackupLogic.parseDateKey(raw) != null &&
                    p.getString("emergency_used_date", null) != LocalDate.now().toString()
                ) {
                    e.putString("emergency_used_date", raw); count++
                }
            }

            // حالة الحماية: لا تُستبدل بنسخة أضعف؛ اللقطة الداخلية فقط تستعيدها
            if (restoringSnapshot) {
                for (k in listOf(
                    "pending_changes", "protection_log", "emergency_log",
                    "adhkar_counts", "adhkar_date"
                )) {
                    stringKey(k)?.let { e.putString(k, it.take(200_000)); count++ }
                }
                for (k in listOf(
                    "nr_start", "nr_start_elapsed", "nr_exit_req", "nr_exit_req_elapsed"
                )) {
                    (data.opt(k) as? Number)?.let { e.putLong(k, it.toLong()); count++ }
                }
                for (k in listOf("nr_boot", "nr_exit_boot")) {
                    intKey(k)?.let { e.putInt(k, it); count++ }
                }
            } else {
                // لا تراجع مستورد يُفعَّل فقط إن لم يكن يعمل الآن (تشديد لا تخفيف)
                val importedNr = (data.opt("nr_start") as? Number)?.toLong() ?: 0
                if (importedNr > 0 && !Protection.noRetreatActive(ctx)) {
                    e.putLong("nr_start", importedNr)
                    e.putLong("nr_start_elapsed", 0)
                    e.putInt("nr_boot", -1)
                    count++
                }
            }

            e.commit()
            count + pendingCreated
        } catch (ex: Exception) {
            -1
        }
    }
}

/** تحقق نقي من مدخلات النسخة الاحتياطية — قابل لاختبارات الوحدة. */
object BackupLogic {
    fun parseDateKey(raw: String): LocalDate? = try {
        val d = LocalDate.parse(raw)
        if (d.isAfter(LocalDate.now()) || d.isBefore(LocalDate.of(2020, 1, 1))) null else d
    } catch (e: Exception) {
        null
    }

    fun isValidCompletedEntry(entry: String): Boolean {
        val parts = entry.split(":")
        if (parts.size != 2) return false
        if (parseDateKey(parts[0]) == null) return false
        return Prayer.values().any { it.name == parts[1] }
    }
}

